package com.example.dataplatform.service.query;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The fields of one entity type that clients may filter and sort on, with their type and
 * where they are stored. Only these fields can be used, so the GraphQL schema documents
 * exactly what can be queried, and clients can never reach fields that are not meant for it.
 *
 * <pre>{@code
 * QueryFields.builder()
 *     .id("id", "id")
 *     .string("name", "name.keyword", "name")   // exact (keyword) and full-text paths
 *     .text("description", "description")
 *     .number("price", "price")
 *     .dateTime("updatedAt", "updatedAt")
 *     .build();
 * }</pre>
 *
 * In the GraphQL schema, a field {@code updatedAt} appears in the entity's filter input as
 * {@code updatedAt: DateTimeFilter} and in its sort enum as {@code UPDATED_AT}.
 */
public final class QueryFields {

    /** Field type; determines the GraphQL filter input type and the allowed operators. */
    public enum Type {
        /** {@code IdFilter}: eq, in, prefix, exists. */
        ID,
        /** {@code StringFilter}: eq, in, prefix, exists, and match if it has a text path. */
        STRING,
        /** {@code TextFilter}: match, exists. Not sortable. */
        TEXT,
        /** {@code FloatFilter} or {@code IntFilter}: eq, in, gt, gte, lt, lte, exists. */
        NUMBER,
        /** {@code DateTimeFilter}: eq, gt, gte, lt, lte, exists (ISO-8601 values). */
        DATE_TIME,
        /** {@code BooleanFilter}: eq, exists. */
        BOOLEAN
    }

    /**
     * @param name     name of the field in the GraphQL schema
     * @param type     the field type
     * @param path     storage path for exact matching, ranges and sorting ({@code null} for
     *                 {@link Type#TEXT})
     * @param textPath storage path of the analyzed (full-text) field, if any
     */
    public record Field(String name, Type type, String path, String textPath) {

        /** Name of the field in a GraphQL sort enum: {@code updatedAt} → {@code UPDATED_AT}. */
        public String sortName() {
            return name.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toUpperCase(Locale.ROOT);
        }

        public boolean sortable() {
            return path != null;
        }
    }

    private final Map<String, Field> fields;
    private final Map<String, Field> bySortName = new LinkedHashMap<>();

    private QueryFields(Map<String, Field> fields) {
        this.fields = Map.copyOf(fields);
        fields.values().forEach(f -> bySortName.put(f.sortName(), f));
    }

    public static Builder builder() {
        return new Builder();
    }

    public Optional<Field> field(String name) {
        return Optional.ofNullable(fields.get(name));
    }

    /** Looks up a field by its sort enum name, e.g. {@code UPDATED_AT}. */
    public Optional<Field> sortField(String sortName) {
        return Optional.ofNullable(bySortName.get(sortName));
    }

    public static final class Builder {

        private final Map<String, Field> fields = new LinkedHashMap<>();

        private Builder() {
        }

        public Builder id(String name, String path) {
            return add(new Field(name, Type.ID, path, null));
        }

        /** A string matched exactly (keyword field), without full-text matching. */
        public Builder string(String name, String keywordPath) {
            return add(new Field(name, Type.STRING, keywordPath, null));
        }

        /** A string with an exact (keyword) and a full-text (text) representation. */
        public Builder string(String name, String keywordPath, String textPath) {
            return add(new Field(name, Type.STRING, keywordPath, textPath));
        }

        /** Full text only (text field): matching, but no exact matching or sorting. */
        public Builder text(String name, String textPath) {
            return add(new Field(name, Type.TEXT, null, textPath));
        }

        public Builder number(String name, String path) {
            return add(new Field(name, Type.NUMBER, path, null));
        }

        public Builder dateTime(String name, String path) {
            return add(new Field(name, Type.DATE_TIME, path, null));
        }

        public Builder bool(String name, String path) {
            return add(new Field(name, Type.BOOLEAN, path, null));
        }

        public QueryFields build() {
            return new QueryFields(fields);
        }

        private Builder add(Field field) {
            if (RESERVED.contains(field.name())) {
                throw new IllegalArgumentException("'" + field.name() + "' is reserved for combining filters");
            }
            if (fields.putIfAbsent(field.name(), field) != null) {
                throw new IllegalArgumentException("Field '" + field.name() + "' is defined twice");
            }
            return this;
        }
    }

    /** Keys of a filter input that combine filters instead of naming a field. */
    static final Set<String> RESERVED = Set.of("and", "or", "not");
}
