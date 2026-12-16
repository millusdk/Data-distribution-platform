package com.example.dataplatform.loader;

import java.io.IOException;
import java.io.UncheckedIOException;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.util.BinaryData;
import co.elastic.clients.util.ContentType;

/**
 * {@link DocumentStore} backed by Elasticsearch.
 * <p>
 * Documents are written through the index alias ({@code dp-<system>-<entityType>}), which the
 * service owning the index creates together with its mapping. Writes require the alias to
 * exist, so a loader that runs before its service never creates an index with a guessed
 * (dynamic) mapping; the write fails and the event is retried.
 * <p>
 * Writes are unconditional: the loader always stores what the internal system returned.
 */
public class ElasticsearchDocumentStore implements DocumentStore {

    private final ElasticsearchClient client;

    public ElasticsearchDocumentStore(ElasticsearchClient client) {
        this.client = client;
    }

    @Override
    public void upsert(String index, String id, Object document) {
        Object body = document instanceof RawJson raw
                ? BinaryData.of(raw.bytes(), ContentType.APPLICATION_JSON)
                : document;
        try {
            client.index(i -> i.index(index).id(id).document(body).requireAlias(true));
        }
        catch (ElasticsearchException ex) {
            if (isMissingIndex(ex)) {
                throw new IllegalStateException("Index alias " + index + " does not exist yet. It is created by "
                        + "the service that owns the index; is that service running?", ex);
            }
            if (ex.status() == 400) {
                // The document does not fit the index mapping (e.g. a new field in a "strict"
                // mapping). Retrying cannot help: dead-letter it, and replay it once the
                // service has updated the mapping.
                throw new UnprocessableEventException("Elasticsearch rejected the document " + index + "/" + id
                        + ": " + (ex.error() != null ? ex.error().reason() : ex.getMessage()), ex);
            }
            throw ex;
        }
        catch (IOException ex) {
            throw new UncheckedIOException("Could not write document " + index + "/" + id, ex);
        }
    }

    @Override
    public void delete(String index, String id) {
        try {
            client.delete(d -> d.index(index).id(id));
        }
        catch (ElasticsearchException ex) {
            // Missing document or missing index: either way there is nothing to delete
            if (ex.status() != 404) {
                throw ex;
            }
        }
        catch (IOException ex) {
            throw new UncheckedIOException("Could not delete document " + index + "/" + id, ex);
        }
    }

    private static boolean isMissingIndex(ElasticsearchException ex) {
        String type = ex.error() != null ? ex.error().type() : null;
        return "index_not_found_exception".equals(type)
                || (type != null && type.contains("alias") && ex.status() == 404);
    }
}
