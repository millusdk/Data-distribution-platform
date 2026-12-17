package com.example.dataplatform.service;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration shared by all data platform GraphQL services.
 *
 * <pre>
 * dataplatform:
 *   service:
 *     indexes:
 *       - dp-example-product
 * </pre>
 *
 * The limits protect the service and the cluster against expensive queries from (possibly
 * external) clients. The defaults leave room for normal use.
 *
 * @param defaultPageSize     page size when the client does not ask for one
 * @param maxPageSize         largest page size a client may request
 * @param maxQueryDepth       maximum nesting depth of GraphQL queries
 * @param maxQueryCost        maximum estimated cost of one GraphQL operation, see
 *                            {@link QueryCostInstrumentation}
 * @param maxRootFields       maximum number of top-level fields (aliases included) in one
 *                            GraphQL operation
 * @param maxFilterDepth      maximum nesting of {@code and}, {@code or} and {@code not} in a
 *                            search filter (the top level counts as 1)
 * @param maxFilterConditions maximum number of conditions in a search filter
 * @param maxInputLength      maximum length of a text a client searches or filters with
 *                            ({@code search}, {@code eq}, {@code in}, {@code prefix},
 *                            {@code match})
 * @param minPrefixLength     minimum length of a {@code prefix} filter value
 * @param searchTimeout       how long Elasticsearch may spend on one search before it is
 *                            stopped and reported to the client as too expensive
 * @param tieBreakerField     field added as the last sort criterion of every search, so
 *                            results have a stable order across pages. Must be a keyword
 *                            field with a unique value in every document.
 * @param snapshotKeepAlive   how long a search snapshot stays open after the last search
 *                            that used it, see {@link Snapshot}
 * @param countLimit          up to how many matches a search counts exactly. Above it,
 *                            {@code totalElements} is the limit and {@code totalElementsExact}
 *                            is false, unless the search asks for an exact count. Counting
 *                            every match of a broad search on a large index is expensive.
 * @param indexCheckTimeout   how long the startup check of the indexes waits for an unreachable
 *                            Elasticsearch before the startup fails, see {@link IndexVerifier}
 * @param indexes             aliases of the indexes this service owns and reads from. They are
 *                            created and changed outside the application (by the hosting
 *                            provider, locally by the Compose bootstrap); the service checks
 *                            them on startup, see {@link IndexVerifier}.
 */
@ConfigurationProperties("dataplatform.service")
public record ServiceProperties(
        @DefaultValue("20") int defaultPageSize,
        @DefaultValue("100") int maxPageSize,
        @DefaultValue("10") int maxQueryDepth,
        @DefaultValue("5000") int maxQueryCost,
        @DefaultValue("10") int maxRootFields,
        @DefaultValue("5") int maxFilterDepth,
        @DefaultValue("50") int maxFilterConditions,
        @DefaultValue("256") int maxInputLength,
        @DefaultValue("2") int minPrefixLength,
        @DefaultValue("5s") Duration searchTimeout,
        @DefaultValue("id") String tieBreakerField,
        @DefaultValue("1m") Duration snapshotKeepAlive,
        @DefaultValue("10000") int countLimit,
        @DefaultValue("2m") Duration indexCheckTimeout,
        List<String> indexes) {

    public ServiceProperties {
        requirePositive("default-page-size", defaultPageSize);
        requirePositive("max-page-size", maxPageSize);
        requirePositive("max-query-depth", maxQueryDepth);
        requirePositive("max-query-cost", maxQueryCost);
        requirePositive("max-root-fields", maxRootFields);
        requirePositive("max-filter-depth", maxFilterDepth);
        requirePositive("max-filter-conditions", maxFilterConditions);
        requirePositive("max-input-length", maxInputLength);
        requirePositive("count-limit", countLimit);
        if (defaultPageSize > maxPageSize) {
            throw new IllegalStateException("Property 'dataplatform.service.default-page-size' (" + defaultPageSize
                    + ") must not be larger than 'max-page-size' (" + maxPageSize + ")");
        }
        if (minPrefixLength < 0 || minPrefixLength > maxInputLength) {
            throw new IllegalStateException("Property 'dataplatform.service.min-prefix-length' must be between 0 and "
                    + "'max-input-length', but is " + minPrefixLength);
        }
        if (searchTimeout == null || searchTimeout.toMillis() < 1) {
            throw new IllegalStateException(
                    "Property 'dataplatform.service.search-timeout' must be positive, but is " + searchTimeout);
        }
        if (tieBreakerField == null || tieBreakerField.isBlank()) {
            throw new IllegalStateException("Property 'dataplatform.service.tie-breaker-field' must not be empty");
        }
        if (snapshotKeepAlive == null || snapshotKeepAlive.toSeconds() < 1) {
            throw new IllegalStateException("Property 'dataplatform.service.snapshot-keep-alive' must be at least "
                    + "1s, but is " + snapshotKeepAlive);
        }
        if (indexCheckTimeout == null || indexCheckTimeout.isNegative()) {
            throw new IllegalStateException("Property 'dataplatform.service.index-check-timeout' must not be "
                    + "negative, but is " + indexCheckTimeout);
        }
        indexes = indexes != null ? List.copyOf(indexes) : List.of();
    }

    /** The defaults, e.g. for tests. */
    public static ServiceProperties defaults() {
        return new ServiceProperties(20, 100, 10, 5000, 10, 5, 50, 256, 2, Duration.ofSeconds(5), "id", Duration.ofMinutes(1), 10_000, Duration.ofMinutes(2), null);
    }

    private static void requirePositive(String name, int value) {
        if (value < 1) {
            throw new IllegalStateException(
                    "Property 'dataplatform.service." + name + "' must be at least 1, but is " + value);
        }
    }
}
