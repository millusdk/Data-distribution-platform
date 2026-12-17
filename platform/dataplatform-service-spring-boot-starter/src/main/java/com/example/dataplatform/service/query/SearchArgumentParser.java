package com.example.dataplatform.service.query;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.example.dataplatform.service.InvalidQueryException;
import com.example.dataplatform.service.ServiceProperties;
import com.example.dataplatform.service.query.QueryFields.Field;
import com.example.dataplatform.service.query.QueryFields.Type;

/**
 * Turns the {@code filter} and {@code sort} arguments of a GraphQL search into a
 * {@link Filter} and {@link Sort}s, using the shared input types of the data platform schema.
 * <p>
 * A filter object combines all its entries with AND. {@code and}, {@code or} and {@code not}
 * nest further filter objects:
 *
 * <pre>{@code
 * filter: {
 *   price: { gt: 15 }
 *   or: [ { name: { prefix: "Note" } }, { description: { match: "lamp" } } ]
 *   not: { updatedAt: { lt: "2026-01-01" } }
 * }
 * }</pre>
 *
 * Invalid input (unknown field, operator not supported by the field's type, too deep or too
 * many conditions) is rejected with an {@link InvalidQueryException}, which the starter
 * reports to the client as a bad request.
 */
public class SearchArgumentParser {

    /** Most values accepted in one {@code in} list. */
    static final int MAX_IN_VALUES = 1000;

    /** Most sort criteria in one search. */
    static final int MAX_SORT_CRITERIA = 5;

    private final int maxDepth;
    private final int maxConditions;
    private final int maxInputLength;
    private final int minPrefixLength;

    /**
     * Takes its limits from {@code properties}: {@code max-filter-depth} (the top-level filter
     * is level 1), {@code max-filter-conditions}, {@code max-input-length} for text values, and
     * {@code min-prefix-length} (short prefixes match many terms, which is expensive).
     */
    public SearchArgumentParser(ServiceProperties properties) {
        this.maxDepth = properties.maxFilterDepth();
        this.maxConditions = properties.maxFilterConditions();
        this.maxInputLength = properties.maxInputLength();
        this.minPrefixLength = properties.minPrefixLength();
    }

    /**
     * @param input the raw {@code filter} argument (a GraphQL input object as a map)
     * @return the filter, or {@code null} if there is nothing to filter on
     */
    public Filter filter(QueryFields fields, Map<String, ?> input) {
        if (input == null || input.isEmpty()) {
            return null;
        }
        return new FilterParser(fields).parseObject(input, 1);
    }

    /**
     * @param input the raw {@code sort} argument: a list of {@code {field, direction}} input
     *              objects, where {@code field} is a sort enum value such as {@code PRICE}
     */
    public List<Sort> sort(QueryFields fields, List<? extends Map<String, ?>> input) {
        if (input == null || input.isEmpty()) {
            return List.of();
        }
        if (input.size() > MAX_SORT_CRITERIA) {
            throw new InvalidQueryException("sort accepts at most " + MAX_SORT_CRITERIA + " criteria");
        }
        List<Sort> sort = new ArrayList<>();
        for (Map<String, ?> criterion : input) {
            String name = String.valueOf(criterion.get("field"));
            Field field = fields.sortField(name)
                    .filter(Field::sortable)
                    .orElseThrow(() -> new InvalidQueryException("Cannot sort on " + name));
            Object direction = criterion.get("direction");
            sort.add(new Sort(field.path(), direction == null || "ASC".equals(String.valueOf(direction))));
        }
        return sort;
    }

    /** Parses one filter argument, counting its conditions against {@code maxConditions}. */
    private final class FilterParser {

        private final QueryFields fields;
        private int conditions;

        FilterParser(QueryFields fields) {
            this.fields = fields;
        }

        Filter parseObject(Map<String, ?> input, int depth) {
            if (depth > maxDepth) {
                throw new InvalidQueryException("filter is nested more than " + maxDepth + " levels deep");
            }
            List<Filter> parts = new ArrayList<>();
            for (Map.Entry<String, ?> entry : input.entrySet()) {
                String key = entry.getKey();
                Object value = entry.getValue();
                if (value == null) {
                    continue;
                }
                switch (key) {
                    case "and" -> parts.add(new Filter.And(parseList(key, value, depth)));
                    case "or" -> parts.add(new Filter.Or(parseList(key, value, depth)));
                    case "not" -> {
                        Filter inner = parseObject(asMap(key, value), depth + 1);
                        if (inner == null) {
                            throw new InvalidQueryException("'not' needs a condition");
                        }
                        parts.add(new Filter.Not(inner));
                    }
                    default -> {
                        Field field = fields.field(key)
                                .orElseThrow(() -> new InvalidQueryException("Cannot filter on '" + key + "'"));
                        parts.addAll(parseField(field, asMap(key, value)));
                    }
                }
            }
            return combine(parts);
        }

        private List<Filter> parseList(String key, Object value, int depth) {
            if (!(value instanceof List<?> list)) {
                throw new InvalidQueryException("'" + key + "' must be a list of filters");
            }
            List<Filter> filters = new ArrayList<>();
            for (Object item : list) {
                Filter filter = item != null ? parseObject(asMap(key, item), depth + 1) : null;
                if (filter != null) {
                    filters.add(filter);
                }
            }
            if (filters.isEmpty()) {
                throw new InvalidQueryException("'" + key + "' needs at least one condition");
            }
            return filters;
        }

