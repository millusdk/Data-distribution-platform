package com.example.dataplatform.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.BoolQuery;
import co.elastic.clients.elasticsearch.core.GetResponse;
import co.elastic.clients.elasticsearch.core.MgetResponse;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.elasticsearch.core.search.TotalHits;
import co.elastic.clients.elasticsearch.core.search.TotalHitsRelation;
import com.example.dataplatform.events.DocumentMetadata;
import com.example.dataplatform.service.query.ElasticsearchFilters;
import com.example.dataplatform.service.query.Filter;
import com.example.dataplatform.service.query.QueryFields;
import com.example.dataplatform.service.query.SearchArgumentParser;
import com.example.dataplatform.service.query.Sort;

/**
 * Read-only access to the documents of one index (alias) in the storage layer.
 * <p>
 * Create instances through {@link DocumentRepositoryFactory}, for an index the service owns.
 * The service creates its indexes at startup, so a missing index means it was deleted: reads
 * then fail ({@code index_not_found_exception}), rather than look like an index without data.
 *
 * @param <T> document type, deserialized from the stored JSON
 */
public class DocumentRepository<T> {

    /** Elasticsearch's default {@code index.max_result_window}. */
    private static final int MAX_RESULT_WINDOW = 10_000;

    /** Point-in-time ids are a few hundred characters per shard; anything far longer is not one. */
    private static final int MAX_SNAPSHOT_ID_LENGTH = 8_192;

    private final ElasticsearchClient client;
    private final ServiceProperties properties;
    private final String index;
    private final Class<T> documentType;
    private final QueryFields fields;
    private final List<String> searchFields;
    private final SearchArgumentParser arguments;

    /**
     * @param fields    what clients may filter and sort on; {@code null} if they may do neither
     * @param arguments parses the client's {@code filter} and {@code sort} against {@code fields}
     */
    DocumentRepository(ElasticsearchClient client, ServiceProperties properties, String index,
            Class<T> documentType, QueryFields fields, List<String> searchFields, SearchArgumentParser arguments) {
        this.client = client;
        this.properties = properties;
        this.index = Objects.requireNonNull(index);
        this.documentType = Objects.requireNonNull(documentType);
        this.fields = fields;
        this.searchFields = List.copyOf(searchFields);
        this.arguments = Objects.requireNonNull(arguments);
    }

    public String index() {
        return index;
    }

