package com.example.dataplatform.loader;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.util.Set;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.util.BinaryData;
import co.elastic.clients.util.ContentType;
import com.example.dataplatform.contract.DocumentMetadata;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@link DocumentStore} backed by Elasticsearch.
 * <p>
 * Documents are written through the index alias ({@code dp-<system>-<entityType>}). Indexes are
 * created outside the applications, with their mappings (by the hosting provider; locally by the
 * {@code elasticsearch-bootstrap} container). Writes require the alias to exist, so a loader
 * never creates an index with a guessed (dynamic) mapping: while the index is missing, the write
 * fails and the event is retried.
 * <p>
 * Writes are unconditional: the loader always stores what the internal system returned.
 * <p>
 * A failed write is only treated as unprocessable (dead-lettered without retries) when
 * Elasticsearch rejects the document itself, see {@link #DOCUMENT_ERRORS}. Every other failure
 * is retried, including 400 responses about the index rather than the document: an alias
 * without a write index (during a reindex) and a closed index both return 400.
 */
public class ElasticsearchDocumentStore implements DocumentStore {

    /**
     * Error types with which Elasticsearch rejects the document itself, so retrying cannot
     * help until the document or the index mapping changes. Checked against Elasticsearch 9.5:
     * <ul>
     * <li>{@code strict_dynamic_mapping_exception}: a field the {@code strict} mapping doesn't
     * have;</li>
     * <li>{@code document_parsing_exception}: a value that doesn't fit its field's type, or a
     * document that exceeds the index's field limit;</li>
     * <li>{@code mapper_parsing_exception}: the same, as reported by older versions and some
     * field types;</li>
     * <li>{@code action_request_validation_exception}: an invalid request for this document,
     * such as an id longer than 512 bytes.</li>
     * </ul>
     */
    static final Set<String> DOCUMENT_ERRORS = Set.of(
            "strict_dynamic_mapping_exception",
            "document_parsing_exception",
            "mapper_parsing_exception",
            "action_request_validation_exception");

    private final ElasticsearchClient client;
    private final String index;
    private final JsonMapper jsonMapper;
    private final Clock clock;

    /** @param index the index alias to write to */
    public ElasticsearchDocumentStore(ElasticsearchClient client, String index, JsonMapper jsonMapper, Clock clock) {
        this.client = client;
        this.index = index;
        this.jsonMapper = jsonMapper;
        this.clock = clock;
    }

    @Override
    public void upsert(String id, ObjectNode document) {
        BinaryData body = BinaryData.of(jsonMapper.writeValueAsBytes(withMetadata(document)),
                ContentType.APPLICATION_JSON);
        try {
            client.index(i -> i.index(index).id(id).document(body).requireAlias(true));
        }
        catch (ElasticsearchException ex) {
            throw translateWriteFailure(ex, index, id);
        }
        catch (IOException ex) {
            throw new UncheckedIOException("Could not write document " + index + "/" + id, ex);
        }
    }

    /**
     * Sets the platform's own fields ({@link DocumentMetadata}) in the document: they replace
     * anything the source sent under that name.
     */
    ObjectNode withMetadata(ObjectNode document) {
        document.putObject(DocumentMetadata.FIELD)
                .put(DocumentMetadata.REFRESHED_AT, clock.instant().toString());
        return document;
    }

    @Override
    public void delete(String id) {
        try {
            client.delete(d -> d.index(index).id(id));
        }
        catch (ElasticsearchException ex) {
            // Missing document or missing index: either way there is nothing to delete
            if (ex.status() != 404) {
                throw translateWriteFailure(ex, index, id);
            }
        }
        catch (IOException ex) {
            throw new UncheckedIOException("Could not delete document " + index + "/" + id, ex);
        }
    }

    /**
     * Turns a failed write into an {@link UnprocessableEventException} if the document itself
     * was rejected, and into a retryable exception otherwise.
     */
    static RuntimeException translateWriteFailure(ElasticsearchException ex, String index, String id) {
        String type = errorType(ex);
        if (DOCUMENT_ERRORS.contains(type)) {
            // Retrying cannot help: dead-letter it, and replay it once the index definition has
            // been updated (or the source has fixed the data)
            return new UnprocessableEventException("Elasticsearch rejected the document " + index + "/" + id
                    + ": " + reason(ex), ex);
        }
        if (isMissingIndex(ex)) {
            return new IllegalStateException("Index alias " + index + " does not exist yet. Indexes are created "
                    + "outside the applications, by the hosting provider (locally by the elasticsearch-bootstrap "
                    + "container from infra/elasticsearch/indexes); has it been created?", ex);
        }
        return new IllegalStateException("Could not write document " + index + "/" + id + " (status "
                + ex.status() + (type != null ? ", " + type : "") + "): " + reason(ex), ex);
    }

    private static boolean isMissingIndex(ElasticsearchException ex) {
        String type = errorType(ex);
        return "index_not_found_exception".equals(type)
                || (type != null && type.contains("alias") && ex.status() == 404);
    }

    private static String errorType(ElasticsearchException ex) {
        return ex.error() != null ? ex.error().type() : null;
    }

    private static String reason(ElasticsearchException ex) {
        return ex.error() != null && ex.error().reason() != null ? ex.error().reason() : ex.getMessage();
    }
}
