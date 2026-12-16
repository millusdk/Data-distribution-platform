package com.example.dataplatform.service.query;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import org.junit.jupiter.api.Test;

class ElasticsearchFiltersTest {

    @Test
    void translatesCombinationsAndLeaves() {
        Filter filter = new Filter.And(List.of(
                new Filter.NumberRange("price", 15.0, null, null, null),
                new Filter.Or(List.of(
                        new Filter.Prefix("name.keyword", "Note"),
                        new Filter.Match("description", "lamp"))),
                new Filter.Not(new Filter.In("id", List.of("1", "2"))),
                new Filter.DateRange("updatedAt", null, "2026-01-01", null, null),
                new Filter.Equals("active", true),
                new Filter.Exists("description")));

        String json = json(ElasticsearchFilters.toQuery(filter));

        assertThat(json)
                .contains("\"range\":{\"price\":{\"gt\":15.0}}")
                .contains("\"should\":[")
                .contains("\"minimum_should_match\":\"1\"")
                .contains("\"prefix\":{\"name.keyword\":{\"value\":\"Note\"}}")
                .contains("\"match\":{\"description\":{\"query\":\"lamp\"}}")
                .contains("\"must_not\":[{\"terms\":{\"id\":[\"1\",\"2\"]}}]")
                .contains("\"range\":{\"updatedAt\":{\"gte\":\"2026-01-01\"}}")
                .contains("\"term\":{\"active\":{\"value\":true}}")
                .contains("\"exists\":{\"field\":\"description\"}");
    }

    private static String json(Query query) {
        // toString() renders the query as JSON, prefixed with the type name
        String text = query.toString();
        return text.substring(text.indexOf('{'));
    }
}