    public Optional<T> findById(String id) {
        try {
            GetResponse<T> response = client.get(g -> g.index(index).id(id).sourceExcludes(DocumentMetadata.FIELD),
                    documentType);
            return response.found() ? Optional.ofNullable(response.source()) : Optional.empty();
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
            MgetResponse<T> response = client.mget(
                    m -> m.index(index).ids(List.copyOf(ids)).sourceExcludes(DocumentMetadata.FIELD),
                    documentType);
            Map<String, T> result = new LinkedHashMap<>();
            response.docs().forEach(item -> {
                if (item.isResult() && item.result().found() && item.result().source() != null) {
                    result.put(item.result().id(), item.result().source());
                }
            });
            return result;
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /**
     * Searches with the arguments a client passed to a search field, see
     * {@link SearchArguments}. The {@code filter} and {@code sort} are checked against the
     * repository's {@link QueryFields}; anything invalid is an {@link InvalidQueryException}.
     */
    public DocumentPage<T> search(SearchArguments search) {
        return search(new DocumentQuery(search.search(), filter(search.filter()), sort(search.sort()),
                search.page(), search.size(), search.snapshot(), search.after(), search.exactCount()));
    }

    private Filter filter(Map<String, Object> input) {
        if (input == null || input.isEmpty()) {
            return null;
        }
        if (fields == null) {
            throw new InvalidQueryException("This search can't be filtered");
        }
        return arguments.filter(fields, input);
    }

    private List<Sort> sort(List<Map<String, Object>> input) {
        if (input == null || input.isEmpty()) {
            return List.of();
        }
        if (fields == null) {
            throw new InvalidQueryException("This search can't be sorted");
        }
        return arguments.sort(fields, input);
    }

    /**
     * Searches with a query the service built itself, e.g. with a filter of its own on top of
     * the client's. For a client's search, use {@link #search(SearchArguments)}.
     */
    public DocumentPage<T> search(DocumentQuery query) {
        int size = query.size() != null ? query.size() : properties.defaultPageSize();
        if (query.after() != null && query.page() != null) {
            throw new InvalidQueryException("page and after can't be combined: page with after pages from the cursor");
        }
        List<FieldValue> after = query.after() != null ? Cursor.decode(query.after()) : null;
        int page = query.page() != null ? query.page() : 0;
        if (size < 1 || size > properties.maxPageSize()) {
            throw new InvalidQueryException("size must be between 1 and " + properties.maxPageSize());
        }
        if (page < 0 || (long) (page + 1) * size > MAX_RESULT_WINDOW) {
            throw new InvalidQueryException("page is out of range: at most the first " + MAX_RESULT_WINDOW
                    + " results can be paged by number; use the cursor (after) to read further");
        }
        int from = after != null ? 0 : page * size;
        // One more than the page, to know whether more follow; within the result window
        int fetch = Math.min(size + 1, MAX_RESULT_WINDOW - from);
        boolean exactCount = Boolean.TRUE.equals(query.exactCount());
        if (query.text() != null && query.text().length() > properties.maxInputLength()) {
            throw new InvalidQueryException(
                    "search takes at most " + properties.maxInputLength() + " characters");
        }
        String timeout = properties.searchTimeout().toMillis() + "ms";
        String keepAlive = properties.snapshotKeepAlive().toMillis() + "ms";
        try {
            String snapshot = snapshotFor(query.snapshot(), keepAlive);
            SearchResponse<T> response = client.search(s -> {
                if (snapshot != null) {
                    // A point-in-time search names no index. Its id names the indexes it was
                    // opened on, and a client could pass one opened on an index this
                    // repository doesn't own: the _index filter (alias names work) keeps
                    // anything outside it out.
                    s.pit(p -> p.id(snapshot).keepAlive(k -> k.time(keepAlive)));
                }
                else {
                    s.index(index);
                }
                if (after != null) {
                    s.searchAfter(after);
                }
                s.timeout(timeout)
                        .from(from)
                        .size(fetch)
                        .trackTotalHits(t -> exactCount ? t.enabled(true) : t.count(properties.countLimit()))
                        // The platform's own fields are never part of what a service returns
                        .source(src -> src.filter(f -> f.excludes(DocumentMetadata.FIELD)))
                        .query(q -> q.bool(b -> buildQuery(b, query, snapshot != null)));
                addSort(s, query);
                return s;
            }, documentType);
            if (response.timedOut()) {
                // Elasticsearch stopped the search and returned what it had found so far;
                // an incomplete page would look like a complete one, so refuse it
                throw new SearchTimeoutException(index, properties.searchTimeout());
            }
            if (snapshot != null && hasMissingContext(response)) {
                // Some shards no longer hold the snapshot; the rest would give a partial page
                throw new SnapshotExpiredException();
            }
            TotalHits totalHits = response.hits().total();
            long total = totalHits != null ? totalHits.value() : 0;
            boolean totalExact = totalHits == null || totalHits.relation() == TotalHitsRelation.Eq;
            List<Hit<T>> hits = response.hits().hits();
            List<Hit<T>> pageHits = hits.size() > size ? hits.subList(0, size) : hits;
            boolean hasNext = hits.size() > size
                    // At the end of the result window no extra result could be fetched
                    || (fetch == size && (!totalExact || total > from + size));
            List<T> items = pageHits.stream().map(Hit::source).filter(Objects::nonNull).toList();
            String cursor = pageHits.isEmpty() ? null : Cursor.encode(pageHits.get(pageHits.size() - 1).sort());
            // Elasticsearch may hand out a new id for the snapshot; the latest one must be used
            String nextSnapshot = snapshot == null ? null : response.pitId() != null ? response.pitId() : snapshot;
            return new DocumentPage<>(items, PageInfo.of(after != null ? null : page, size, total, totalExact,
                    hasNext, nextSnapshot, cursor));
        }
        catch (ElasticsearchException ex) {
            if (query.snapshot() != null && query.snapshot().id() != null && isUnknownSnapshot(ex)) {
                throw new SnapshotExpiredException();
            }
            if (after != null && ex.status() == 400) {
                // Elasticsearch refuses sort values that don't fit the sort
                throw new InvalidQueryException("cursor doesn't fit this search: use it with the same search, "
                        + "filter and sort as the page it came from");
            }
            throw ex;
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** The point in time to search on: the given one, a newly opened one, or none. */
    private String snapshotFor(Snapshot snapshot, String keepAlive) throws IOException {
        if (snapshot == null) {
            return null;
        }
        if (snapshot.id() != null) {
            if (snapshot.id().isBlank() || snapshot.id().length() > MAX_SNAPSHOT_ID_LENGTH) {
                throw new SnapshotExpiredException();
            }
            return snapshot.id();
        }
        return client.openPointInTime(o -> o.index(index).keepAlive(k -> k.time(keepAlive))).id();
    }

    /**
     * The client's sort, then the tie-breaker, so documents that compare equal keep their
     * order between pages. Without a sort, a text search is ordered by relevance and a search
     * without text by the tie-breaker alone.
     */
    private void addSort(SearchRequest.Builder s, DocumentQuery query) {
        String tieBreaker = properties.tieBreakerField();
        boolean relevance = query.sort().isEmpty() && query.text() != null && !query.text().isBlank();
        if (relevance) {
            s.sort(o -> o.score(sc -> sc.order(SortOrder.Desc)));
        }
        for (Sort sort : query.sort()) {
            s.sort(o -> o.field(f -> f.field(sort.field())
                    .order(sort.ascending() ? SortOrder.Asc : SortOrder.Desc)));
        }
        if (query.sort().stream().noneMatch(sort -> sort.field().equals(tieBreaker))) {
            s.sort(o -> o.field(f -> f.field(tieBreaker).order(SortOrder.Asc)));
        }
    }

    private BoolQuery.Builder buildQuery(BoolQuery.Builder bool, DocumentQuery query, boolean onSnapshot) {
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
        if (onSnapshot) {
            bool.filter(f -> f.term(t -> t.field("_index").value(index)));
        }
        return bool;
    }

    private static boolean hasMissingContext(SearchResponse<?> response) {
        return response.shards() != null && response.shards().failures().stream()
                .anyMatch(failure -> "search_context_missing_exception".equals(failure.reason().type()));
    }

    /**
     * An expired point in time (404, reported as a search phase failure whose root cause is the
     * missing context), or an id that isn't one (400).
     */
    private static boolean isUnknownSnapshot(ElasticsearchException ex) {
        if (ex.error() == null) {
            return false;
        }
        if (ex.status() == 404) {
            return "search_context_missing_exception".equals(ex.error().type())
                    || ex.error().rootCause().stream()
                            .anyMatch(cause -> "search_context_missing_exception".equals(cause.type()));
        }
        return ex.status() == 400 && "illegal_argument_exception".equals(ex.error().type());
    }
}
