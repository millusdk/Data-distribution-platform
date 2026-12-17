package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** The loader stores the refresh time in every document, under the hidden {@code _dp} object. */
class DocumentMetadataStampTest {

    private static final Instant NOW = Instant.parse("2026-12-16T12:00:00Z");

    private final ElasticsearchDocumentStore store = new ElasticsearchDocumentStore(null, "dp-test-item", JsonMapper.shared(),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void theDocumentGetsTheRefreshTime() {
        ObjectNode stored = store.withMetadata(json("{\"id\":\"1\",\"name\":\"Mug\"}"));

        assertThat(stored.toString())
                .isEqualTo("{\"id\":\"1\",\"name\":\"Mug\",\"_dp\":{\"refreshedAt\":\"2026-12-16T12:00:00Z\"}}");
    }

    @Test
    void aSourceFieldWithTheSameNameIsReplaced() {
        ObjectNode stored = store.withMetadata(
                json("{\"_dp\":{\"refreshedAt\":\"1999-01-01T00:00:00Z\",\"other\":\"x\"}}"));

        assertThat(stored.path("_dp").toString()).isEqualTo("{\"refreshedAt\":\"2026-12-16T12:00:00Z\"}");
    }

    private static ObjectNode json(String json) {
        return (ObjectNode) JsonMapper.shared().readTree(json);
    }
}
