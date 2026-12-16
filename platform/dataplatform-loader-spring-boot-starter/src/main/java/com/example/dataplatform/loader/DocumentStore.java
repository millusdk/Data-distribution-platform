package com.example.dataplatform.loader;

import java.util.OptionalLong;

/**
 * Write side of the storage layer, as seen by the loaders.
 */
public interface DocumentStore {

    /** Makes sure the index (alias) for the entity type exists, creating it if needed. */
    void ensureIndex(String entityType);

    /**
     * Creates or replaces a document.
     *
     * @return {@code false} if the write was skipped because the index already holds a newer
     *         version
     */
    boolean upsert(String index, String id, Object document, OptionalLong version);

    /** Deletes a document; deleting a document that does not exist is not an error. */
    void delete(String index, String id);
}
