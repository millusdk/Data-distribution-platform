package com.example.dataplatform.service.query;

import java.util.List;

/**
 * Writes the GraphQL types for querying one entity type, from its {@link QueryFields}. For
 * {@code QueryFields.builder("Product")}:
 * <ul>
 * <li>{@code type ProductPage}: the result of a search, {@code items: [Product!]!} and a
 * {@code pageInfo}; the service's schema defines {@code type Product};</li>
 * <li>{@code input ProductFilter}: {@code and}, {@code or}, {@code not}, and one field per
 * query field, of its type's filter input ({@code name: StringFilter});</li>
 * <li>{@code enum ProductSortField}: one value per sortable field ({@code UPDATED_AT});</li>
 * <li>{@code input ProductSort}: a sort field and a {@code SortDirection}.</li>
 * </ul>
 * Without sortable fields, the last two are left out. The filter inputs and
 * {@code SortDirection} come from the platform's common schema.
 */
public final class QuerySchema {

    private QuerySchema() {
    }

    public static String pageType(String typeName) {
        return typeName + "Page";
    }

    public static String filterInput(String typeName) {
        return typeName + "Filter";
    }

    public static String sortInput(String typeName) {
        return typeName + "Sort";
    }

    public static String sortEnum(String typeName) {
        return typeName + "SortField";
    }

    /** The schema definitions (SDL) for {@code fields}, which must have a type name. */
    public static String of(QueryFields fields) {
        String type = fields.typeName().orElseThrow(
                () -> new IllegalArgumentException("Query fields without a type name have no generated schema"));
        String filter = filterInput(type);
        StringBuilder sdl = new StringBuilder();

        description(sdl, "", "One page of " + type + " results.");
        sdl.append("type ").append(pageType(type)).append(" {\n");
        field(sdl, "The results on this page, in order.", "items", "[" + type + "!]!");
        field(sdl, "Where this page is, and how to read the next one.", "pageInfo", "PageInfo!");
        sdl.append("}\n\n");

        description(sdl, "", "Conditions on " + type + " results. All conditions in one " + filter
                + " must match; use `and`, `or` and `not` to combine them differently.");
        sdl.append("input ").append(filter).append(" {\n");
        field(sdl, "All of the filters must match.", "and", "[" + filter + "!]");
        field(sdl, "At least one of the filters must match.", "or", "[" + filter + "!]");
        field(sdl, "The filter must not match.", "not", filter);
        for (QueryFields.Field field : fields.fields()) {
            field(sdl, field.description(), field.name(), field.type().filterType());
        }
        sdl.append("}\n");

        List<QueryFields.Field> sortable = fields.fields().stream().filter(QueryFields.Field::sortable).toList();
        if (!sortable.isEmpty()) {
            sdl.append('\n');
            description(sdl, "", "What " + type + " results can be sorted by. Results that compare equal "
                    + "are ordered by id.");
            sdl.append("enum ").append(sortEnum(type)).append(" {\n");
            for (QueryFields.Field field : sortable) {
                description(sdl, "    ", field.description());
                sdl.append("    ").append(field.sortName()).append('\n');
            }
            sdl.append("}\n\n");
            description(sdl, "", "One sort criterion for " + type + " results.");
            sdl.append("input ").append(sortInput(type)).append(" {\n");
            field(sdl, null, "field", sortEnum(type) + "!");
            field(sdl, null, "direction", "SortDirection = ASC");
            sdl.append("}\n");
        }
        return sdl.toString();
    }

    private static void field(StringBuilder sdl, String description, String name, String type) {
        description(sdl, "    ", description);
        sdl.append("    ").append(name).append(": ").append(type).append('\n');
    }

    private static void description(StringBuilder sdl, String indent, String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        // A block string; only """ needs escaping in it
        sdl.append(indent).append("\"\"\"").append(text.strip().replace("\"\"\"", "\\\"\"\"")).append("\"\"\"\n");
    }
}
