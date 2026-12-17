package com.example.dataplatform.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.function.Function;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.indices.ElasticsearchIndicesClient;
import co.elastic.clients.elasticsearch.indices.GetMappingRequest;
import co.elastic.clients.util.ObjectBuilder;
import com.example.dataplatform.service.query.QueryFields;
import com.example.dataplatform.service.query.SearchArgumentParser;
import org.junit.jupiter.api.Test;

class DocumentRepositoryFactoryTest {

    private final ElasticsearchClient client = mock(ElasticsearchClient.class);
    private final ServiceProperties properties = TestProperties.service();
    private final DocumentRepositoryFactory factory;

    record Product(String id) {
    }

    DocumentRepositoryFactoryTest() throws Exception {
        ElasticsearchIndicesClient indices = mock(ElasticsearchIndicesClient.class);
        when(client.indices()).thenReturn(indices);
        // dp-demo-product exists, any other index doesn't
        when(indices.getMapping(IndexVerifierTest.anyRequest())).thenAnswer(invocation -> {
            GetMappingRequest request = invocation.<Function<GetMappingRequest.Builder, ObjectBuilder<GetMappingRequest>>>getArgument(0)
                    .apply(new GetMappingRequest.Builder()).build();
            if (!request.index().equals(List.of("dp-demo-product"))) {
                throw IndexVerifierTest.error(404, "index_not_found_exception");
            }
            return IndexVerifierTest.mapping(IndexVerifierTest.PRODUCT_MAPPING);
        });
        factory = new DocumentRepositoryFactory(client, properties, new IndexVerifier(client, properties),
                new SearchArgumentParser(properties));
    }

    @Test
    void createsARepositoryForAnIndexThatExists() {
        assertThat(factory.create("dp-demo-product", Product.class, IndexVerifierTest.productFields(), "name^3")
                .index()).isEqualTo("dp-demo-product");
    }

    @Test
    void refusesAMisspeltIndex() {
        assertThatIllegalStateException()
                .isThrownBy(() -> factory.create("dp-demo-prodcut", Product.class, "name"))
                .withMessageContaining("Index 'dp-demo-prodcut'")
                .withMessageContaining("it doesn't exist");
    }

    @Test
    void refusesFieldsTheIndexDoesntMap() {
        QueryFields fields = QueryFields.builder("Product").number("weight", "weight").build();

        assertThatIllegalStateException()
                .isThrownBy(() -> factory.create("dp-demo-product", Product.class, fields, "name"))
                .withMessageContaining("query field 'weight' (NUMBER): 'weight' is not mapped");
    }
}
