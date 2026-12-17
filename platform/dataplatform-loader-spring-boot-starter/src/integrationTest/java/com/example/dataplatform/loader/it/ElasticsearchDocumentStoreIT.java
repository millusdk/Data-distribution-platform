package com.example.dataplatform.loader.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.example.dataplatform.loader.ElasticsearchDocumentStore;
import com.example.dataplatform.loader.UnprocessableEventException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * How the store classifies Elasticsearch's answers, checked against a real Elasticsearch:
 * a rejected document is unprocessable (dead-lettered at once); anything about the index is
 * retried.
 */
class ElasticsearchDocumentStoreIT {

    private static final String ALIAS = "dp-it-store-item";
    private static final Instant NOW = Instant.parse("2026-12-17T12:00:00Z");
    static final String MAPPING = """
            {
              "dynamic": "strict",
              "properties": {
                "name":  { "type": "text" },
                "price": { "type": "float" },
                "_dp":   { "properties": { "refreshedAt": { "type": "date" } } }
              }
            }""";

    private static final ElasticsearchClient client = Infrastructure.elasticsearch();
    private final ElasticsearchDocumentStore store =
            new ElasticsearchDocumentStore(client, JsonMapper.shared(), Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeAll
    static void createIndex() {
        Infrastructure.createIndex(client, ALIAS, MAPPING);
    }

    @Test
    void storesTheDocumentWithItsRefreshTime() throws IOException {
        store.upsert(ALIAS, "1", document(Map.of("name", "Mug", "price", 4.5)));

        @SuppressWarnings("unchecked")
        Map<String, Object> stored = client.get(g -> g.index(ALIAS).id("1"), Map.class).source();
        assertThat(stored).containsEntry("name", "Mug");
        assertThat(stored.get("_dp")).isEqualTo(Map.of("refreshedAt", NOW.toString()));
    }

    @Test
    void aFieldTheMappingDoesNotHaveIsUnprocessable() {
        assertThatThrownBy(() -> store.upsert(ALIAS, "2", document(Map.of("name", "Mug", "colour", "red"))))
                .isInstanceOf(UnprocessableEventException.class)
                .hasMessageContaining("dynamic introduction of [colour]");
    }

    @Test
    void aValueOfTheWrongTypeIsUnprocessable() {
        assertThatThrownBy(() -> store.upsert(ALIAS, "3", document(Map.of("price", "cheap"))))
                .isInstanceOf(UnprocessableEventException.class);
    }

    @Test
    void anIdOver512BytesIsUnprocessable() {
        assertThatThrownBy(() -> store.upsert(ALIAS, "x".repeat(513), document(Map.of("name", "Mug"))))
                .isInstanceOf(UnprocessableEventException.class);
    }

    @Test
    void aMissingAliasIsRetriedAndCreatesNoIndex() throws IOException {
        assertThatThrownBy(() -> store.upsert("dp-it-store-missing", "1", document(Map.of("name", "Mug"))))
                .isInstanceOf(IllegalStateException.class)
                .isNotInstanceOf(UnprocessableEventException.class)
                .hasMessageContaining("does not exist yet");

        assertThat(client.indices().exists(e -> e.index("dp-it-store-missing")).value()).isFalse();
    }

    @Test
    void anAliasWithoutAWriteIndexIsRetried() throws IOException {
        // As during a reindex: the alias points at two indexes and neither takes writes
        String alias = "dp-it-store-reindex";
        for (String index : new String[] { alias + "-a", alias + "-b" }) {
            client.indices().delete(d -> d.index(index).ignoreUnavailable(true));
            client.indices().create(c -> c.index(index).aliases(alias, a -> a));
        }

        assertThatThrownBy(() -> store.upsert(alias, "1", document(Map.of("name", "Mug"))))
                .isInstanceOf(IllegalStateException.class)
                .isNotInstanceOf(UnprocessableEventException.class);
    }

    @Test
    void deletingWhatIsNotThereSucceeds() {
        assertThatCode(() -> store.delete(ALIAS, "never-stored")).doesNotThrowAnyException();
        assertThatCode(() -> store.delete("dp-it-store-missing", "1")).doesNotThrowAnyException();
    }

    private static ObjectNode document(Map<String, Object> fields) {
        return JsonMapper.shared().valueToTree(fields);
    }
}
