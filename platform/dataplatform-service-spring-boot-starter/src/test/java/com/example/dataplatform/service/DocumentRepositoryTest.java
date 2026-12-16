package com.example.dataplatform.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.function.Function;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.TotalHitsRelation;
import co.elastic.clients.util.ObjectBuilder;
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
        when(client.search(anyRequest(), eq(Doc.class))).thenReturn(response(false));

        repository.search(DocumentQuery.text("lamp", null, null));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Function<SearchRequest.Builder, ObjectBuilder<SearchRequest>>> request =
                ArgumentCaptor.forClass(Function.class);
        verify(client).search(request.capture(), eq(Doc.class));
        assertThat(request.getValue().apply(new SearchRequest.Builder()).build().timeout()).isEqualTo("5000ms");
    }

    @Test
    void timedOutSearchIsRefusedInsteadOfReturningAPartialPage() throws Exception {
        when(client.search(anyRequest(), eq(Doc.class))).thenReturn(response(true));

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

    private static Function<SearchRequest.Builder, ObjectBuilder<SearchRequest>> anyRequest() {
        return any();
    }

    private static SearchResponse<Doc> response(boolean timedOut) {
        return SearchResponse.of(r -> r.took(5).timedOut(timedOut)
                .shards(s -> s.total(1).successful(1).failed(0))
                .hits(h -> h.hits(List.of()).total(t -> t.value(0).relation(TotalHitsRelation.Eq))));
    }
}
