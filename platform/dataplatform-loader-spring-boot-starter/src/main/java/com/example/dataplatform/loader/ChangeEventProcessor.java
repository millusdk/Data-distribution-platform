package com.example.dataplatform.loader;

import java.util.Optional;

import com.example.dataplatform.events.ChangeEvent;
import com.example.dataplatform.events.ChangeType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Applies a change event to the storage layer: fetches the current state of the entity
 * through its {@link EntityLoader} and stores or removes the document.
 * <p>
 * Because the current state is always fetched, processing the same event twice, or events
 * out of order, converges to the same result (eventual consistency).
 */
public class ChangeEventProcessor {

    private static final Logger log = LoggerFactory.getLogger(ChangeEventProcessor.class);

    private final EntityLoaderRegistry registry;
    private final DocumentStore store;

    public ChangeEventProcessor(EntityLoaderRegistry registry, DocumentStore store) {
        this.registry = registry;
        this.store = store;
    }

    public void process(ChangeEvent event) {
        EntityLoader<?> loader = registry.find(event.entityType())
                .orElseThrow(() -> new UnprocessableEventException(
                        "No loader for entity type '" + event.entityType() + "' in system '"
                                + registry.system() + "'"));
        if (event.sourceSystem() != null && !registry.system().equals(event.sourceSystem())) {
            log.warn("Event {} is from system '{}' but this loader serves '{}'",
                    event.eventId(), event.sourceSystem(), registry.system());
        }

        String index = registry.indexName(event.entityType());
        store.ensureIndex(event.entityType());

        if (event.changeType() == ChangeType.DELETE) {
            store.delete(index, event.entityId());
            log.info("Deleted {} {} (event {})", event.entityType(), event.entityId(), event.eventId());
        }
        else {
            upsert(loader, index, event);
        }
    }

    private <T> void upsert(EntityLoader<T> loader, String index, ChangeEvent event) {
        Optional<T> document = loader.fetch(event.entityId());
        if (document.isEmpty()) {
            // The entity no longer exists in the internal system
            store.delete(index, event.entityId());
            log.info("{} {} no longer exists; removed (event {})",
                    event.entityType(), event.entityId(), event.eventId());
            return;
        }
        T doc = document.get();
        boolean written = store.upsert(index, loader.documentId(event.entityId(), doc), doc, loader.version(doc));
        log.info("{} {} {} (event {})", written ? "Stored" : "Skipped stale",
                event.entityType(), event.entityId(), event.eventId());
    }
}
