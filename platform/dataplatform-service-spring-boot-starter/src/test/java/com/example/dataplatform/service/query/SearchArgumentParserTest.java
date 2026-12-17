package com.example.dataplatform.service.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.dataplatform.service.TestProperties;
import com.example.dataplatform.service.query.Filter.And;
import com.example.dataplatform.service.query.Filter.DateRange;
import com.example.dataplatform.service.query.Filter.Equals;
import com.example.dataplatform.service.query.Filter.Exists;
import com.example.dataplatform.service.query.Filter.In;
import com.example.dataplatform.service.query.Filter.Match;
import com.example.dataplatform.service.query.Filter.Not;
import com.example.dataplatform.service.query.Filter.NumberRange;
import com.example.dataplatform.service.query.Filter.Or;
import com.example.dataplatform.service.query.Filter.Prefix;
import org.junit.jupiter.api.Test;

class SearchArgumentParserTest {

    private static final QueryFields FIELDS = QueryFields.builder("Product")
            .id("id", "id")
            .string("name", "name.keyword", "name")
            .text("description", "description")
            .number("price", "price")
            .dateTime("updatedAt", "updatedAt")
            .bool("active", "active")
            .integer("stock", "stock")
            .build();

    private final SearchArgumentParser parser = new SearchArgumentParser(TestProperties.service(
            "max-filter-depth", "3", "max-filter-conditions", "10", "max-input-length", "20"));

    @Test
    void noFilterMeansNoConditions() {
        assertThat(parser.filter(FIELDS, null)).isNull();
        assertThat(parser.filter(FIELDS, Map.of())).isNull();
    }

    @Test
    void rangeOperatorsOnOneFieldFormOneRange() {
        assertThat(parser.filter(FIELDS, Map.of("price", Map.of("gt", 15, "lte", 40.5))))
                .isEqualTo(new NumberRange("price", 15.0, null, null, 40.5));
    }

    @Test
    void wholeNumbersFilterLikeNumbers() {
        assertThat(parser.filter(FIELDS, Map.of("stock", Map.of("gte", 3))))
                .isEqualTo(new NumberRange("stock", null, 3.0, null, null));
    }

    @Test
    void conditionsInOneObjectAreCombinedWithAnd() {
        Filter filter = parser.filter(FIELDS, ordered(
                "price", Map.of("gt", 15),
                "name", Map.of("prefix", "Note")));

        assertThat(filter).isEqualTo(new And(List.of(
                new NumberRange("price", 15.0, null, null, null),
                new Prefix("name.keyword", "Note"))));
    }

    @Test
    void andOrNotNest() {
        Filter filter = parser.filter(FIELDS, ordered(
                "or", List.of(
                        Map.of("name", Map.of("eq", "Notebook")),
                        Map.of("description", Map.of("match", "lamp"))),
                "not", Map.of("updatedAt", Map.of("lt", "2026-01-01"))));

        assertThat(filter).isEqualTo(new And(List.of(
                new Or(List.of(new Equals("name.keyword", "Notebook"), new Match("description", "lamp"))),
                new Not(new DateRange("updatedAt", null, null, "2026-01-01", null)))));
    }

    @Test
    void otherOperators() {
        assertThat(parser.filter(FIELDS, Map.of("id", Map.of("in", List.of("1", "2")))))
                .isEqualTo(new In("id", List.of("1", "2")));
        assertThat(parser.filter(FIELDS, Map.of("name", Map.of("match", "mug"))))
                .isEqualTo(new Match("name", "mug"));
        assertThat(parser.filter(FIELDS, Map.of("description", Map.of("exists", false))))
                .isEqualTo(new Not(new Exists("description")));
        assertThat(parser.filter(FIELDS, Map.of("active", Map.of("eq", true))))
                .isEqualTo(new Equals("active", true));
    }

    @Test
    void nullValuesAreIgnored() {
        Map<String, Object> price = new HashMap<>();
        price.put("gt", 15);
        price.put("lt", null);
        Map<String, Object> filter = new HashMap<>();
        filter.put("price", price);
        filter.put("name", null);

        assertThat(parser.filter(FIELDS, filter)).isEqualTo(new NumberRange("price", 15.0, null, null, null));
    }

