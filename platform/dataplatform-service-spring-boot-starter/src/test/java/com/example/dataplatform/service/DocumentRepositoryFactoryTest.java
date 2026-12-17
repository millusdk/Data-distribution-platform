package com.example.dataplatform.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;

import java.util.Map;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import org.junit.jupiter.api.Test;

import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class DocumentRepositoryFactoryTest {

    private final DocumentRepositoryFactory factory = new DocumentRepositoryFactory(mock(ElasticsearchClient.class),
            new Binder(new MapConfigurationPropertySource(Map.of(
                    "dataplatform.service.indexes.dp-example-product", "classpath:elasticsearch/product.json",
                    "dataplatform.service.indexes.dp-example-order", "classpath:elasticsearch/order.json")))
                    .bind("dataplatform.service", ServiceProperties.class).get());

    record Product(String id) {
    }

    @Test
    void createsARepositoryForAnIndexTheServiceOwns() {
        assertThat(factory.create("dp-example-product", Product.class, "name").index())
                .isEqualTo("dp-example-product");
    }

    @Test
    void refusesAnIndexTheServiceDoesNotOwn() {
        assertThatIllegalStateException()
                .isThrownBy(() -> factory.create("dp-example-prodcut", Product.class, "name"))
                .withMessageContaining("index 'dp-example-prodcut'")
                .withMessageContaining("dataplatform.service.indexes")
                .withMessageContaining("[dp-example-order, dp-example-product]");
    }
}
