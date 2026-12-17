package com.example.dataplatform.service;

import java.util.List;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.example.dataplatform.service.query.QueryFields;
import com.example.dataplatform.service.query.SearchArgumentParser;

/**
 * Creates {@link DocumentRepository} instances. Typical use in a service:
 *
 * <pre>{@code
 * @Bean
 * DocumentRepository<Product> products(DocumentRepositoryFactory factory, QueryFields productFields) {
 *     return factory.create("dp-example-product", Product.class, productFields, "name", "description");
 * }
 * }</pre>
 * The repository keeps the {@link QueryFields}, so a controller hands it the client's arguments
 * as they are ({@link DocumentRepository#search(SearchArguments)}).
 * <p>
 * The index is checked when the repository is created ({@link IndexVerifier}): it must exist,
 * so a misspelt index name stops the startup instead of quietly returning empty results, and
 * the fields the repository filters, sorts and searches on must be mapped with the right type,
 * so a field the index lacks stops the startup instead of failing the first query that uses it.
 */
public class DocumentRepositoryFactory {

    private final ElasticsearchClient client;
    private final ServiceProperties properties;
    private final IndexVerifier verifier;
    private final SearchArgumentParser arguments;

    public DocumentRepositoryFactory(ElasticsearchClient client, ServiceProperties properties,
            SearchArgumentParser arguments) {
        this(client, properties, new IndexVerifier(client, properties), arguments);
    }

    DocumentRepositoryFactory(ElasticsearchClient client, ServiceProperties properties, IndexVerifier verifier,
            SearchArgumentParser arguments) {
        this.client = client;
        this.properties = properties;
        this.verifier = verifier;
        this.arguments = arguments;
    }

    /**
     * A repository that clients can search by text but not filter or sort; its search fields are
     * checked against the index. For filtering and sorting, use
     * {@link #create(String, Class, QueryFields, String...)}.
     */
    public <T> DocumentRepository<T> create(String index, Class<T> documentType, String... searchFields) {
        return create(index, documentType, null, searchFields);
    }

    /**
     * @param index        alias to read from, e.g. {@code dp-example-product}
     * @param documentType class the stored JSON is mapped to
     * @param fields       what clients filter and sort on in this index, checked against its
     *                     mapping; {@code null} for neither
     * @param searchFields fields used for full-text search (supports boosts, e.g. {@code name^3})
     */
    public <T> DocumentRepository<T> create(String index, Class<T> documentType, QueryFields fields,
            String... searchFields) {
        verifier.verify(index, fields, List.of(searchFields));
        return new DocumentRepository<>(client, properties, index, documentType, fields, List.of(searchFields),
                arguments);
    }
}
