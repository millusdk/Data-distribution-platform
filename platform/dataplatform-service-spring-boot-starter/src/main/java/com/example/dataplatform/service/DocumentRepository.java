package com.example.dataplatform.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.BoolQuery;
import co.elastic.clients.elasticsearch.core.GetResponse;
import co.elastic.clients.elasticsearch.core.MgetResponse;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import com.example.dataplatform.service.query.ElasticsearchFilters;
import com.example.dataplatform.service.query.Sort;

/**
 * Read-only access to the documents of one index (alias) in the storage layer.
 * <p>
 * Create instances through {@link DocumentRepositoryFactory}. If the index does not exist
 * yet (no data loaded), reads return empty results instead of failing.
 *
 * @param <T> document type, deserialized from the stored JSON
 */
public class DocumentRepository<T> {

    /** Elasticsearch's default {@code index.max_result_window}. */
    private static final int MAX_RESULT_WINDOW = 10_000;

    private final ElasticsearchClient client;
    private final ServiceProperties properties;
    private final String index;
    private final Class<T> documentType;
    private final List<String> searchFields;

    DocumentRepository(ElasticsearchClient client, ServiceProperties properties, String index,
            Class<T> documentType, List<String> searchFields) {
        this.client = client;
        this.properties = properties;
        this.index = Objects.requireNonNull(index);
        this.documentType = Objects.requireNonNull(documentType);
        this.searchFields = List.copyOf(searchFields);
    }

    public String index() {
        return index;
    }

    public Optional<T> findById(String id) {
        try {
            GetResponse<T> response = client.get(g -> g.index(index).id(id), documentType);
            return response.found() ? Optional.ofNullable(response.source()) : Optional.empty();
        }
        catch (ElasticsearchException ex) {
            if (isIndexMissing(ex)) {
                return Optional.empty();
            }
            throw ex;
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /**
     * Fetches several documents in one round trip, e.g. from a GraphQL
     * {@code @BatchMapping}. Missing documents are left out.
     */
    public Map<String, T> findAllById(Collection<String> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        try {
            MgetResponse<T> response = client.mget(m -> m.index(index).ids(List.copyOf(ids)), documentType);
            Map<String, T> result = new java.util.LinkedHashMap<>();
            response.docs().forEach(item -> {
                if (item.isResult() && item.result().found() && item.result().source() != null) {
                    result.put(item.result().id(), item.result().source());
                }
            });
            return result;
        }
        catch (ElasticsearchException ex) {
            if (isIndexMissing(ex)) {
                return Map.of();
            }
            throw ex;
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public DocumentPage<T> search(DocumentQuery query) {
        int size = query.size() != null ? query.size() : properties.defaultPageSize();
        int page = query.page() != null ? query.page() : 0;
        if (size < 1 || size > properties.maxPageSize()) {
            throw new IllegalArgumentException("size must be between 1 and " + properties.maxPageSize());
        }
        if (page < 0 || (long) (page + 1) * size > MAX_RESULT_WINDOW) {
            throw new IllegalArgumentException(
                    "page is out of range: at most the first " + MAX_RESULT_WINDOW + " results can be paged");
        }
        if (query.text() != null && query.text().length() > properties.maxInputLength()) {
            throw new IllegalArgumentException(
                    "search takes at most " + properties.maxInputLength() + " characters");
        }
        String timeout = properties.searchTimeout().toMillis() + "ms";
        try {
            SearchResponse<T> response = client.search(s -> {
                s.index(index)
                        .timeout(timeout)
                        .from(page * size)
                        .size(size)
                        .trackTotalHits(t -> t.enabled(true))
                        .query(q -> q.bool(b -> buildQuery(b, query)));
                for (Sort sort : query.sort()) {
                    s.sort(o -> o.field(f -> f.field(sort.field())
                            .order(sort.ascending() ? SortOrder.Asc : SortOrder.Desc)));
                }
                return s;
            }, documentType);
            if (response.timedOut()) {
                // Elasticsearch stopped the search and returned what it had found so far;
                // an incomplete page would look like a complete one, so refuse it
                throw new SearchTimeoutException(index, properties.searchTimeout());
            }
            long total = response.hits().total() != null ? response.hits().total().value() : 0;
            List<T> items = response.hits().hits().stream().map(Hit::source).filter(Objects::nonNull).toList();
            return new DocumentPage<>(items, PageInfo.of(page, size, total));
        }
        catch (ElasticsearchException ex) {
            if (isIndexMissing(ex)) {
                return DocumentPage.empty(page, size);
            }
            throw ex;
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private BoolQuery.Builder buildQuery(BoolQuery.Builder bool, DocumentQuery query) {
        if (query.text() != null && !query.text().isBlank()) {
            if (searchFields.isEmpty()) {
                bool.must(m -> m.multiMatch(mm -> mm.query(query.text())));
            }
            else {
                bool.must(m -> m.multiMatch(mm -> mm.query(query.text()).fields(searchFields)));
            }
        }
        if (query.filter() != null) {
            bool.filter(ElasticsearchFilters.toQuery(query.filter()));
        }
        return bool;
    }

    private static boolean isIndexMissing(ElasticsearchException ex) {
        return ex.status() == 404 && "index_not_found_exception".equals(ex.error().type());
    }
}