        private List<Filter> parseField(Field field, Map<String, ?> operators) {
            List<Filter> filters = new ArrayList<>();
            Object gt = null;
            Object gte = null;
            Object lt = null;
            Object lte = null;
            for (Map.Entry<String, ?> entry : operators.entrySet()) {
                String op = entry.getKey();
                Object value = entry.getValue();
                if (value == null) {
                    continue;
                }
                if (++conditions > maxConditions) {
                    throw new InvalidQueryException("filter has more than " + maxConditions + " conditions");
                }
                switch (op) {
                    case "eq" -> filters.add(new Filter.Equals(exactPath(field, op), value(field, value)));
                    case "in" -> filters.add(new Filter.In(exactPath(field, op), values(field, value)));
                    case "gt" -> gt = rangeValue(field, op, value);
                    case "gte" -> gte = rangeValue(field, op, value);
                    case "lt" -> lt = rangeValue(field, op, value);
                    case "lte" -> lte = rangeValue(field, op, value);
                    case "prefix" -> {
                        if (field.type() != Type.ID && field.type() != Type.STRING) {
                            throw unsupported(field, op);
                        }
                        String prefix = text(field, value);
                        if (prefix.length() < minPrefixLength) {
                            throw new InvalidQueryException("'prefix' on '" + field.name() + "' needs at least "
                                    + minPrefixLength + " characters");
                        }
                        filters.add(new Filter.Prefix(field.path(), prefix));
                    }
                    case "match" -> {
                        if (field.textPath() == null) {
                            throw unsupported(field, op);
                        }
                        filters.add(new Filter.Match(field.textPath(), text(field, value)));
                    }
                    case "exists" -> {
                        Filter exists = new Filter.Exists(field.path() != null ? field.path() : field.textPath());
                        filters.add(Boolean.TRUE.equals(value) ? exists : new Filter.Not(exists));
                    }
                    default -> throw unsupported(field, op);
                }
            }
            if (gt != null || gte != null || lt != null || lte != null) {
                // rangeValue made the bounds Doubles for numbers and Strings for dates
                filters.add(field.type().numeric()
                        ? new Filter.NumberRange(field.path(), (Double) gt, (Double) gte, (Double) lt, (Double) lte)
                        : new Filter.DateRange(field.path(), (String) gt, (String) gte, (String) lt, (String) lte));
            }
            return filters;
        }
    }

    private static String exactPath(Field field, String op) {
        if (field.path() == null) {
            throw unsupported(field, op);
        }
        return field.path();
    }

    private static Object rangeValue(Field field, String op, Object value) {
        return switch (field.type()) {
            case NUMBER, INTEGER -> number(field, value);
            case DATE_TIME -> dateTime(field, value);
            default -> throw unsupported(field, op);
        };
    }

    private List<Object> values(Field field, Object value) {
        if (!(value instanceof List<?> list)) {
            throw new InvalidQueryException("'in' on '" + field.name() + "' must be a list");
        }
        if (list.isEmpty() || list.size() > MAX_IN_VALUES) {
            throw new InvalidQueryException(
                    "'in' on '" + field.name() + "' needs between 1 and " + MAX_IN_VALUES + " values");
        }
        return list.stream().map(v -> value(field, v)).toList();
    }

    private Object value(Field field, Object value) {
        return switch (field.type()) {
            case NUMBER, INTEGER -> number(field, value);
            case DATE_TIME -> dateTime(field, value);
            case BOOLEAN -> {
                if (!(value instanceof Boolean)) {
                    throw new InvalidQueryException("'" + field.name() + "' takes true or false");
                }
                yield value;
            }
            default -> text(field, value);
        };
    }

    /** A text value, at most {@code maxInputLength} characters long. */
    private String text(Field field, Object value) {
        String text = String.valueOf(value);
        if (text.length() > maxInputLength) {
            throw new InvalidQueryException("Values for '" + field.name() + "' may have at most "
                    + maxInputLength + " characters");
        }
        return text;
    }

    private static Double number(Field field, Object value) {
        if (!(value instanceof Number number)) {
            throw new InvalidQueryException("'" + field.name() + "' takes numbers");
        }
        return number.doubleValue();
    }

    private static String dateTime(Field field, Object value) {
        String text = String.valueOf(value);
        try {
            OffsetDateTime.parse(text);
            return text;
        }
        catch (DateTimeParseException ex) {
            try {
                LocalDate.parse(text);
                return text;
            }
            catch (DateTimeParseException ex2) {
                throw new InvalidQueryException("'" + field.name() + "' takes ISO-8601 dates, such as "
                        + "2026-12-16 or 2026-12-16T10:15:30Z, but got: " + text);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, ?> asMap(String key, Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new InvalidQueryException("'" + key + "' must be an object");
        }
        return (Map<String, ?>) map;
    }

    private static Filter combine(List<Filter> parts) {
        return switch (parts.size()) {
            case 0 -> null;
            case 1 -> parts.get(0);
            default -> new Filter.And(parts);
        };
    }

    private static InvalidQueryException unsupported(Field field, String op) {
        return new InvalidQueryException("Operator '" + op + "' is not supported on '" + field.name() + "' ("
                + field.type().name().toLowerCase(Locale.ROOT) + ")");
    }
}
