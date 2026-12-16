package com.example.dataplatform.loader;

import java.util.Optional;
import java.util.OptionalLong;

/**
 * The one piece of code a loader application has to write per entity type: how to fetch the
 * current state of an entity from the internal system.
 * <p>
 * Register implementations as Spring beans. The starter then declares the queue for the
 * entity type, consumes its change events and keeps the Elasticsearch index up to date.
 *
 * @param <T> document type stored in Elasticsearch (serialized as JSON)
 */
public interface EntityLoader<T> {

    /**
     * Entity type this loader handles; must match {@code entityType} in the change events,
     * e.g. {@code product}.
     */
    String entityType();

    /**
     * Fetches the current state of the entity from the internal system.
     *
     * @return the document to store, or empty if the entity no longer exists (it is then
     *         removed from the index)
     * @throws RuntimeException on transient failures; the event is retried and finally
     *         dead-lettered
     */
    Optional<T> fetch(String entityId);

    /** Id of the document in Elasticsearch. Defaults to the entity id from the event. */
    default String documentId(String entityId, T document) {
        return entityId;
    }

    /**
     * Monotonically increasing version of the entity in the internal system (for example a
     * revision number or last-modified timestamp in millis), if available.
     * <p>
     * When present, documents are written with Elasticsearch external versioning, so an older
     * state can never overwrite a newer one, even when events are processed concurrently.
     */
    default OptionalLong version(T document) {
        return OptionalLong.empty();
    }
}