    @Test
    void operatorsMustFitTheFieldType() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> parser.filter(FIELDS, Map.of("name", Map.of("gt", "a"))))
                .withMessage("Operator 'gt' is not supported on 'name' (string)");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> parser.filter(FIELDS, Map.of("description", Map.of("eq", "x"))));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> parser.filter(FIELDS, Map.of("price", Map.of("match", "x"))));
        // Only what the type's filter input in the common schema offers
        assertThatIllegalArgumentException()
                .isThrownBy(() -> parser.filter(FIELDS, Map.of("updatedAt", Map.of("in", List.of("2026-01-01")))))
                .withMessage("Operator 'in' is not supported on 'updatedAt' (date_time)");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> parser.filter(FIELDS, Map.of("stock", Map.of("prefix", "12"))));
    }

    @Test
    void matchNeedsAFullTextPath() {
        QueryFields keywordOnly = QueryFields.builder("Product").string("sku", "sku").build();

        assertThatIllegalArgumentException()
                .isThrownBy(() -> parser.filter(keywordOnly, Map.of("sku", Map.of("match", "x"))))
                .withMessage("Operator 'match' is not supported on 'sku' (string)");
    }

    @Test
    void invalidValuesAreRejected() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> parser.filter(FIELDS, Map.of("updatedAt", Map.of("gt", "yesterday"))))
                .withMessageContaining("ISO-8601");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> parser.filter(FIELDS, Map.of("unknown", Map.of("eq", "x"))))
                .withMessage("Cannot filter on 'unknown'");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> parser.filter(FIELDS, Map.of("or", List.of())))
                .withMessageContaining("at least one condition");
    }

    @Test
    void depthIsLimited() {
        Map<String, Object> deep = Map.of("not", Map.of("not", Map.of("not", Map.of("price", Map.of("gt", 1)))));

        assertThatIllegalArgumentException().isThrownBy(() -> parser.filter(FIELDS, deep))
                .withMessage("filter is nested more than 3 levels deep");
    }

    @Test
    void numberOfConditionsIsLimited() {
        List<Map<String, Object>> many = new ArrayList<>();
        for (int i = 0; i < 11; i++) {
            many.add(Map.of("price", Map.of("eq", i)));
        }

        assertThatIllegalArgumentException().isThrownBy(() -> parser.filter(FIELDS, Map.of("or", many)))
                .withMessage("filter has more than 10 conditions");
    }

    @Test
    void sortUsesEnumNamesAndStoragePaths() {
        assertThat(parser.sort(FIELDS, List.of(
                Map.of("field", "PRICE", "direction", "DESC"),
                Map.of("field", "NAME"),
                Map.of("field", "UPDATED_AT", "direction", "ASC"))))
                .containsExactly(new Sort("price", false), new Sort("name.keyword", true), new Sort("updatedAt", true));
    }

    @Test
    void textFieldsAreNotSortable() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> parser.sort(FIELDS, List.of(Map.of("field", "DESCRIPTION"))))
                .withMessage("Cannot sort on DESCRIPTION");
    }

    @Test
    void textValuesHaveAMaximumLength() {
        String tooLong = "x".repeat(21);

        for (Map<String, Object> filter : List.<Map<String, Object>>of(
                Map.of("name", Map.of("eq", tooLong)),
                Map.of("id", Map.of("in", List.of("1", tooLong))),
                Map.of("name", Map.of("prefix", tooLong)),
                Map.of("description", Map.of("match", tooLong)))) {
            assertThatIllegalArgumentException().isThrownBy(() -> parser.filter(FIELDS, filter))
                    .withMessageContaining("at most 20 characters");
        }
        assertThat(parser.filter(FIELDS, Map.of("name", Map.of("eq", "x".repeat(20))))).isNotNull();
    }

    @Test
    void prefixHasAMinimumLength() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> parser.filter(FIELDS, Map.of("name", Map.of("prefix", "N"))))
                .withMessage("'prefix' on 'name' needs at least 2 characters");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> parser.filter(FIELDS, Map.of("id", Map.of("prefix", ""))));
        assertThat(parser.filter(FIELDS, Map.of("name", Map.of("prefix", "No"))))
                .isEqualTo(new Prefix("name.keyword", "No"));
    }

    /** A map that keeps insertion order, so the order of the combined filters is known. */
    private static Map<String, Object> ordered(String k1, Object v1, String k2, Object v2) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put(k1, v1);
        map.put(k2, v2);
        return map;
    }
}
