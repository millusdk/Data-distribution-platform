package com.example.dataplatform.service.query;

import java.util.List;
import java.util.Objects;

/**
 * A filter on documents, independent of GraphQL and of the storage layer. Services build it
 * from the client's arguments with {@link SearchArgumentParser}; the repository translates it
 * to the storage layer's query language ({@link ElasticsearchFilters}). Clients therefore
 * never depend on Elasticsearch or its version.
 * <p>
 * Field names in the leaf filters are storage paths (e.g. {@code name.keyword}), resolved
 * through {@link QueryFields}.
 */
public sealed interface Filter {

    /** All filters must match. */
    record And(List<Filter> filters) implements Filter {
        public And {
            filters = List.copyOf(filters);
        }
    }

    /** At least one filter must match. */
    record Or(List<Filter> filters) implements Filter {
        public Or {
            filters = List.copyOf(filters);
        }
    }

    /** The filter must not match. */
    record Not(Filter filter) implements Filter {
        public Not {
            Objects.requireNonNull(filter);
        }
    }

    /** Exact value (not analyzed). */
    record Equals(String field, Object value) implements Filter {
    }

    /** Any of the exact values. */
    record In(String field, List<Object> values) implements Filter {
        public In {
            values = List.copyOf(values);
        }
    }

    /** Numeric range; {@code null} bounds are open. */
    record NumberRange(String field, Double gt, Double gte, Double lt, Double lte) implements Filter {
    }

    /** Date range with ISO-8601 bounds; {@code null} bounds are open. */
    record DateRange(String field, String gt, String gte, String lt, String lte) implements Filter {
    }

    /** Exact value starts with the prefix. */
    record Prefix(String field, String value) implements Filter {
    }

    /** Full-text match on an analyzed field (any of the words). */
    record Match(String field, String text) implements Filter {
    }

    /** The field has a value. */
    record Exists(String field) implements Filter {
    }
}
