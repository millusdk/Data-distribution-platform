package com.example.dataplatform.service;

import java.util.List;

import com.example.dataplatform.service.query.Filter;
import com.example.dataplatform.service.query.SearchArgumentParser;
import com.example.dataplatform.service.query.Sort;

/**
 * A search against one index.
 * <p>
 * Results always have a stable order: the repository adds its tie-breaker field
 * ({@code dataplatform.service.tie-breaker-field}) as the last sort criterion, so documents
 * that compare equal can't swap places between pages.
 *
 * @param text     optional full-text search over the repository's search fields; results are
 *                 then ordered by relevance unless {@code sort} is given
 * @param filter   optional filter, usually built with {@link SearchArgumentParser}
 * @param sort     sort criteria, in order of priority
 * @param page     zero-based page number, {@code null} for the first page
 * @param size     page size, {@code null} for the configured default
 * @param snapshot optional snapshot to search on, so changes to the index don't shift results
 *                 between pages; {@code null} to search the current state
 */
public record DocumentQuery(
        String text,
        Filter filter,
        List<Sort> sort,
        Integer page,
        Integer size,
        Snapshot snapshot) {

    public DocumentQuery {
        sort = sort != null ? List.copyOf(sort) : List.of();
    }

    /** A search on the current state of the index, without a snapshot. */
    public DocumentQuery(String text, Filter filter, List<Sort> sort, Integer page, Integer size) {
        this(text, filter, sort, page, size, null);
    }

    public static DocumentQuery text(String text, Integer page, Integer size) {
        return new DocumentQuery(text, null, null, page, size);
    }
}
