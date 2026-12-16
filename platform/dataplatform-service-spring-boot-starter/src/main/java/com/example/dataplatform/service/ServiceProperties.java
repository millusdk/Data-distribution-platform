package com.example.dataplatform.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration shared by all data platform GraphQL services.
 *
 * @param defaultPageSize page size when the client does not ask for one
 * @param maxPageSize     largest page size a client may request
 * @param maxQueryDepth   maximum nesting depth of GraphQL queries (protects the service
 *                        against expensive queries from external clients)
 */
@ConfigurationProperties("dataplatform.service")
public record ServiceProperties(
        @DefaultValue("20") int defaultPageSize,
        @DefaultValue("100") int maxPageSize,
        @DefaultValue("10") int maxQueryDepth) {
}
