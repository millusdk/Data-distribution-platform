package com.example.dataplatform.loader;

import java.util.Optional;

import com.example.dataplatform.events.ChangeEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Applies a change event to the storage layer: fetches the current state of the entity
 * through the {@link EntityLoader} and stores it in the loader's index, or removes the
 * document when the entity no longer exists.
 * <p>
 * The internal system is the source of truth and always wins: every event, including a
 * {@code DELETE}, fetches the current state, and what the fetch returns is written without
 * comparing it to what is stored. The change type is only informational. Processing the same
 * event twice, or events out of order, therefore converges to the internal system's state.
 */
public class ChangeEventProcessor {

    private static final Logger log = LoggerFactory.getLogger(ChangeEventProcessor.class);

    private final LoaderProperties properties;
    private final EntityLoader<?> loader;
    private final DocumentStore store;

    public ChangeEventProcessor(LoaderProperties properties, EntityLoader<?> loader, DocumentStore store) {
        this.properties = properties;
        this.loader = loader;
        this.store = store;
    }

    public void process(ChangeEvent event) {
        if (!properties.entityType().equals(event.entityType())) {
            throw new UnprocessableEventException("Event for entity type '" + event.entityType()
                    + "' on the queue of entity type '" + properties.entityType() + "'");
        }
        if (event.sourceSystem() != null && !properties.system().equals(event.sourceSystem())) {
            log.warn("Event {} is from system '{}' but this loader serves '{}'",
                    event.eventId(), event.sourceSystem(), properties.system());
        }
        sync(loader, event);
    }

    private <T> void sync(EntityLoader<T> loader, ChangeEvent event) {
        String index = properties.indexName();
        Optional<T> document = loader.fetch(event.entityId());
        if (document.isEmpty()) {
            store.delete(index, event.entityId());
            log.info("Removed {} {}: it no longer exists (event {}, {})",
                    event.entityType(), event.entityId(), event.eventId(), event.changeType());
            return;
        }
        T doc = document.get();
        store.upsert(index, loader.documentId(event.entityId(), doc), doc);
        log.info("Stored {} {} (event {}, {})",
                event.entityType(), event.entityId(), event.eventId(), event.changeType());
    }
}
