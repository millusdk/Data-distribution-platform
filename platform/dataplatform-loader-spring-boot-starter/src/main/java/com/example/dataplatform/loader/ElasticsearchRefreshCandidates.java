package com.example.dataplatform.loader;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.List;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import com.example.dataplatform.contract.DocumentMetadata;

/**
 * Finds the documents of an index that were refreshed longest ago, by the hidden refresh time
 * the loader stores ({@link DocumentMetadata#REFRESHED_AT_PATH}). Documents without one come
 * first: every loader write sets it, but a document can still lack it, for example when it was
 * restored from an older snapshot or written by something other than a loader.
 */
public class ElasticsearchRefreshCandidates implements RefreshCandidates {

    private final ElasticsearchClient client;
    private final String index;

    public ElasticsearchRefreshCandidates(ElasticsearchClient client, String index) {
        this.client = client;
        this.index = index;
    }

    @Override
    public List<String> oldest(Instant refreshedBefore, int limit) {
        try {
            SearchResponse<Void> response = client.search(s -> s
                    .index(index)
                    .size(limit)
                    .source(src -> src.fetch(false))
                    .query(q -> q.bool(b -> b
                            .should(sh -> sh.range(r -> r.date(d -> d
                                    .field(DocumentMetadata.REFRESHED_AT_PATH)
                                    .lt(refreshedBefore.toString()))))
                            .should(sh -> sh.bool(n -> n.mustNot(m -> m.exists(e -> e
                                    .field(DocumentMetadata.REFRESHED_AT_PATH)))))
                            .minimumShouldMatch("1")))
                    .sort(o -> o.field(f -> f
                            .field(DocumentMetadata.REFRESHED_AT_PATH)
                            .order(SortOrder.Asc)
                            .missing(FieldValue.of("_first")))),
                    Void.class);
            return response.hits().hits().stream().map(Hit::id).toList();
        }
        catch (IOException ex) {
            throw new UncheckedIOException("Could not search " + index + " for documents to refresh", ex);
        }
    }
}
