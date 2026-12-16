package com.example.dataplatform.loader;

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
 * </pre>
 *
 * Consumer concurrency, prefetch and retries are configured with the standard
 * {@code spring.rabbitmq.listener.simple.*} properties.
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
 * @param deliveryLimit   broker-side redelivery limit of the quorum queue before a message is
 *                        dead-lettered (only applied when the queue is first declared)
 */
@ConfigurationProperties("dataplatform.loader")
public record LoaderProperties(
        String system,
        String entityType,
        String sourceUrl,
        String index,
        @DefaultValue("true") boolean declareTopology,
        @DefaultValue("5") int deliveryLimit) {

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
}
