package com.example.dataplatform.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.indices.ElasticsearchIndicesClient;
import com.example.dataplatform.service.query.QueryFields;
import com.example.dataplatform.service.query.SearchArgumentParser;
import org.junit.jupiter.api.Test;

import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class DocumentRepositoryFactoryTest {

    private final ElasticsearchClient client = mock(ElasticsearchClient.class);
    private final ServiceProperties properties = new Binder(new MapConfigurationPropertySource(Map.of(
            "dataplatform.service.indexes[0]", "dp-demo-product",
            "dataplatform.service.indexes[1]", "dp-demo-order")))
            .bind("dataplatform.service", ServiceProperties.class).get();
    private final DocumentRepositoryFactory factory;

    record Product(String id) {
    }

    DocumentRepositoryFactoryTest() throws Exception {
        ElasticsearchIndicesClient indices = mock(ElasticsearchIndicesClient.class);
        when(client.indices()).thenReturn(indices);
        when(indices.getMapping(IndexVerifierTest.anyRequest()))
                .thenReturn(IndexVerifierTest.mapping(IndexVerifierTest.PRODUCT_MAPPING));
        IndexVerifier verifier = new IndexVerifier(client, properties);
        verifier.afterPropertiesSet();
        factory = new DocumentRepositoryFactory(client, properties, verifier,
                new SearchArgumentParser(TestProperties.service()));
    }

    @Test
    void createsARepositoryForAnIndexTheServiceOwns() {
        assertThat(factory.create("dp-demo-product", Product.class, IndexVerifierTest.productFields(), "name^3")
                .index()).isEqualTo("dp-demo-product");
    }

    @Test
    void refusesAnIndexTheServiceDoesNotOwn() {
        assertThatIllegalStateException()
                .isThrownBy(() -> factory.create("dp-demo-prodcut", Product.class, "name"))
                .withMessageContaining("index 'dp-demo-prodcut'")
                .withMessageContaining("dataplatform.service.indexes")
                .withMessageContaining("[dp-demo-order, dp-demo-product]");
    }

    @Test
    void refusesFieldsTheIndexDoesntMap() {
        QueryFields fields = QueryFields.builder("Product").number("weight", "weight").build();

        assertThatIllegalStateException()
                .isThrownBy(() -> factory.create("dp-demo-product", Product.class, fields, "name"))
                .withMessageContaining("query field 'weight' (NUMBER): 'weight' is not mapped");
    }
}
