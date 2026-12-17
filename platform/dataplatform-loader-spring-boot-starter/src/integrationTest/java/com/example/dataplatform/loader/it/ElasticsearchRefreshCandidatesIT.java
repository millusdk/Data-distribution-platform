package com.example.dataplatform.loader.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Map;
import java.time.Instant;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.Refresh;
import com.example.dataplatform.loader.ElasticsearchRefreshCandidates;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The background refresh's query: documents never stamped first, then the oldest. */
class ElasticsearchRefreshCandidatesIT {

    private static final String ALIAS = "dp-it-refresh-item";
    private static final ElasticsearchClient client = Infrastructure.elasticsearch();

    private final ElasticsearchRefreshCandidates candidates = new ElasticsearchRefreshCandidates(client, ALIAS);

    @BeforeAll
    static void documents() throws IOException {
        Infrastructure.createIndex(client, ALIAS, ElasticsearchDocumentStoreIT.MAPPING);
        index("jan-3", "{\"name\":\"b\",\"_dp\":{\"refreshedAt\":\"2026-01-03T00:00:00Z\"}}");
        index("jan-1", "{\"name\":\"a\",\"_dp\":{\"refreshedAt\":\"2026-01-01T00:00:00Z\"}}");
        index("never", "{\"name\":\"c\"}");
        index("jun-1", "{\"name\":\"d\",\"_dp\":{\"refreshedAt\":\"2026-06-01T00:00:00Z\"}}");
    }

    private static void index(String id, String json) throws IOException {
        Map<?, ?> document = JsonMapper.shared().readValue(json, Map.class);
        client.index(i -> i.index(ALIAS).id(id).document(document).refresh(Refresh.True));
    }

    @Test
    void unstampedFirstThenOldestFirst() {
        assertThat(candidates.oldest(Instant.parse("2026-02-01T00:00:00Z"), 10))
                .containsExactly("never", "jan-1", "jan-3");
    }

    @Test
    void atMostTheBatchSize() {
        assertThat(candidates.oldest(Instant.parse("2026-02-01T00:00:00Z"), 2)).containsExactly("never", "jan-1");
    }

    @Test
    void recentlyRefreshedDocumentsAreLeftAlone() {
        assertThat(candidates.oldest(Instant.parse("2025-12-01T00:00:00Z"), 10)).containsExactly("never");
    }
}
