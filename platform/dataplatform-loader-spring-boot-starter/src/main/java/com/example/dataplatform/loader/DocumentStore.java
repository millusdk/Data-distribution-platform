package com.example.dataplatform.loader;

import tools.jackson.databind.node.ObjectNode;

/**
 * Write side of the storage layer, as seen by the loaders: the documents of the one index this
 * loader writes to. Loaders never create indexes or mappings: those belong to the service that
 * reads the index.
 */
public interface DocumentStore {

    /**
     * Creates or replaces a document with the state fetched from the internal system. The store
     * may add the platform's own fields ({@link com.example.dataplatform.events.DocumentMetadata})
     * to {@code document} before it writes it.
     */
    void upsert(String id, ObjectNode document);

    /** Deletes a document; deleting a document that does not exist is not an error. */
    void delete(String id);
}
