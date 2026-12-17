package com.example.dataplatform.loader;

import java.time.Duration;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.context.SmartLifecycle;

/**
 * Re-fetches the documents the loader stored longest ago, while it has nothing else to do; see
 * {@link LoaderProperties.Refresh}. Each run checks the loader's queue first: as long as events
 * wait there, it does nothing, so change events, and the previous batch, always come first.
 * <p>
 * Every replica of a loader runs this. The first run starts after a random part of the
 * interval, so replicas rarely queue the same batch; when they do, the documents are just
 * fetched twice.
 */
public class BackgroundRefresh implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(BackgroundRefresh.class);

    static final String ORIGIN = "background-refresh";

    /**
     * Observation of one run: a timer per outcome ({@code queued}, {@code busy},
     * {@code nothing_due}, {@code failed}) and a span with the number of entities queued.
     */
    public static final String OBSERVATION = "dataplatform.loader.refresh";
    static final String OUTCOME_QUEUED = "queued";
    /** Events wait in the queue; they come first. */
    static final String OUTCOME_BUSY = "busy";
    static final String OUTCOME_NOTHING_DUE = "nothing_due";
    /** The broker or Elasticsearch failed; the next run tries again. */
    static final String OUTCOME_FAILED = "failed";

    private final AmqpAdmin admin;
    private final RefreshCandidates candidates;
    private final EntityRefresher refresher;
    private final LoaderProperties properties;
    private final Clock clock;
    private final ObservationRegistry observations;

    private final PeriodicTask schedule = new PeriodicTask("dp-background-refresh", this::run);

    /** @param observations where each run's observation ({@value #OBSERVATION}) is reported */
    public BackgroundRefresh(AmqpAdmin admin, RefreshCandidates candidates, EntityRefresher refresher,
            LoaderProperties properties, Clock clock, ObservationRegistry observations) {
        this.admin = admin;
        this.candidates = candidates;
        this.refresher = refresher;
        this.properties = properties;
        this.clock = clock;
        this.observations = observations;
    }

    /** One run: queues a batch of refreshes if the queue is empty. Never throws. */
    public void run() {
        Observation observation = LoaderObservations.newTrace(OBSERVATION, "refresh " + properties.entityType(),
                properties, observations).start();
        try (Observation.Scope scope = observation.openScope()) {
            observation.lowCardinalityKeyValue(LoaderTags.OUTCOME, runOnce(observation));
        }
        finally {
            observation.stop();
        }
    }

    private String runOnce(Observation observation) {
        try {
            String queue = properties.queueName();
            long waiting = Queues.messageCount(admin, queue);
            if (waiting > 0) {
                log.debug("Background refresh skipped: {} event(s) wait in {}", waiting, queue);
                return OUTCOME_BUSY;
            }
            LoaderProperties.Refresh refresh = properties.refresh();
            Instant refreshedBefore = clock.instant().minus(refresh.minAge());
            List<String> ids = candidates.oldest(refreshedBefore, refresh.batchSize());
            if (ids.isEmpty()) {
                log.debug("Background refresh: no {} refreshed before {}", properties.entityType(), refreshedBefore);
                return OUTCOME_NOTHING_DUE;
            }
            refresher.refresh(ids, ORIGIN);
            observation.highCardinalityKeyValue(LoaderTags.QUEUED, Integer.toString(ids.size()));
            log.info("Background refresh: queued {} {}(s) last refreshed before {}", ids.size(),
                    properties.entityType(), refreshedBefore);
            return OUTCOME_QUEUED;
        }
        catch (RuntimeException ex) {
            // Broker or Elasticsearch unavailable: the next run tries again
            log.warn("Background refresh failed: {}", ex.toString());
            observation.error(ex);
            return OUTCOME_FAILED;
        }
    }

    @Override
    public void start() {
        Duration interval = properties.refresh().interval();
        // The first run waits one to two intervals, so replicas started together spread out
        schedule.start(interval.plusMillis(ThreadLocalRandom.current().nextLong(interval.toMillis())), interval);
        log.info("Background refresh of {} every {}: up to {} document(s) not refreshed for {}",
                properties.entityType(), properties.refresh().interval(), properties.refresh().batchSize(),
                properties.refresh().minAge());
    }

    @Override
    public void stop() {
        schedule.stop();
    }

    @Override
    public boolean isRunning() {
        return schedule.isRunning();
    }
}
