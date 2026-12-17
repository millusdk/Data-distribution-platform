package com.example.dataplatform.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.ErrorResponse;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.ShardFailure;
import co.elastic.clients.elasticsearch._types.SortOptions;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch.core.OpenPointInTimeRequest;
import co.elastic.clients.elasticsearch.core.OpenPointInTimeResponse;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.elasticsearch.core.search.TotalHitsRelation;
import co.elastic.clients.util.ObjectBuilder;
import com.example.dataplatform.service.query.QueryFields;
import com.example.dataplatform.service.query.SearchArgumentParser;
import com.example.dataplatform.service.query.Sort;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class DocumentRepositoryTest {

    record Doc(String id) {
    }

    private static final QueryFields FIELDS = QueryFields.builder("Doc").id("id", "id").number("price", "price")
            .build();
    private static final SearchArgumentParser ARGUMENTS = new SearchArgumentParser(TestProperties.service());

    private final ElasticsearchClient client = mock(ElasticsearchClient.class);
    private final DocumentRepository<Doc> repository = new DocumentRepository<>(client, TestProperties.service(),
            "dp-demo-doc", Doc.class, FIELDS, List.of("name"), ARGUMENTS);

    @Test
    void searchesWithTheConfiguredTimeout() throws Exception {
        assertThat(searched(text("lamp")).timeout()).isEqualTo("5000ms");
    }

    @Test
    void timedOutSearchIsRefusedInsteadOfReturningAPartialPage() throws Exception {
        when(client.search(anyRequest(), eq(Doc.class))).thenReturn(response(true, null));

        assertThatExceptionOfType(SearchTimeoutException.class)
                .isThrownBy(() -> repository.search(text("lamp")))
                .withMessageContaining("dp-demo-doc");
    }

    @Test
    void searchTextHasAMaximumLength() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> repository.search(text("x".repeat(257))))
                .withMessageContaining("at most 256 characters");
        verifyNoInteractions(client);
    }

    @Test
    void searchWithoutTextOrSortIsOrderedByTheTieBreaker() throws Exception {
        assertThat(sorts(searched(DocumentQuery.builder().build()))).containsExactly("id:Asc");
    }

    @Test
    void textSearchWithoutSortIsOrderedByRelevanceThenTheTieBreaker() throws Exception {
        assertThat(sorts(searched(text("lamp")))).containsExactly("_score:Desc", "id:Asc");
    }

    @Test
    void tieBreakerFollowsTheClientsSort() throws Exception {
        assertThat(sorts(searched(DocumentQuery.builder().text("lamp").sort(new Sort("price", false)).build())))
                .containsExactly("price:Desc", "id:Asc");
    }

    @Test
    void tieBreakerIsNotAddedTwice() throws Exception {
        assertThat(sorts(searched(DocumentQuery.builder().sort(new Sort("price", true), new Sort("id", false)).build())))
                .containsExactly("price:Asc", "id:Desc");
    }

    @Test
    void clientArgumentsAreParsedWithTheRepositorysFields() throws Exception {
        when(client.search(anyRequest(), eq(Doc.class))).thenReturn(response(false, null));

        repository.search(new SearchArguments("lamp", Map.of("price", Map.of("gt", 15)),
                List.of(Map.of("field", "PRICE", "direction", "DESC")), 2, 10, null, null, true));

        SearchRequest request = captureSearch();
        assertThat(sorts(request)).containsExactly("price:Desc", "id:Asc");
        assertThat(request.query().bool().filter()).singleElement()
                .satisfies(filter -> assertThat(filter.range().number().gt()).isEqualTo(15.0));
        assertThat(request.from()).isEqualTo(20);
        assertThat(request.trackTotalHits().enabled()).isTrue();
    }

    @Test
    void clientArgumentsOutsideTheFieldsAreABadRequest() {
        assertThatExceptionOfType(InvalidQueryException.class)
                .isThrownBy(() -> repository.search(new SearchArguments(null, Map.of("weight", Map.of("gt", 1)),
                        null, null, null, null, null, null)))
                .withMessageContaining("weight");
        assertThatExceptionOfType(InvalidQueryException.class)
                .isThrownBy(() -> repository.search(new SearchArguments(null, null,
                        List.of(Map.of("field", "WEIGHT")), null, null, null, null, null)))
                .withMessageContaining("WEIGHT");
        verifyNoInteractions(client);
    }

    @Test
    void aRepositoryWithoutFieldsCanOnlyBeSearchedByText() throws Exception {
        DocumentRepository<Doc> textOnly = new DocumentRepository<>(client, TestProperties.service(),
                "dp-demo-doc", Doc.class, null, List.of("name"), ARGUMENTS);

        assertThatExceptionOfType(InvalidQueryException.class)
                .isThrownBy(() -> textOnly.search(new SearchArguments(null, Map.of("id", Map.of("eq", "1")),
                        null, null, null, null, null, null)))
                .withMessage("This search can't be filtered");
        assertThatExceptionOfType(InvalidQueryException.class)
                .isThrownBy(() -> textOnly.search(new SearchArguments(null, null, List.of(Map.of("field", "ID")),
                        null, null, null, null, null)))
                .withMessage("This search can't be sorted");

        when(client.search(anyRequest(), eq(Doc.class))).thenReturn(response(false, null));
        textOnly.search(new SearchArguments("lamp", Map.of(), List.of(), null, null, null, null, null));
        assertThat(sorts(captureSearch())).containsExactly("_score:Desc", "id:Asc");
    }

    @Test
    void searchWithoutSnapshotNamesTheIndex() throws Exception {
        SearchRequest request = searched(text("lamp"));

        assertThat(request.index()).containsExactly("dp-demo-doc");
        assertThat(request.pit()).isNull();
        verify(client, never()).openPointInTime(anyOpenRequest());
    }

    @Test
    void newSnapshotIsOpenedOnTheIndexAndReturned() throws Exception {
        when(client.openPointInTime(anyOpenRequest())).thenReturn(OpenPointInTimeResponse.of(r -> r.id("pit-1")
                .shards(s -> s.total(1).successful(1).failed(0))));
        when(client.search(anyRequest(), eq(Doc.class))).thenReturn(response(false, "pit-1"));

        DocumentPage<Doc> page = repository.search(query(Snapshot.open()));

        OpenPointInTimeRequest open = captureOpen();
        assertThat(open.index()).containsExactly("dp-demo-doc");
        assertThat(open.keepAlive().time()).isEqualTo("60000ms");
        SearchRequest request = captureSearch();
        assertThat(request.pit().id()).isEqualTo("pit-1");
        assertThat(request.pit().keepAlive().time()).isEqualTo("60000ms");
        assertThat(request.index()).isEmpty();
        assertThat(page.pageInfo().snapshot()).isEqualTo("pit-1");
    }

    @Test
    void snapshotIsContinuedAndItsLatestIdReturned() throws Exception {
        when(client.search(anyRequest(), eq(Doc.class))).thenReturn(response(false, "pit-2"));

        DocumentPage<Doc> page = repository.search(query(Snapshot.of("pit-1")));

        verify(client, never()).openPointInTime(anyOpenRequest());
        assertThat(captureSearch().pit().id()).isEqualTo("pit-1");
        assertThat(page.pageInfo().snapshot()).isEqualTo("pit-2");
    }

    @Test
    void snapshotSearchIsLimitedToTheRepositorysIndex() throws Exception {
        when(client.search(anyRequest(), eq(Doc.class))).thenReturn(response(false, "pit-1"));

        repository.search(query(Snapshot.of("pit-1")));

        assertThat(captureSearch().query().bool().filter())
                .anySatisfy(filter -> {
                    assertThat(filter.term().field()).isEqualTo("_index");
                    assertThat(filter.term().value().stringValue()).isEqualTo("dp-demo-doc");
                });
    }

    @Test
    void expiredOrUnknownSnapshotIsABadRequest() throws Exception {
        // An expired snapshot as Elasticsearch 9.5 reports it, an older form, and a malformed id
        ElasticsearchException expired = new ElasticsearchException("search", ErrorResponse.of(e -> e.status(404)
                .error(c -> c.type("search_phase_execution_exception").reason("all shards failed")
                        .rootCause(r -> r.type("search_context_missing_exception").reason("No search context")))));
        for (var error : List.of(expired, error(404, "search_context_missing_exception"),
                error(400, "illegal_argument_exception"))) {
            when(client.search(anyRequest(), eq(Doc.class))).thenThrow(error);

            assertThatExceptionOfType(SnapshotExpiredException.class)
                    .isThrownBy(() -> repository.search(query(Snapshot.of("pit-1"))))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void snapshotMissingOnSomeShardsIsNotReturnedAsAPartialPage() throws Exception {
        SearchResponse<Doc> partial = SearchResponse.of(r -> r.took(5).timedOut(false).pitId("pit-1")
                .shards(s -> s.total(2).successful(1).failed(1).failures(ShardFailure.of(f -> f.shard(1)
                        .reason(c -> c.type("search_context_missing_exception").reason("No search context")))))
                .hits(h -> h.hits(List.of()).total(t -> t.value(0).relation(TotalHitsRelation.Eq))));
        when(client.search(anyRequest(), eq(Doc.class))).thenReturn(partial);

        assertThatExceptionOfType(SnapshotExpiredException.class)
                .isThrownBy(() -> repository.search(query(Snapshot.of("pit-1"))));
    }

    @Test
    void absurdSnapshotIdIsRejectedWithoutAskingElasticsearch() {
        assertThatExceptionOfType(SnapshotExpiredException.class)
                .isThrownBy(() -> repository.search(query(Snapshot.of(" "))));
        assertThatExceptionOfType(SnapshotExpiredException.class)
                .isThrownBy(() -> repository.search(query(Snapshot.of("x".repeat(10_000)))));
        verifyNoInteractions(client);
    }

    @Test
    @SuppressWarnings("unchecked")
    void missingIndexIsAnErrorNotAnEmptyResult() throws Exception {
        ElasticsearchException missing = error(404, "index_not_found_exception");
        when(client.search(anyRequest(), eq(Doc.class))).thenThrow(missing);
        when(client.get(any(Function.class), eq(Doc.class))).thenThrow(missing);
        when(client.mget(any(Function.class), eq(Doc.class))).thenThrow(missing);

        assertThatExceptionOfType(ElasticsearchException.class)
                .isThrownBy(() -> repository.search(text("lamp")));
        assertThatExceptionOfType(ElasticsearchException.class).isThrownBy(() -> repository.findById("1"));
        assertThatExceptionOfType(ElasticsearchException.class)
                .isThrownBy(() -> repository.findAllById(List.of("1", "2")));
    }

    @Test
    void countsUpToTheLimitByDefault() throws Exception {
        assertThat(searched(text("lamp")).trackTotalHits().count()).isEqualTo(10_000);
    }

    @Test
    void anExactCountCanBeAsked() throws Exception {
        assertThat(searched(paged(null, 10, null, true)).trackTotalHits().enabled()).isTrue();
    }

    @Test
    void aCountAtTheLimitIsNotExact() throws Exception {
        when(client.search(anyRequest(), eq(Doc.class))).thenReturn(response(List.of(), 10_000, TotalHitsRelation.Gte));

        PageInfo info = repository.search(text("lamp")).pageInfo();

        assertThat(info.totalElements()).isEqualTo(10_000);
        assertThat(info.totalElementsExact()).isFalse();
    }

    @Test
    void fetchesOneMoreThanThePageToKnowWhetherMoreFollow() throws Exception {
        when(client.search(anyRequest(), eq(Doc.class))).thenReturn(response(hits("1", "2", "3"), 10_000,
                TotalHitsRelation.Gte));

        DocumentPage<Doc> page = repository.search(paged(null, 2, null, null));

        assertThat(captureSearch().size()).isEqualTo(3);
        assertThat(page.items()).containsExactly(new Doc("1"), new Doc("2"));
        assertThat(page.pageInfo().hasNext()).isTrue();
        assertThat(page.pageInfo().page()).isZero();
        assertThat(describe(Cursor.decode(page.pageInfo().cursor()))).containsExactly("String:2");
    }

    @Test
    void theLastPageHasNoNext() throws Exception {
        when(client.search(anyRequest(), eq(Doc.class))).thenReturn(response(hits("1", "2"), 2, TotalHitsRelation.Eq));

        assertThat(repository.search(paged(null, 2, null, null)).pageInfo().hasNext()).isFalse();
    }

    @Test
    void aCursorContinuesRightAfterItsResult() throws Exception {
        when(client.search(anyRequest(), eq(Doc.class))).thenReturn(response(hits("3"), 3, TotalHitsRelation.Eq));
        String cursor = Cursor.encode(List.of(FieldValue.of(12.5), FieldValue.of("2")));

        PageInfo info = repository.search(paged(null, 2, cursor, null)).pageInfo();

        SearchRequest request = captureSearch();
        assertThat(describe(request.searchAfter())).containsExactly("Double:12.5", "String:2");
        assertThat(request.from()).isZero();
        assertThat(info.page()).isNull();
        assertThat(info.hasNext()).isFalse();
    }

    @Test
    void theLastPageOfTheResultWindowStillKnowsWhetherMoreFollow() throws Exception {
        when(client.search(anyRequest(), eq(Doc.class))).thenReturn(response(hits("x"), 10_000, TotalHitsRelation.Gte));

        PageInfo info = repository.search(paged(99, 100, null, null)).pageInfo();

        assertThat(captureSearch().size()).isEqualTo(100);
        assertThat(info.hasNext()).isTrue();
    }

    @Test
    void pageAndCursorCantBeCombinedAndCursorsAreChecked() {
        String cursor = Cursor.encode(List.of(FieldValue.of("2")));
        assertThatIllegalArgumentException().isThrownBy(() -> repository.search(paged(1, 10, cursor, null)))
                .withMessageContaining("page and after");
        assertThatIllegalArgumentException().isThrownBy(() -> repository.search(paged(null, 10, "not a cursor", null)))
                .withMessageContaining("cursor is not valid");
        assertThatIllegalArgumentException().isThrownBy(() -> repository.search(paged(100, 100, null, null)))
                .withMessageContaining("use the cursor");
        verifyNoInteractions(client);
    }

    @Test
    void aCursorThatDoesntFitTheSortIsABadRequest() throws Exception {
        when(client.search(anyRequest(), eq(Doc.class))).thenThrow(error(400, "illegal_argument_exception"));

        assertThatIllegalArgumentException()
                .isThrownBy(() -> repository.search(paged(null, 10, Cursor.encode(List.of(FieldValue.of(1L))), null)))
                .withMessageContaining("doesn't fit this search");
    }

    private static List<String> describe(List<FieldValue> values) {
        return values.stream().map(v -> v._kind() + ":" + v._get()).toList();
    }

    private static DocumentQuery text(String text) {
        return DocumentQuery.builder().text(text).build();
    }

    private static DocumentQuery paged(Integer page, int size, String after, Boolean exactCount) {
        return DocumentQuery.builder().page(page).size(size).after(after).exactCount(exactCount).build();
    }

    private static List<Hit<Doc>> hits(String... ids) {
        return java.util.Arrays.stream(ids)
                .map(id -> Hit.<Doc>of(h -> h.index("dp-demo-doc").id(id).source(new Doc(id)).sort(FieldValue.of(id))))
                .toList();
    }

    private static SearchResponse<Doc> response(List<Hit<Doc>> hits, long total, TotalHitsRelation relation) {
        return SearchResponse.of(r -> r.took(5).timedOut(false)
                .shards(s -> s.total(1).successful(1).failed(0))
                .hits(h -> h.hits(hits).total(t -> t.value(total).relation(relation))));
    }

    private static DocumentQuery query(Snapshot snapshot) {
        return DocumentQuery.builder().page(1).size(10).snapshot(snapshot).build();
    }

    private SearchRequest searched(DocumentQuery query) throws Exception {
        when(client.search(anyRequest(), eq(Doc.class))).thenReturn(response(false, null));
        repository.search(query);
        return captureSearch();
    }

    private SearchRequest captureSearch() throws Exception {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Function<SearchRequest.Builder, ObjectBuilder<SearchRequest>>> request =
                ArgumentCaptor.forClass(Function.class);
        verify(client).search(request.capture(), eq(Doc.class));
        return request.getValue().apply(new SearchRequest.Builder()).build();
    }

    private OpenPointInTimeRequest captureOpen() throws Exception {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Function<OpenPointInTimeRequest.Builder, ObjectBuilder<OpenPointInTimeRequest>>> request =
                ArgumentCaptor.forClass(Function.class);
        verify(client).openPointInTime(request.capture());
        return request.getValue().apply(new OpenPointInTimeRequest.Builder()).build();
    }

    private static List<String> sorts(SearchRequest request) {
        return request.sort().stream().map(DocumentRepositoryTest::describe).toList();
    }

    private static String describe(SortOptions sort) {
        if (sort.isScore()) {
            return "_score:" + order(sort.score().order());
        }
        return sort.field().field() + ":" + order(sort.field().order());
    }

    private static String order(SortOrder order) {
        return order == SortOrder.Desc ? "Desc" : "Asc";
    }

    private static Function<SearchRequest.Builder, ObjectBuilder<SearchRequest>> anyRequest() {
        return any();
    }

    private static Function<OpenPointInTimeRequest.Builder, ObjectBuilder<OpenPointInTimeRequest>> anyOpenRequest() {
        return any();
    }

    private static ElasticsearchException error(int status, String type) {
        return new ElasticsearchException("search", ErrorResponse.of(e -> e.status(status)
                .error(c -> c.type(type).reason("test"))));
    }

    private static SearchResponse<Doc> response(boolean timedOut, String pitId) {
        return SearchResponse.of(r -> r.took(5).timedOut(timedOut).pitId(pitId)
                .shards(s -> s.total(1).successful(1).failed(0))
                .hits(h -> h.hits(List.of()).total(t -> t.value(0).relation(TotalHitsRelation.Eq))));
    }
}
