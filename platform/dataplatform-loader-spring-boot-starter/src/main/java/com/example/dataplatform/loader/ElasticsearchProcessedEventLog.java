package com.example.dataplatform.loader;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.bulk.BulkOperation;
import co.elastic.clients.elasticsearch.core.bulk.BulkResponseItem;
import com.example.dataplatform.contract.Topology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.context.SmartLifecycle;

/**
 * Records processed events in the system's Elasticsearch data stream
 * ({@code dp.<system>.loader-events}), shared by all of the system's loaders and their
 * replicas, so a tool can show what they processed lately.
 * <p>
 * Recording never slows down or fails processing. {@link #record} only puts the entry in a
 * bounded buffer; a thread of its own writes the buffer to Elasticsearch in bulk every
 * {@code flush-interval}. When the buffer is full (Elasticsearch is down or slow), new entries
 * are dropped. Entries that could not be written are lost too: this is a view of recent
 * activity, not an audit log. Such losses are logged as a warning, at most once a minute.
 * <p>
 * The data stream, its mapping and how long it keeps entries are set up outside the
 * applications, like indexes: an index template and a lifecycle policy (see the README). Writes
 * require a data stream, so without the template nothing is created with a guessed mapping.
 */
public class ElasticsearchProcessedEventLog implements ProcessedEventLog, SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(ElasticsearchProcessedEventLog.class);

    /** Most entries per bulk request. */
    static final int MAX_BATCH = 1000;

    private static final long WARNING_INTERVAL_NANOS = Duration.ofMinutes(1).toNanos();

    private final ElasticsearchClient client;
    private final LoaderProperties properties;
    private final String instance;
    private final String dataStream;
    private final BlockingQueue<ProcessedEvent> buffer;
    private final PeriodicTask schedule = new PeriodicTask("dp-event-log", this::flush);

    private final AtomicLong lost = new AtomicLong();
    private volatile String lastFailure = "";
    private long lastWarning = System.nanoTime() - WARNING_INTERVAL_NANOS;

    /** @param instance names this loader instance in the entries, e.g. its host name */
    public ElasticsearchProcessedEventLog(ElasticsearchClient client, LoaderProperties properties, String instance) {
        this.client = client;
        this.properties = properties;
        this.instance = instance;
        this.dataStream = Topology.loaderEvents(properties.system());
        this.buffer = new ArrayBlockingQueue<>(properties.eventLog().bufferSize());
    }

    @Override
    public void record(ProcessedEvent event) {
        if (!buffer.offer(event)) {
            lost(1, "the buffer is full");
        }
    }

    /** Writes the buffered entries. Never throws. */
    public synchronized void flush() {
        List<ProcessedEvent> batch = new ArrayList<>(Math.min(buffer.size(), MAX_BATCH));
        while (buffer.drainTo(batch, MAX_BATCH) > 0) {
            write(batch);
            batch.clear();
        }
        warnIfLost();
    }

    private void write(List<ProcessedEvent> batch) {
        List<BulkOperation> operations = batch.stream()
                .map(event -> BulkOperation.of(o -> o.create(c -> c.index(dataStream).document(document(event)))))
                .toList();
        try {
            BulkResponse response = client.bulk(BulkRequest.of(b -> b.operations(operations).requireDataStream(true)));
            if (response.errors()) {
                List<BulkResponseItem> failed = response.items().stream().filter(item -> item.error() != null)
                        .toList();
                lost(failed.size(), failed.getFirst().error().type() + ": " + failed.getFirst().error().reason());
            }
        }
        catch (IOException | RuntimeException ex) {
            lost(batch.size(), ex.toString());
        }
    }

    Map<String, Object> document(ProcessedEvent event) {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("@timestamp", event.processedAt().toString());
        document.put("system", properties.system());
        document.put("entityType", properties.entityType());
        document.put("instance", instance);
        putIfPresent(document, "messageId", event.messageId());
        putIfPresent(document, "eventId", event.eventId());
        putIfPresent(document, "entityId", event.entityId());
        document.put("outcome", event.outcome());
        putIfPresent(document, "origin", event.origin());
        document.put("attempt", event.attempt());
        putIfPresent(document, "error", event.error());
        return document;
    }

    private static void putIfPresent(Map<String, Object> document, String field, String value) {
        if (value != null) {
            document.put(field, value);
        }
    }

    private void lost(int count, String reason) {
        lost.addAndGet(count);
        lastFailure = reason;
    }

    private void warnIfLost() {
        long now = System.nanoTime();
        if (lost.get() > 0 && now - lastWarning >= WARNING_INTERVAL_NANOS) {
            log.warn("Could not record {} processed event(s) in {}, last because of: {}", lost.getAndSet(0),
                    dataStream, lastFailure);
            lastWarning = now;
        }
    }

    long lost() {
        return lost.get();
    }

    @Override
    public void start() {
        Duration interval = properties.eventLog().flushInterval();
        schedule.start(interval, interval);
    }

    /** Writes what is left once the listeners have stopped. */
    @Override
    public void stop() {
        schedule.stop();
        flush();
    }

    @Override
    public boolean isRunning() {
        return schedule.isRunning();
    }

    /**
     * Stops after the listener containers, whose higher phase makes them stop first, so their
     * last entries are written.
     */
    @Override
    public int getPhase() {
        return 0;
    }
}
