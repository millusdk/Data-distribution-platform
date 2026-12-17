package com.example.dataplatform.loader;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.amqp.rabbit.core.RabbitOperations;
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


    private final RabbitOperations rabbit;
    private final RefreshCandidates candidates;
    private final EntityRefresher refresher;
    private final LoaderProperties properties;
    private final Clock clock;
    private final ObservationRegistry observations;

    private ScheduledExecutorService scheduler;

    public BackgroundRefresh(RabbitOperations rabbit, RefreshCandidates candidates, EntityRefresher refresher,
            LoaderProperties properties, Clock clock) {
        this(rabbit, candidates, refresher, properties, clock, ObservationRegistry.NOOP);
    }

    /** @param observations where each run's observation ({@value #OBSERVATION}) is reported */
    public BackgroundRefresh(RabbitOperations rabbit, RefreshCandidates candidates, EntityRefresher refresher,
            LoaderProperties properties, Clock clock, ObservationRegistry observations) {
        this.observations = observations;
        this.rabbit = rabbit;
        this.candidates = candidates;
        this.refresher = refresher;
        this.properties = properties;
        this.clock = clock;
    }

    /** One run: queues a batch of refreshes if the queue is empty. Never throws. */
    public void run() {
        Observation observation = Observation.createNotStarted(OBSERVATION, observations)
                .parentObservation(null)
                .contextualName("refresh " + properties.entityType())
                .lowCardinalityKeyValue("dp.system", properties.system())
                .lowCardinalityKeyValue("dp.entity_type", properties.entityType())
                .start();
        try (Observation.Scope scope = observation.openScope()) {
            observation.lowCardinalityKeyValue("dp.outcome", runOnce(observation));
        }
        finally {
            observation.stop();
        }
    }

    private String runOnce(Observation observation) {
        try {
            String queue = properties.queueName();
            long waiting = rabbit.execute(channel -> channel.queueDeclarePassive(queue).getMessageCount());
            if (waiting > 0) {
                log.debug("Background refresh skipped: {} event(s) wait in {}", waiting, queue);
                return "busy";
            }
            LoaderProperties.Refresh refresh = properties.refresh();
            Instant refreshedBefore = clock.instant().minus(refresh.minAge());
            List<String> ids = candidates.oldest(refreshedBefore, refresh.batchSize());
            if (ids.isEmpty()) {
                log.debug("Background refresh: no {} refreshed before {}", properties.entityType(), refreshedBefore);
                return "nothing_due";
            }
            refresher.refresh(ids, ORIGIN);
            observation.highCardinalityKeyValue("dp.queued", Integer.toString(ids.size()));
            log.info("Background refresh: queued {} {}(s) last refreshed before {}", ids.size(),
                    properties.entityType(), refreshedBefore);
            return "queued";
        }
        catch (RuntimeException ex) {
            // Broker or Elasticsearch unavailable: the next run tries again
            log.warn("Background refresh failed: {}", ex.toString());
            observation.error(ex);
            return "failed";
        }
    }

    @Override
    public synchronized void start() {
        long interval = properties.refresh().interval().toMillis();
        scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "dp-background-refresh");
            thread.setDaemon(true);
            return thread;
        });
        long firstDelay = interval + ThreadLocalRandom.current().nextLong(interval);
        scheduler.scheduleWithFixedDelay(this::run, firstDelay, interval, TimeUnit.MILLISECONDS);
        log.info("Background refresh of {} every {}: up to {} document(s) not refreshed for {}",
                properties.entityType(), properties.refresh().interval(), properties.refresh().batchSize(),
                properties.refresh().minAge());
    }

    @Override
    public synchronized void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
    }

    @Override
    public synchronized boolean isRunning() {
        return scheduler != null;
    }
}
