package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.json.JsonMapper;

/** The loader stores the refresh time in every document, under the hidden {@code _dp} object. */
class DocumentMetadataStampTest {

    private static final Instant NOW = Instant.parse("2026-12-16T12:00:00Z");

    private final ElasticsearchDocumentStore store = new ElasticsearchDocumentStore(null, JsonMapper.shared(),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void rawJsonGetsTheRefreshTime() {
        ObjectNode stored = store.withMetadata("1", RawJson.of("{\"id\":\"1\",\"name\":\"Mug\"}"));

        assertThat(stored.toString())
                .isEqualTo("{\"id\":\"1\",\"name\":\"Mug\",\"_dp\":{\"refreshedAt\":\"2026-12-16T12:00:00Z\"}}");
    }

    @Test
    void documentsOfACustomLoaderGetItToo() {
        record Item(String id, String name) {
        }

        ObjectNode stored = store.withMetadata("1", new Item("1", "Mug"));

        assertThat(stored.path("name").asString()).isEqualTo("Mug");
        assertThat(stored.path("_dp").path("refreshedAt").asString()).isEqualTo("2026-12-16T12:00:00Z");
    }

    @Test
    void aSourceFieldWithTheSameNameIsReplaced() {
        ObjectNode stored = store.withMetadata("1", Map.of("_dp", Map.of("refreshedAt", "1999-01-01T00:00:00Z",
                "other", "x")));

        assertThat(stored.path("_dp").toString()).isEqualTo("{\"refreshedAt\":\"2026-12-16T12:00:00Z\"}");
    }

    @Test
    void aDocumentThatIsNoJsonObjectIsUnprocessable() {
        assertThatExceptionOfType(UnprocessableEventException.class)
                .isThrownBy(() -> store.withMetadata("1", RawJson.of("[1, 2]")))
                .withMessageContaining("not a JSON object");
        assertThatExceptionOfType(UnprocessableEventException.class)
                .isThrownBy(() -> store.withMetadata("1", RawJson.of("{ broken")))
                .withMessageContaining("not valid JSON");
    }
}
