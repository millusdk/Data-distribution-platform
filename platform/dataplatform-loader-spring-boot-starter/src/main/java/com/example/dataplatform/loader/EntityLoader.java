package com.example.dataplatform.loader;

import java.util.Optional;

/**
 * Fetches the current state of an entity from its internal system.
 * <p>
 * Most loaders need no code: configure {@code dataplatform.loader.source-url} and the starter
 * uses an {@link HttpJsonEntityLoader}, which stores the JSON returned by the internal system
 * as is. Provide an implementation as a Spring bean (instead of a {@code source-url}) only
 * when fetching needs code, for example to combine several calls or to read from something
 * other than an HTTP endpoint.
 * <p>
 * Whatever {@link #fetch} returns is stored: the internal system is the source of truth and
 * always wins. The document is stored under the {@code entityId} of the change event, so an
 * upsert and a later delete of the same entity always address the same document, and services
 * can look documents up by that id.
 *
 * @param <T> document type stored in Elasticsearch: a Jackson {@code ObjectNode} is stored as
 *            it is, any other type is converted to JSON first and must become a JSON object
 */
public interface EntityLoader<T> {

    /**
     * Fetches the current state of the entity from the internal system.
     *
     * @return the document to store, or empty if the entity no longer exists (it is then
     *         removed from the index)
     * @throws RuntimeException on transient failures; the event is retried and finally
     *         dead-lettered
     */
    Optional<T> fetch(String entityId);
}
