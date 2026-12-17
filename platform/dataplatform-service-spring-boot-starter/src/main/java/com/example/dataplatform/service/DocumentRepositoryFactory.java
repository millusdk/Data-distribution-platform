package com.example.dataplatform.service;

import java.util.List;
import java.util.TreeSet;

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
 * The index must be one this service owns ({@code dataplatform.service.indexes}), which it
 * creates at startup; anything else fails the startup, so a misspelt index name can't
 * quietly return empty results.
 */
public class DocumentRepositoryFactory {

    private final ElasticsearchClient client;
    private final ServiceProperties properties;

    public DocumentRepositoryFactory(ElasticsearchClient client, ServiceProperties properties) {
        this.client = client;
        this.properties = properties;
    }

    /**
     * @param index        alias to read from, one of {@code dataplatform.service.indexes}, e.g.
     *                     {@code dp-example-product}
     * @param documentType class the stored JSON is mapped to
     * @param searchFields fields used for full-text search (supports boosts, e.g. {@code name^3})
     */
    public <T> DocumentRepository<T> create(String index, Class<T> documentType, String... searchFields) {
        if (!properties.indexes().containsKey(index)) {
            throw new IllegalStateException("Repository for index '" + index + "': the service doesn't own that "
                    + "index. Add it to dataplatform.service.indexes with its definition, or correct the name; "
                    + "the service's indexes are " + new TreeSet<>(properties.indexes().keySet()));
        }
        return new DocumentRepository<>(client, properties, index, documentType, List.of(searchFields));
    }
}
