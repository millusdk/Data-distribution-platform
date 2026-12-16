package com.example.dataplatform.service;

/**
 * The client asked to continue on a snapshot that has expired or never existed. Extends
 * {@link IllegalArgumentException}, so it is reported as a bad request.
 */
public class SnapshotExpiredException extends IllegalArgumentException {

    public SnapshotExpiredException() {
        super("The snapshot has expired or does not exist. Start a new one with an empty snapshot "
                + "and page through the results again.");
    }
}
