package com.example.dataplatform.loader;

import java.time.Duration;

import com.example.dataplatform.events.Topology;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration of a loader application. A loader handles exactly one entity type of one
 * internal system: it consumes one queue and writes to one index.
 *
 * <pre>
 * dataplatform:
 *   loader:
 *     system: example                                       # internal system (required)
 *     entity-type: product                                  # entity type (required)
 *     source-url: http://internal:8081/api/products/{id}   # GET returns the entity as JSON
 *     index: dp-example-product                             # optional, this is the default
 *     retry:
 *       max-retries: 5                                      # optional, these are the defaults
 *       base-delay: 1m
 * </pre>
 *
 * Consumer concurrency and prefetch are configured with the standard
 * {@code spring.rabbitmq.listener.simple.*} properties. Retries are not: they are handled by
 * the broker (see {@link Retry}).
 *
 * @param system          logical name of the internal system, e.g. {@code example}
 * @param entityType      the entity type this loader handles, e.g. {@code product}
 * @param sourceUrl       URL template the entity is fetched from, with {@code {id}} as the
 *                        placeholder for the entity id. The starter then uses an
 *                        {@link HttpJsonEntityLoader}: no code is needed. Leave it out only
 *                        when the application provides its own {@link EntityLoader} bean.
 * @param index           Elasticsearch index alias to write to; defaults to
 *                        {@code dp-<system>-<entityType>}
 * @param declareTopology whether to declare the RabbitMQ exchanges and queues on startup
 * @param retry           how failed events are retried before they are dead-lettered
 */
@ConfigurationProperties("dataplatform.loader")
public record LoaderProperties(
        String system,
        String entityType,
        String sourceUrl,
        String index,
        @DefaultValue("true") boolean declareTopology,
        @DefaultValue Retry retry) {

    public LoaderProperties {
        if (system == null || system.isBlank()) {
            throw new IllegalStateException("Property 'dataplatform.loader.system' must be set");
        }
        if (entityType == null || entityType.isBlank()) {
            throw new IllegalStateException("Property 'dataplatform.loader.entity-type' must be set");
        }
        // Validates both names, so misconfiguration fails at startup
        Topology.queue(system, entityType);
        sourceUrl = blankToNull(sourceUrl);
        index = blankToNull(index);
        retry = retry != null ? retry : Retry.defaults();
    }

    /** The queue this loader consumes: {@code dp.<system>.<entityType>}. */
    public String queueName() {
        return Topology.queue(system, entityType);
    }

    /** The index alias this loader writes to. */
    public String indexName() {
        return index != null ? index : Topology.index(system, entityType);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /**
     * Retries of events that failed with a transient error (source system or Elasticsearch
     * unavailable, index missing, ...). They use the delayed retry of RabbitMQ 4.3 quorum
     * queues: the loader rejects the message, and the broker holds it for a delay before it
     * delivers it again. The consumer is not blocked in the meantime.
     * <p>
     * The delay grows linearly with the number of failed attempts, up to {@code maxDelay}:
     * retry <i>n</i> waits {@code min(n × baseDelay, maxDelay)}. With the defaults, the retries
     * wait 1, 2, 3, 4 and 5 minutes. When the last retry fails as well, the event is moved to
     * the dead-letter queue. Events that can never succeed are dead-lettered at once.
     * <p>
     * These settings become arguments of the queue, which RabbitMQ only applies when the queue
     * is created. To change them for an existing queue, use a policy or recreate the queue.
     *
     * @param maxRetries most retries after the first attempt (at least 1)
     * @param baseDelay  delay before the first retry; each further retry waits this much longer
     * @param maxDelay   longest delay before a retry; defaults to {@code maxRetries × baseDelay},
     *                   so the delay keeps growing until the last retry
     */
    public record Retry(
            @DefaultValue("5") int maxRetries,
            @DefaultValue("1m") Duration baseDelay,
            Duration maxDelay) {

        public Retry {
            if (maxRetries < 1) {
                throw new IllegalStateException(
                        "Property 'dataplatform.loader.retry.max-retries' must be at least 1, but is " + maxRetries);
            }
            if (baseDelay == null || baseDelay.toMillis() < 1) {
                throw new IllegalStateException(
                        "Property 'dataplatform.loader.retry.base-delay' must be positive, but is " + baseDelay);
            }
            maxDelay = maxDelay != null ? maxDelay : baseDelay.multipliedBy(maxRetries);
            if (maxDelay.compareTo(baseDelay) < 0) {
                throw new IllegalStateException("Property 'dataplatform.loader.retry.max-delay' (" + maxDelay
                        + ") must not be shorter than 'base-delay' (" + baseDelay + ")");
            }
        }

        public static Retry defaults() {
            return new Retry(5, Duration.ofMinutes(1), null);
        }

        /** How long the broker holds the message before retry number {@code retry} (1-based). */
        public Duration delayBefore(long retry) {
            Duration delay = baseDelay.multipliedBy(Math.max(retry, 1));
            return delay.compareTo(maxDelay) > 0 ? maxDelay : delay;
        }
    }
}
