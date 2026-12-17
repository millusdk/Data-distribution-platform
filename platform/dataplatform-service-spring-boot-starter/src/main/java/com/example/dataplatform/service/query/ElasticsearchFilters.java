package com.example.dataplatform.service.query;

import java.util.List;

import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch._types.query_dsl.RangeQueryBase;

/**
 * Translates a {@link Filter} into an Elasticsearch query. This is the only place that knows
 * the Elasticsearch query language: upgrading Elasticsearch, or replacing it, does not change
 * the API clients use.
 */
public final class ElasticsearchFilters {

    private ElasticsearchFilters() {
    }

    public static Query toQuery(Filter filter) {
        return switch (filter) {
            case Filter.And and -> Query.of(q -> q.bool(b -> b.filter(toQueries(and.filters()))));
            case Filter.Or or -> Query.of(q -> q.bool(b -> b.should(toQueries(or.filters())).minimumShouldMatch("1")));
            case Filter.Not not -> Query.of(q -> q.bool(b -> b.mustNot(toQuery(not.filter()))));
            case Filter.Equals eq -> Query.of(q -> q.term(t -> t.field(eq.field()).value(fieldValue(eq.value()))));
            case Filter.In in -> Query.of(q -> q.terms(t -> t.field(in.field())
                    .terms(v -> v.value(in.values().stream().map(ElasticsearchFilters::fieldValue).toList()))));
            case Filter.NumberRange r -> Query.of(q -> q.range(range -> range.number(n ->
                    bounds(n.field(r.field()), r.gt(), r.gte(), r.lt(), r.lte()))));
            case Filter.DateRange r -> Query.of(q -> q.range(range -> range.date(d ->
                    bounds(d.field(r.field()), r.gt(), r.gte(), r.lt(), r.lte()))));
            case Filter.Prefix p -> Query.of(q -> q.prefix(x -> x.field(p.field()).value(p.value())));
            case Filter.Match m -> Query.of(q -> q.match(x -> x.field(m.field()).query(m.text())));
            case Filter.Exists e -> Query.of(q -> q.exists(x -> x.field(e.field())));
        };
    }

    /** Sets the bounds that are given; a {@code null} bound leaves that side open. */
    private static <T, B extends RangeQueryBase.AbstractBuilder<T, B>> B bounds(B range, T gt, T gte, T lt, T lte) {
        if (gt != null) {
            range.gt(gt);
        }
        if (gte != null) {
            range.gte(gte);
        }
        if (lt != null) {
            range.lt(lt);
        }
        if (lte != null) {
            range.lte(lte);
        }
        return range;
    }

    private static List<Query> toQueries(List<Filter> filters) {
        return filters.stream().map(ElasticsearchFilters::toQuery).toList();
    }

    private static FieldValue fieldValue(Object value) {
        return switch (value) {
            case String s -> FieldValue.of(s);
            case Boolean b -> FieldValue.of(b);
            case Double d -> FieldValue.of(d);
            case Float f -> FieldValue.of(f.doubleValue());
            case Number n -> FieldValue.of(n.longValue());
            default -> FieldValue.of(String.valueOf(value));
        };
    }
}
