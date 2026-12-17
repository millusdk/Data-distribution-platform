package com.example.dataplatform.loader;

import java.util.Optional;

import com.example.dataplatform.events.ChangeEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Applies a change event to the storage layer: fetches the current state of the entity
 * through the {@link EntityLoader} and stores it in the loader's index, or removes the
 * document when the entity no longer exists.
 * <p>
 * The internal system is the source of truth and always wins: an event only says which entity
 * changed, every event fetches the current state, and what the fetch returns is written without
 * comparing it to what is stored. Processing the same event twice, or events out of order,
 * therefore converges to the internal system's state.
 * <p>
 * Whatever the {@link EntityLoader} returns is turned into a JSON object here, once; the
 * validator and the store work on that object. Something that isn't a JSON object can't be
 * stored, so its event is dead-lettered.
 * <p>
 * The document id is always the {@code entityId} of the event, whether the entity is stored or
 * removed, so a removal deletes exactly the document an earlier event stored.
 */
public class ChangeEventProcessor {

    private static final Logger log = LoggerFactory.getLogger(ChangeEventProcessor.class);

    private final LoaderProperties properties;
    private final EntityLoader<?> loader;
    private final DocumentStore store;
    private final DocumentValidator validator;
    private final JsonMapper jsonMapper;

    /**
     * @param validator  checks each fetched document before it is stored, e.g. against the
     *                   JSON Schema of {@code dataplatform.loader.schema};
     *                   {@link DocumentValidator#NONE} for no check
     * @param jsonMapper turns the documents of a custom {@link EntityLoader} into JSON
     */
    public ChangeEventProcessor(LoaderProperties properties, EntityLoader<?> loader, DocumentStore store,
            DocumentValidator validator, JsonMapper jsonMapper) {
        this.properties = properties;
        this.loader = loader;
        this.store = store;
        this.validator = validator;
        this.jsonMapper = jsonMapper;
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
        Optional<?> fetched = loader.fetch(documentId);
        if (fetched.isEmpty()) {
            store.delete(index, documentId);
            log.debug("Removed {} {}: it no longer exists (event {})",
                    event.entityType(), event.entityId(), event.eventId());
            return Outcome.REMOVED;
        }
        ObjectNode document = toJsonObject(documentId, fetched.get());
        validator.validate(documentId, document);
        store.upsert(index, documentId, document);
        log.debug("Stored {} {} (event {})",
                event.entityType(), event.entityId(), event.eventId());
        return Outcome.STORED;
    }

    private ObjectNode toJsonObject(String documentId, Object document) {
        JsonNode tree;
        try {
            tree = document instanceof JsonNode node ? node : jsonMapper.valueToTree(document);
        }
        catch (JacksonException ex) {
            throw new UnprocessableEventException("Document " + documentId + " can't be converted to JSON: "
                    + ex.getOriginalMessage(), ex);
        }
        if (!(tree instanceof ObjectNode object)) {
            throw new UnprocessableEventException("Document " + documentId + " is not a JSON object");
        }
        return object;
    }
}
