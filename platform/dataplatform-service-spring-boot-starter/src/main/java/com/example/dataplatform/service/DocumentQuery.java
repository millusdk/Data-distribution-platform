package com.example.dataplatform.service;

import java.util.List;

import com.example.dataplatform.service.query.Filter;
import com.example.dataplatform.service.query.Sort;

/**
 * A search against one index. A client's search is built from its {@link SearchArguments} by
 * the repository; build one yourself only for searches of your own, with {@link #builder()}:
 *
 * <pre>{@code
 * DocumentQuery.builder().text("lamp").filter(filter).size(10).build()
 * }</pre>
 *
 * Results always have a stable order: the repository adds its tie-breaker field
 * ({@code dataplatform.service.tie-breaker-field}) as the last sort criterion, so documents
 * that compare equal can't swap places between pages.
 *
 * @param text       optional full-text search over the repository's search fields; results are
 *                   then ordered by relevance unless {@code sort} is given
 * @param filter     optional filter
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

    /** An empty query: the first page of all documents, by the tie-breaker. */
    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {

        private String text;
        private Filter filter;
        private List<Sort> sort;
        private Integer page;
        private Integer size;
        private Snapshot snapshot;
        private String after;
        private Boolean exactCount;

        private Builder() {
        }

        public Builder text(String text) {
            this.text = text;
            return this;
        }

        public Builder filter(Filter filter) {
            this.filter = filter;
            return this;
        }

        public Builder sort(Sort... sort) {
            this.sort = List.of(sort);
            return this;
        }

        public Builder page(Integer page) {
            this.page = page;
            return this;
        }

        public Builder size(Integer size) {
            this.size = size;
            return this;
        }

        public Builder snapshot(Snapshot snapshot) {
            this.snapshot = snapshot;
            return this;
        }

        public Builder after(String cursor) {
            this.after = cursor;
            return this;
        }

        public Builder exactCount(Boolean exactCount) {
            this.exactCount = exactCount;
            return this;
        }

        public DocumentQuery build() {
            return new DocumentQuery(text, filter, sort, page, size, snapshot, after, exactCount);
        }
    }
}
