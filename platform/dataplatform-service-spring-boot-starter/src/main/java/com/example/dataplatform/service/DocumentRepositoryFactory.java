package com.example.dataplatform.service;

import java.util.List;

import co.elastic.clients.elasticsearch.ElasticsearchClient;

/**
 * Creates {@link DocumentRepository} instances. Typical use in a service:
 *
 * <pre>{@code
 * @Bean
 * DocumentRepository<Product> products(DocumentRepositoryFactory factory) {
 *     return factory.create("dp-example-product", Product.class, "name", "description");
 * }
 * }</pre>
 */
public class DocumentRepositoryFactory {

    private final ElasticsearchClient client;
    private final ServiceProperties properties;

    public DocumentRepositoryFactory(ElasticsearchClient client, ServiceProperties properties) {
        this.client = client;
        this.properties = properties;
    }

    /**
     * @param index        index or alias to read from, e.g. {@code dp-example-product}
     * @param documentType class the stored JSON is mapped to
     * @param searchFields fields used for full-text search (supports boosts, e.g. {@code name^3})
     */
    public <T> DocumentRepository<T> create(String index, Class<T> documentType, String... searchFields) {
        return new DocumentRepository<>(client, properties, index, documentType, List.of(searchFields));
    }
}
