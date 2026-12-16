package com.example.dataplatform.service;

import java.util.List;

import com.example.dataplatform.service.query.Filter;
import com.example.dataplatform.service.query.SearchArgumentParser;
import com.example.dataplatform.service.query.Sort;

/**
 * A search against one index.
 *
 * @param text   optional full-text search over the repository's search fields; results are
 *               then ordered by relevance unless {@code sort} is given
 * @param filter optional filter, usually built with {@link SearchArgumentParser}
 * @param sort   sort criteria, in order of priority
 * @param page   zero-based page number, {@code null} for the first page
 * @param size   page size, {@code null} for the configured default
 */
public record DocumentQuery(
        String text,
        Filter filter,
        List<Sort> sort,
        Integer page,
        Integer size) {

    public DocumentQuery {
        sort = sort != null ? List.copyOf(sort) : List.of();
    }

    public static DocumentQuery text(String text, Integer page, Integer size) {
        return new DocumentQuery(text, null, null, page, size);
    }
}
