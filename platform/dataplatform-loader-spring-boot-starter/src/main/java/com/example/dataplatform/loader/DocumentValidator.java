package com.example.dataplatform.loader;

import tools.jackson.databind.node.ObjectNode;

/**
 * Checks a fetched document before it is stored. A document that fails the check is not
 * stored: the event is dead-lettered at once and the previously stored version, if any, stays.
 */
@FunctionalInterface
public interface DocumentValidator {

    /** Accepts every document. */
    DocumentValidator NONE = (entityId, document) -> { };

    /**
     * @param entityId the entity the document belongs to, for the error message
     * @param document what the {@link EntityLoader} returned, as JSON
     * @throws UnprocessableEventException if the document must not be stored
     */
    void validate(String entityId, ObjectNode document);
}
