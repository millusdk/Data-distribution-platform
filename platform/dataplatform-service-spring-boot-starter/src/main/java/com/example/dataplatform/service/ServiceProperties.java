package com.example.dataplatform.service;

import java.time.Duration;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import org.hibernate.validator.constraints.time.DurationMin;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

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
 * external) clients. The defaults leave room for normal use. Default values are only those of
 * {@code @DefaultValue}, and the constraints are checked when the properties are bound: an
 * invalid value stops the startup, naming the property.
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
@Validated
public record ServiceProperties(
        @DefaultValue("20") @Positive int defaultPageSize,
        @DefaultValue("100") @Positive int maxPageSize,
        @DefaultValue("10") @Positive int maxQueryDepth,
        @DefaultValue("5000") @Positive int maxQueryCost,
        @DefaultValue("10") @Positive int maxRootFields,
        @DefaultValue("5") @Positive int maxFilterDepth,
        @DefaultValue("50") @Positive int maxFilterConditions,
        @DefaultValue("256") @Positive int maxInputLength,
        @DefaultValue("2") @PositiveOrZero int minPrefixLength,
        @DefaultValue("5s") @NotNull @DurationMin(millis = 1) Duration searchTimeout,
        @DefaultValue("id") @NotBlank String tieBreakerField,
        @DefaultValue("1m") @NotNull @DurationMin(seconds = 1) Duration snapshotKeepAlive,
        @DefaultValue("10000") @Positive int countLimit,
        @DefaultValue("2m") @NotNull @DurationMin(seconds = 0) Duration indexCheckTimeout,
        List<String> indexes) {

    public ServiceProperties {
        if (defaultPageSize > maxPageSize) {
            throw new IllegalStateException("Property 'dataplatform.service.default-page-size' (" + defaultPageSize
                    + ") must not be larger than 'max-page-size' (" + maxPageSize + ")");
        }
        if (minPrefixLength > maxInputLength) {
            throw new IllegalStateException("Property 'dataplatform.service.min-prefix-length' (" + minPrefixLength
                    + ") must not be larger than 'max-input-length' (" + maxInputLength + ")");
        }
        indexes = indexes != null ? List.copyOf(indexes) : List.of();
    }
}
