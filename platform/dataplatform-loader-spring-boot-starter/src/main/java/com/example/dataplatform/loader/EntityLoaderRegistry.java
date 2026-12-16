package com.example.dataplatform.loader;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.example.dataplatform.events.Topology;

/**
 * All {@link EntityLoader}s of the application, by entity type, together with the resolved
 * names of their queues and indexes.
 */
public class EntityLoaderRegistry {

    private final String system;
    private final LoaderProperties properties;
    private final Map<String, EntityLoader<?>> loaders = new LinkedHashMap<>();

    public EntityLoaderRegistry(LoaderProperties properties, List<EntityLoader<?>> loaders) {
        if (properties.system() == null || properties.system().isBlank()) {
            throw new IllegalStateException("Property 'dataplatform.loader.system' must be set");
        }
        this.system = properties.system();
        this.properties = properties;
        for (EntityLoader<?> loader : loaders) {
            EntityLoader<?> previous = this.loaders.put(loader.entityType(), loader);
            if (previous != null) {
                throw new IllegalStateException("Multiple loaders registered for entity type '"
                        + loader.entityType() + "': " + previous.getClass().getName() + " and "
                        + loader.getClass().getName());
            }
            // Validate names early so misconfiguration fails at startup
            Topology.queue(system, loader.entityType());
        }
    }

    public String system() {
        return system;
    }

    public Optional<EntityLoader<?>> find(String entityType) {
        return Optional.ofNullable(loaders.get(entityType));
    }

    public Set<String> entityTypes() {
        return loaders.keySet();
    }

    public Collection<EntityLoader<?>> loaders() {
        return loaders.values();
    }

    public String queueName(String entityType) {
        return Topology.queue(system, entityType);
    }

    public String indexName(String entityType) {
        String configured = properties.entity(entityType).index();
        return configured != null && !configured.isBlank() ? configured : Topology.index(system, entityType);
    }

    public String mappingLocation(String entityType) {
        String configured = properties.entity(entityType).mapping();
        return configured != null && !configured.isBlank()
                ? configured
                : "classpath:elasticsearch/" + entityType + ".json";
    }
}
