package com.example.dataplatform.loader;

import tools.jackson.databind.node.ObjectNode;

/**
 * Write side of the storage layer, as seen by the loaders: the documents of the one index this
 * loader writes to. Loaders never create indexes or mappings: indexes are created outside the
 * applications, and the service that reads the index checks its mapping.
 */
public interface DocumentStore {

    /**
     * Creates or replaces a document with the state fetched from the internal system. The store
     * may add the platform's own fields ({@link com.example.dataplatform.contract.DocumentMetadata})
     * to {@code document} before it writes it.
     */
    void upsert(String id, ObjectNode document);

    /** Deletes a document; deleting a document that does not exist is not an error. */
    void delete(String id);
}
