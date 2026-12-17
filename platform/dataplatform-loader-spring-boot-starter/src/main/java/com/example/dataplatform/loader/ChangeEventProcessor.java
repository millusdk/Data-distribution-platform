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
 * <p>
 * The document id is always the {@code entityId} of the event, for upserts and deletes alike,
 * so a delete removes exactly the document an earlier upsert wrote.
 */
public class ChangeEventProcessor {

    private static final Logger log = LoggerFactory.getLogger(ChangeEventProcessor.class);

    private final LoaderProperties properties;
    private final EntityLoader<?> loader;
    private final DocumentStore store;
    private final DocumentValidator validator;

    public ChangeEventProcessor(LoaderProperties properties, EntityLoader<?> loader, DocumentStore store) {
        this(properties, loader, store, DocumentValidator.NONE);
    }

    /**
     * @param validator checks each fetched document before it is stored, e.g. against the
     *                  JSON Schema of {@code dataplatform.loader.schema}
     */
    public ChangeEventProcessor(LoaderProperties properties, EntityLoader<?> loader, DocumentStore store,
            DocumentValidator validator) {
        this.properties = properties;
        this.loader = loader;
        this.store = store;
        this.validator = validator;
    }

    /** What processing an event did with its document. */
    public enum Outcome {
        /** The entity exists: its current state was stored. */
        STORED,
        /** The entity no longer exists: its document was removed. */
        REMOVED
    }

    public Outcome process(ChangeEvent event) {
        if (!properties.entityType().equals(event.entityType())) {
            throw new UnprocessableEventException("Event for entity type '" + event.entityType()
                    + "' on the queue of entity type '" + properties.entityType() + "'");
        }
        if (event.sourceSystem() != null && !properties.system().equals(event.sourceSystem())) {
            log.warn("Event {} is from system '{}' but this loader serves '{}'",
                    event.eventId(), event.sourceSystem(), properties.system());
        }
        String index = properties.indexName();
        String documentId = event.entityId();
        Optional<?> document = loader.fetch(documentId);
        if (document.isEmpty()) {
            store.delete(index, documentId);
            log.debug("Removed {} {}: it no longer exists (event {}, {})",
                    event.entityType(), event.entityId(), event.eventId(), event.changeType());
            return Outcome.REMOVED;
        }
        validator.validate(documentId, document.get());
        store.upsert(index, documentId, document.get());
        log.debug("Stored {} {} (event {}, {})",
                event.entityType(), event.entityId(), event.eventId(), event.changeType());
        return Outcome.STORED;
    }
}
