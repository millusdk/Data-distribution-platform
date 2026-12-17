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
 * @param text       optional full-text search over the repository's search fields; results are
 *                   then ordered by relevance unless {@code sort} is given
 * @param filter     optional filter, usually built with {@link SearchArgumentParser}
 * @param sort       sort criteria, in order of priority
 * @param page       zero-based page number, {@code null} for the first page; reaches the
 *                   first 10,000 results. Not together with {@code after}.
 * @param size       page size, {@code null} for the configured default
 * @param snapshot   optional snapshot to search on, so changes to the index don't shift results
 *                   between pages; {@code null} to search the current state
 * @param after      cursor of the previous page ({@link PageInfo#cursor()}): the page starts
 *                   after it. Reaches every result, however many; use it with the same text,
 *                   filter and sort, and with a snapshot to read a stable set.
 * @param exactCount whether to count all matches exactly, also beyond
 *                   {@code dataplatform.service.count-limit}; {@code null} for no
 */
public record DocumentQuery(
        String text,
        Filter filter,
        List<Sort> sort,
        Integer page,
        Integer size,
        Snapshot snapshot,
        String after,
        Boolean exactCount) {

    public DocumentQuery {
        sort = sort != null ? List.copyOf(sort) : List.of();
    }

    /** A search by page number. */
    public DocumentQuery(String text, Filter filter, List<Sort> sort, Integer page, Integer size,
            Snapshot snapshot) {
        this(text, filter, sort, page, size, snapshot, null, null);
    }

    /** A search on the current state of the index, without a snapshot. */
    public DocumentQuery(String text, Filter filter, List<Sort> sort, Integer page, Integer size) {
        this(text, filter, sort, page, size, null);
    }

    public static DocumentQuery text(String text, Integer page, Integer size) {
        return new DocumentQuery(text, null, null, page, size);
    }
}
