package com.example.dataplatform.service;

/**
 * Asks a search to run on a snapshot of the index (an Elasticsearch point in time), so a
 * client can page through results that don't change underneath it.
 * <p>
 * Pass a snapshot without an id to open a new one; the page's {@link PageInfo#snapshot()} then
 * holds the id to pass with the next pages. Each search on a snapshot keeps it open for another
 * {@code dataplatform.service.snapshot-keep-alive}. Binds to the GraphQL input
 * {@code SnapshotInput}.
 *
 * @param id the snapshot to continue, or {@code null} to open a new one
 */
public record Snapshot(String id) {

    public static Snapshot open() {
        return new Snapshot(null);
    }

    public static Snapshot of(String id) {
        return new Snapshot(id);
    }
}
