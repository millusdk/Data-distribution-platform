package com.example.dataplatform.service;

import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration shared by all data platform GraphQL services.
 *
 * <pre>
 * dataplatform:
 *   service:
 *     indexes:
 *       dp-example-product: classpath:elasticsearch/product.json
 * </pre>
 *
 * @param defaultPageSize     page size when the client does not ask for one
 * @param maxPageSize         largest page size a client may request
 * @param maxQueryDepth       maximum nesting depth of GraphQL queries (protects the service
 *                            against expensive queries from external clients)
 * @param maxFilterDepth      maximum nesting of {@code and}, {@code or} and {@code not} in a
 *                            search filter (the top level counts as 1)
 * @param maxFilterConditions maximum number of conditions in a search filter
 * @param indexes             indexes this service owns: alias to the location of the index
 *                            definition (settings and mappings JSON). They are created or
 *                            updated on startup, see {@link IndexInitializer}.
 */
@ConfigurationProperties("dataplatform.service")
public record ServiceProperties(
        @DefaultValue("20") int defaultPageSize,
        @DefaultValue("100") int maxPageSize,
        @DefaultValue("10") int maxQueryDepth,
        @DefaultValue("5") int maxFilterDepth,
        @DefaultValue("50") int maxFilterConditions,
        Map<String, String> indexes) {

    public ServiceProperties {
        indexes = indexes != null ? Map.copyOf(indexes) : Map.of();
    }
}
