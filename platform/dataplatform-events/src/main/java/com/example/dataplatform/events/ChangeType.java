package com.example.dataplatform.events;

/**
 * Kind of change that happened in the internal system.
 */
public enum ChangeType {
    /** The entity was created or updated: the loader fetches the current state and stores it. */
    UPSERT,
    /** The entity was removed: the loader deletes it from the storage layer. */
    DELETE
}
