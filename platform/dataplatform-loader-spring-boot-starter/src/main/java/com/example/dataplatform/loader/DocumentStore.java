package com.example.dataplatform.loader;

/**
 * Write side of the storage layer, as seen by the loaders. Loaders never create indexes or
 * mappings: those belong to the service that reads the index.
 */
public interface DocumentStore {

    /** Creates or replaces a document with the state fetched from the internal system. */
    void upsert(String index, String id, Object document);

    /** Deletes a document; deleting a document that does not exist is not an error. */
    void delete(String index, String id);
}
