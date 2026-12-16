package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThat;

import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.ErrorResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Error types and statuses below are what Elasticsearch 9.5.6 returned for each case, with
 * {@code require_alias=true} as the store writes.
 */
class ElasticsearchDocumentStoreTest {

    @ParameterizedTest(name = "{2}: {0}")
    @CsvSource(delimiter = '|', textBlock = """
            strict_dynamic_mapping_exception    | 400 | unknown field under a strict mapping
            document_parsing_exception          | 400 | value doesn't fit the field type, or total fields limit exceeded
            mapper_parsing_exception            | 400 | value doesn't fit the field type (older versions)
            action_request_validation_exception | 400 | document id longer than 512 bytes
            """)
    void documentRejectionsAreUnprocessable(String type, int status, String description) {
        RuntimeException translated = translate(type, status);

        assertThat(translated).isInstanceOf(UnprocessableEventException.class)
                .hasMessageContaining("rejected the document dp-demo-item/1");
    }

    @ParameterizedTest(name = "{2}: {0}")
    @CsvSource(delimiter = '|', textBlock = """
            illegal_argument_exception        | 400 | alias without a write index, e.g. during a reindex
            index_closed_exception            | 400 | closed index
            cluster_block_exception           | 403 | index write block
            cluster_block_exception           | 429 | disk flood stage (read_only_allow_delete)
            es_rejected_execution_exception   | 429 | write queue full
            unavailable_shards_exception      | 503 | primary shard not available
            """)
    void indexAndClusterFailuresAreRetried(String type, int status, String description) {
        RuntimeException translated = translate(type, status);

        assertThat(translated).isNotInstanceOf(UnprocessableEventException.class)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("status " + status)
                .hasMessageContaining(type);
    }

    @Test
    void missingAliasIsRetriedWithAHint() {
        RuntimeException translated = translate("index_not_found_exception", 404);

        assertThat(translated).isNotInstanceOf(UnprocessableEventException.class)
                .hasMessageContaining("does not exist yet");
    }

    @Test
    void unfamiliarErrorTypeIsRetried() {
        assertThat(translate("some_future_exception", 400)).isNotInstanceOf(UnprocessableEventException.class);
    }

    private static RuntimeException translate(String type, int status) {
        ErrorResponse response = ErrorResponse.of(r -> r.status(status)
                .error(e -> e.type(type).reason("reason for " + type)));
        return ElasticsearchDocumentStore.translateWriteFailure(new ElasticsearchException("index", response),
                "dp-demo-item", "1");
    }
}
