package com.example.dataplatform.loader;

import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration of a loader application.
 *
 * <pre>
 * dataplatform:
 *   loader:
 *     system: example               # logical name of the internal system (required)
 *     declare-topology: true        # declare exchanges/queues on startup
 *     entities:
 *       product:                    # optional per entity type overrides
 *         index: dp-example-product
 *         mapping: classpath:elasticsearch/product.json
 * </pre>
 *
 * Consumer concurrency, prefetch and retries are configured with the standard
 * {@code spring.rabbitmq.listener.simple.*} properties.
 *
 * @param system          logical name of the internal system this loader serves
 * @param declareTopology whether to declare the RabbitMQ exchanges and queues on startup
 * @param deliveryLimit   broker-side redelivery limit of the quorum queues before a message
 *                        is dead-lettered (only applied when the queue is first declared)
 * @param entities        optional settings per entity type
 */
@ConfigurationProperties("dataplatform.loader")
public record LoaderProperties(
        String system,
        @DefaultValue("true") boolean declareTopology,
        @DefaultValue("5") int deliveryLimit,
        Map<String, EntitySettings> entities) {

    public LoaderProperties {
        entities = entities != null ? Map.copyOf(entities) : Map.of();
    }

    public EntitySettings entity(String entityType) {
        return entities.getOrDefault(entityType, new EntitySettings(null, null));
    }

    /**
     * @param index   Elasticsearch index alias; defaults to {@code dp-<system>-<entityType>}
     * @param mapping location of the index definition (settings + mappings JSON); defaults to
     *                {@code classpath:elasticsearch/<entityType>.json} if that exists
     */
    public record EntitySettings(String index, String mapping) {
    }
}
