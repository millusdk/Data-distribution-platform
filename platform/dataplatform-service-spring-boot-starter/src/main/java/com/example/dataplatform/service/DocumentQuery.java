package com.example.dataplatform.service;

import java.util.Map;

/**
 * A search against one index.
 *
 * @param text      optional full-text search over the repository's search fields
 * @param filters   exact-match filters (field -&gt; value), typically on keyword fields
 * @param page      zero-based page number, {@code null} for the first page
 * @param size      page size, {@code null} for the configured default
 * @param sortField optional field to sort by (must be sortable, e.g. a keyword or number)
 * @param ascending sort direction
 */
public record DocumentQuery(
        String text,
        Map<String, String> filters,
        Integer page,
        Integer size,
        String sortField,
        boolean ascending) {

    public DocumentQuery {
        filters = filters != null ? Map.copyOf(filters) : Map.of();
    }

    public static DocumentQuery text(String text, Integer page, Integer size) {
        return new DocumentQuery(text, null, page, size, null, true);
    }
}
