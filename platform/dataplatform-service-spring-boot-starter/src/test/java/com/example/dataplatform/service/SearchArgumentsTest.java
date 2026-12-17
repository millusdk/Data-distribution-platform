package com.example.dataplatform.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import org.springframework.core.ResolvableType;
import org.springframework.graphql.data.GraphQlArgumentBinder;

/** {@link SearchArguments} binds with {@code @Arguments}, as Spring for GraphQL does it. */
class SearchArgumentsTest {

    private final GraphQlArgumentBinder binder = new GraphQlArgumentBinder();

    @Test
    void bindsEveryArgumentWithFilterAndSortLeftRaw() throws Exception {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("search", "lamp");
        arguments.put("filter", Map.of("price", Map.of("gt", 15.0), "or", List.of(Map.of("name", Map.of("eq", "x")))));
        arguments.put("sort", List.of(Map.of("field", "PRICE", "direction", "DESC")));
        arguments.put("page", 2);
        arguments.put("size", 10);
        arguments.put("snapshot", Map.of("id", "pit-1"));
        arguments.put("after", "cursor");
        arguments.put("exactCount", true);

        assertThat(bind(arguments)).isEqualTo(new SearchArguments("lamp",
                Map.of("price", Map.of("gt", 15.0), "or", List.of(Map.of("name", Map.of("eq", "x")))),
                List.of(Map.of("field", "PRICE", "direction", "DESC")), 2, 10, Snapshot.of("pit-1"), "cursor", true));
    }

    @Test
    void argumentsTheFieldDoesntDeclareAreNull() throws Exception {
        assertThat(bind(Map.of("search", "lamp")))
                .isEqualTo(new SearchArguments("lamp", null, null, null, null, null, null, null));
    }

    @Test
    void anEmptySnapshotOpensANewOne() throws Exception {
        assertThat(bind(Map.of("snapshot", Map.of())).snapshot()).isEqualTo(Snapshot.open());
    }

    private SearchArguments bind(Map<String, Object> arguments) throws Exception {
        return (SearchArguments) binder.bind(arguments, false, ResolvableType.forClass(SearchArguments.class));
    }
}
