package com.example.dataplatform.service;

import java.util.List;
import java.util.TreeSet;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.example.dataplatform.service.query.QueryFields;

/**
 * Creates {@link DocumentRepository} instances. Typical use in a service:
 *
 * <pre>{@code
 * @Bean
 * DocumentRepository<Product> products(DocumentRepositoryFactory factory, QueryFields productFields) {
 *     return factory.create("dp-example-product", Product.class, productFields, "name", "description");
 * }
 * }</pre>
 * The index must be one this service owns ({@code dataplatform.service.indexes}), which
 * {@link IndexVerifier} checked on startup; anything else fails the startup, so a misspelt index
 * name can't quietly return empty results. The fields the repository filters, sorts and searches
 * on are checked against the index's mapping, so a field the index lacks or maps with the wrong
 * type stops the startup instead of failing the first query that uses it.
 */
public class DocumentRepositoryFactory {

    private final ElasticsearchClient client;
    private final ServiceProperties properties;
    private final IndexVerifier verifier;

    public DocumentRepositoryFactory(ElasticsearchClient client, ServiceProperties properties,
            IndexVerifier verifier) {
        this.client = client;
        this.properties = properties;
        this.verifier = verifier;
    }

    /**
     * A repository whose search fields are checked against the index; for filtering and sorting,
     * prefer {@link #create(String, Class, QueryFields, String...)}, which checks those fields
     * too.
     */
    public <T> DocumentRepository<T> create(String index, Class<T> documentType, String... searchFields) {
        return create(index, documentType, null, searchFields);
    }

    /**
     * @param index        alias to read from, one of {@code dataplatform.service.indexes}, e.g.
     *                     {@code dp-example-product}
     * @param documentType class the stored JSON is mapped to
     * @param fields       what clients filter and sort on in this index, checked against its
     *                     mapping; {@code null} for none
     * @param searchFields fields used for full-text search (supports boosts, e.g. {@code name^3})
     */
    public <T> DocumentRepository<T> create(String index, Class<T> documentType, QueryFields fields,
            String... searchFields) {
        if (!properties.indexes().contains(index)) {
            throw new IllegalStateException("Repository for index '" + index + "': the service doesn't own that "
                    + "index. Add it to dataplatform.service.indexes, or correct the name; the service's indexes "
                    + "are " + new TreeSet<>(properties.indexes()));
        }
        verifier.verifyFields(index, fields, List.of(searchFields));
        return new DocumentRepository<>(client, properties, index, documentType, List.of(searchFields));
    }
}
