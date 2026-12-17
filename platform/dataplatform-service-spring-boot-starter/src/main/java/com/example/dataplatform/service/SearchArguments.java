package com.example.dataplatform.service;

import java.util.List;
import java.util.Map;

/**
 * The arguments of a search field in a service's schema, as the client sent them. Bind them
 * with {@code @Arguments} and hand them to the repository, which checks and applies them:
 *
 * <pre>{@code
 * @QueryMapping
 * DocumentPage<Product> products(@Arguments SearchArguments arguments) {
 *     return products.search(arguments);
 * }
 * }</pre>
 *
 * The search field declares the arguments it offers, with these names:
 * <pre>
 * products(search: String, filter: ProductFilter, sort: [ProductSort!], page: Int, size: Int,
 *          snapshot: SnapshotInput, after: String, exactCount: Boolean): ProductPage!
 * </pre>
 * Arguments a field doesn't declare are {@code null} here. What each one means is described in
 * {@link DocumentQuery}.
 *
 * @param search     full-text search
 * @param filter     the raw filter input object, e.g. a {@code ProductFilter}
 * @param sort       the raw sort input objects, e.g. {@code ProductSort}s
 * @param page       zero-based page number
 * @param size       page size
 * @param snapshot   snapshot to search on
 * @param after      cursor of the previous page
 * @param exactCount whether to count all matches exactly
 */
public record SearchArguments(
        String search,
        Map<String, Object> filter,
        List<Map<String, Object>> sort,
        Integer page,
        Integer size,
        Snapshot snapshot,
        String after,
        Boolean exactCount) {
}
