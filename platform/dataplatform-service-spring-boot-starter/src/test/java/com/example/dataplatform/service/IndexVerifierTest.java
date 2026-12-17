package com.example.dataplatform.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.StringReader;
import java.net.ConnectException;
import java.time.Duration;
import java.util.List;
import java.util.function.Function;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.ErrorResponse;
import co.elastic.clients.elasticsearch._types.mapping.TypeMapping;
import co.elastic.clients.elasticsearch.indices.ElasticsearchIndicesClient;
import co.elastic.clients.elasticsearch.indices.GetMappingRequest;
import co.elastic.clients.elasticsearch.indices.GetMappingResponse;
import co.elastic.clients.util.ObjectBuilder;
import com.example.dataplatform.service.query.QueryFields;
import org.junit.jupiter.api.Test;

class IndexVerifierTest {

    static final String PRODUCT_MAPPING = """
            {
              "dynamic": "strict",
              "properties": {
                "id": { "type": "keyword" },
                "name": { "type": "text", "fields": { "keyword": { "type": "keyword" } } },
                "description": { "type": "text" },
                "price": { "type": "scaled_float", "scaling_factor": 100 },
                "stock": { "type": "integer" },
                "updatedAt": { "type": "date" },
                "_dp": { "properties": { "refreshedAt": { "type": "date" } } }
              }
            }
            """;

    private final ElasticsearchClient client = mock(ElasticsearchClient.class);
    private final ElasticsearchIndicesClient indices = mock(ElasticsearchIndicesClient.class);

    IndexVerifierTest() {
        when(client.indices()).thenReturn(indices);
    }

    @Test
    void acceptsAnIndexMappedAsTheServiceNeeds() throws Exception {
        when(indices.getMapping(anyRequest())).thenReturn(mapping(PRODUCT_MAPPING));
        IndexVerifier verifier = verifier(Duration.ZERO);

        assertThatNoException().isThrownBy(() -> verifier.verify("dp-demo-product", productFields(),
                List.of("name^3", "description")));
    }

    @Test
    void aMissingIndexFailsAtOnce() throws Exception {
        when(indices.getMapping(anyRequest())).thenThrow(error(404, "index_not_found_exception"));

        assertThatIllegalStateException().isThrownBy(() -> verifyProduct(verifier(Duration.ofMinutes(1))))
                .withMessageContaining("Index 'dp-demo-product'")
                .withMessageContaining("it doesn't exist")
                .withMessageContaining("infra/elasticsearch/indexes");
        verify(indices, times(1)).getMapping(anyRequest());
    }

    @Test
    void theTieBreakerAndThePlatformFieldMustBeMapped() throws Exception {
        when(indices.getMapping(anyRequest())).thenReturn(mapping("""
                { "properties": { "id": { "type": "text" } } }
                """));

        assertThatIllegalStateException().isThrownBy(() -> verifyProduct(verifier(Duration.ZERO)))
                .withMessageContaining("tie-breaker field (dataplatform.service.tie-breaker-field): 'id' is mapped "
                        + "as text in index dp-demo-product-000001 (dp-demo-product), but needs one of "
                        + "[constant_keyword, keyword, wildcard]")
                .withMessageContaining("'_dp.refreshedAt' is not mapped");
    }

    @Test
    void namesEveryQueryFieldTheIndexDoesntMapAsNeeded() throws Exception {
        when(indices.getMapping(anyRequest())).thenReturn(mapping(PRODUCT_MAPPING));
        IndexVerifier verifier = verifier(Duration.ZERO);
        QueryFields fields = QueryFields.builder("Product")
                .number("price", "price")
                .integer("stock", "price")
                .string("name", "name", "name.keyword")
                .bool("active", "active")
                .build();

        assertThatIllegalStateException()
                .isThrownBy(() -> verifier.verify("dp-demo-product", fields, List.of("nmae")))
                .withMessageContaining("query field 'stock' (INTEGER): 'price' is mapped as scaled_float")
                .withMessageContaining("query field 'name' (STRING): 'name' is mapped as text")
                .withMessageContaining("query field 'name' (STRING), full-text: 'name.keyword' is mapped as keyword")
                .withMessageContaining("query field 'active' (BOOLEAN): 'active' is not mapped")
                .withMessageContaining("search field 'nmae': 'nmae' is not mapped")
                .withMessageNotContaining("query field 'price'");
    }

    @Test
    void eachIndexIsFetchedOnce() throws Exception {
        when(indices.getMapping(anyRequest())).thenReturn(mapping(PRODUCT_MAPPING));
        IndexVerifier verifier = verifier(Duration.ZERO);

        verifyProduct(verifier);
        verifier.verify("dp-demo-product", productFields(), List.of("description"));

        verify(indices, times(1)).getMapping(anyRequest());
    }

    @Test
    void retriesWhileElasticsearchIsUnreachable() throws Exception {
        when(indices.getMapping(anyRequest()))
                .thenThrow(new ConnectException("Connection refused"))
                .thenThrow(error(503, "cluster_block_exception"))
                .thenReturn(mapping(PRODUCT_MAPPING));

        verifyProduct(verifier(Duration.ofSeconds(5)));

        verify(indices, times(3)).getMapping(anyRequest());
    }

    @Test
    void givesUpAfterTheTimeout() throws Exception {
        when(indices.getMapping(anyRequest())).thenThrow(new ConnectException("Connection refused"));

        assertThatIllegalStateException().isThrownBy(() -> verifyProduct(verifier(Duration.ofMillis(50))))
                .withMessageContaining("Elasticsearch is unreachable")
                .withMessageContaining("index-check-timeout")
                .withCauseInstanceOf(ConnectException.class);
    }

    @Test
    void resolvesObjectsAndMultiFields() {
        TypeMapping mapping = TypeMapping.of(t -> t.withJson(new StringReader(PRODUCT_MAPPING)));

        assertThat(IndexVerifier.resolve(mapping, "name.keyword")._kind().jsonValue()).isEqualTo("keyword");
        assertThat(IndexVerifier.resolve(mapping, "_dp.refreshedAt")._kind().jsonValue()).isEqualTo("date");
        assertThat(IndexVerifier.resolve(mapping, "name.other")).isNull();
        assertThat(IndexVerifier.resolve(mapping, "price.cents")).isNull();
    }

    static QueryFields productFields() {
        return QueryFields.builder("Product")
                .id("id", "id")
                .string("name", "name.keyword", "name")
                .text("description", "description")
                .number("price", "price")
                .integer("stock", "stock")
                .dateTime("updatedAt", "updatedAt")
                .build();
    }

    static GetMappingResponse mapping(String json) {
        return GetMappingResponse.of(r -> r.mappings("dp-demo-product-000001",
                m -> m.mappings(TypeMapping.of(t -> t.withJson(new StringReader(json))))));
    }

    private IndexVerifier verifier(Duration timeout) {
        ServiceProperties properties = TestProperties.service("index-check-timeout", timeout.toMillis() + "ms");
        return new IndexVerifier(client, properties, Duration.ofMillis(1));
    }

    private static void verifyProduct(IndexVerifier verifier) {
        verifier.verify("dp-demo-product", null, List.of());
    }

    @SuppressWarnings("unchecked")
    static Function<GetMappingRequest.Builder, ObjectBuilder<GetMappingRequest>> anyRequest() {
        return any(Function.class);
    }

    static ElasticsearchException error(int status, String type) {
        return new ElasticsearchException("indices.get_mapping", ErrorResponse.of(e -> e.status(status)
                .error(c -> c.type(type).reason(type))));
    }
}
