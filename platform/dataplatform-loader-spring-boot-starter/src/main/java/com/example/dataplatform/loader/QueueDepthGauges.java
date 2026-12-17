package com.example.dataplatform.loader;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import com.example.dataplatform.events.Topology;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.context.SmartLifecycle;

/**
 * Gauges of the messages waiting in the loader's queue ({@value #QUEUE_DEPTH}) and dead-letter
 * queue ({@value #DEAD_LETTER_DEPTH}), e.g. to alert when dead letters appear or the loader
 * falls behind. The broker is asked every 30 seconds on a thread of its own, so reading
 * the gauges never blocks; a failed check leaves the last values.
 * <p>
 * Messages a consumer has received but not yet acknowledged are not counted.
 */
public class QueueDepthGauges implements MeterBinder, SmartLifecycle {

    public static final String QUEUE_DEPTH = "dataplatform.loader.queue.messages";
    public static final String DEAD_LETTER_DEPTH = "dataplatform.loader.dlq.messages";

    private static final Duration INTERVAL = Duration.ofSeconds(30);

    private static final Logger log = LoggerFactory.getLogger(QueueDepthGauges.class);

    private final AmqpAdmin admin;
    private final LoaderProperties properties;
    private final AtomicLong queueDepth = new AtomicLong(-1);
    private final AtomicLong deadLetterDepth = new AtomicLong(-1);
    private final PeriodicTask schedule = new PeriodicTask("dp-queue-depth", this::update);

    public QueueDepthGauges(AmqpAdmin admin, LoaderProperties properties) {
        this.admin = admin;
        this.properties = properties;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        gauge(registry, QUEUE_DEPTH, "Messages waiting in the loader's queue", queueDepth);
        gauge(registry, DEAD_LETTER_DEPTH, "Messages in the loader's dead-letter queue", deadLetterDepth);
    }

    private void gauge(MeterRegistry registry, String name, String description, AtomicLong value) {
        // NaN until the first check succeeded, so a gap is not read as "empty"
        Gauge.builder(name, value, v -> v.get() < 0 ? Double.NaN : v.get())
                .description(description)
                .baseUnit("messages")
                .tag(LoaderTags.SYSTEM, properties.system())
                .tag(LoaderTags.ENTITY_TYPE, properties.entityType())
                .register(registry);
    }

    /** Asks the broker for both queues' message counts. Never throws. */
    public void update() {
        try {
            queueDepth.set(messageCount(properties.queueName()));
            deadLetterDepth.set(messageCount(Topology.deadLetterQueue(properties.queueName())));
        }
        catch (RuntimeException ex) {
            log.debug("Could not read the queue depths: {}", ex.toString());
        }
    }

    private long messageCount(String queue) {
        QueueInformation info = admin.getQueueInfo(queue);
        if (info == null) {
            throw new IllegalStateException("Queue " + queue + " does not exist");
        }
        return info.getMessageCount();
    }

    long queueDepth() {
        return queueDepth.get();
    }

    long deadLetterDepth() {
        return deadLetterDepth.get();
    }

    @Override
    public void start() {
        schedule.start(Duration.ZERO, INTERVAL);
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
