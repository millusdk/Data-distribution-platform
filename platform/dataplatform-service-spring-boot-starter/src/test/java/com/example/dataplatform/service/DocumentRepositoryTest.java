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
import java.util.function.Function;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.ErrorResponse;
import co.elastic.clients.elasticsearch._types.ShardFailure;
import co.elastic.clients.elasticsearch._types.SortOptions;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch.core.OpenPointInTimeRequest;
import co.elastic.clients.elasticsearch.core.OpenPointInTimeResponse;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.TotalHitsRelation;
import co.elastic.clients.util.ObjectBuilder;
import com.example.dataplatform.service.query.Sort;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class DocumentRepositoryTest {

    record Doc(String id) {
    }

    private final ElasticsearchClient client = mock(ElasticsearchClient.class);
    private final DocumentRepository<Doc> repository = new DocumentRepository<>(client, ServiceProperties.defaults(),
            "dp-demo-doc", Doc.class, List.of("name"));

    @Test
    void searchesWithTheConfiguredTimeout() throws Exception {
        assertThat(searched(DocumentQuery.text("lamp", null, null)).timeout()).isEqualTo("5000ms");
    }

    @Test
    void timedOutSearchIsRefusedInsteadOfReturningAPartialPage() throws Exception {
        when(client.search(anyRequest(), eq(Doc.class))).thenReturn(response(true, null));

        assertThatExceptionOfType(SearchTimeoutException.class)
                .isThrownBy(() -> repository.search(DocumentQuery.text("lamp", null, null)))
                .withMessageContaining("dp-demo-doc");
    }

    @Test
    void searchTextHasAMaximumLength() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> repository.search(DocumentQuery.text("x".repeat(257), null, null)))
                .withMessageContaining("at most 256 characters");
        verifyNoInteractions(client);
    }

    @Test
    void searchWithoutTextOrSortIsOrderedByTheTieBreaker() throws Exception {
        assertThat(sorts(searched(new DocumentQuery(null, null, null, null, null)))).containsExactly("id:Asc");
    }

    @Test
    void textSearchWithoutSortIsOrderedByRelevanceThenTheTieBreaker() throws Exception {
        assertThat(sorts(searched(DocumentQuery.text("lamp", null, null)))).containsExactly("_score:Desc", "id:Asc");
    }

    @Test
    void tieBreakerFollowsTheClientsSort() throws Exception {
        assertThat(sorts(searched(new DocumentQuery("lamp", null, List.of(new Sort("price", false)), null, null))))
                .containsExactly("price:Desc", "id:Asc");
    }

    @Test
    void tieBreakerIsNotAddedTwice() throws Exception {
        assertThat(sorts(searched(new DocumentQuery(null, null,
                List.of(new Sort("price", true), new Sort("id", false)), null, null))))
                .containsExactly("price:Asc", "id:Desc");
    }

    @Test
    void searchWithoutSnapshotNamesTheIndex() throws Exception {
        SearchRequest request = searched(DocumentQuery.text("lamp", null, null));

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
                .isThrownBy(() -> repository.search(DocumentQuery.text("lamp", null, null)));
        assertThatExceptionOfType(ElasticsearchException.class).isThrownBy(() -> repository.findById("1"));
        assertThatExceptionOfType(ElasticsearchException.class)
                .isThrownBy(() -> repository.findAllById(List.of("1", "2")));
    }

    private static DocumentQuery query(Snapshot snapshot) {
        return new DocumentQuery(null, null, null, 1, 10, snapshot);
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
