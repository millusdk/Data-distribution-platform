package com.example.dataplatform.service.query;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The fields of one entity type that clients may filter and sort on, with their type and
 * where they are stored. Only these fields can be used, so clients can never reach fields
 * that are not meant for it.
 *
 * <pre>{@code
 * @Bean
 * QueryFields productFields() {
 *     return QueryFields.builder("Product")
 *         .id("id", "id")
 *         .string("name", "name.keyword", "name")   // exact (keyword) and full-text paths
 *         .text("description", "description")
 *         .number("price", "price").description("Price in euros.")
 *         .dateTime("updatedAt", "updatedAt")
 *         .build();
 * }
 * }</pre>
 *
 * Declared as a bean with a type name, the service starter generates the GraphQL types for
 * it ({@link QuerySchema}): the result type {@code ProductPage}, the filter input
 * {@code ProductFilter} (a field
 * {@code updatedAt} appears as {@code updatedAt: DateTimeFilter}), the sort enum
 * {@code ProductSortField} (with {@code UPDATED_AT}) and the sort input {@code ProductSort}.
 * The schema files only refer to them, so the schema and the fields can't drift apart.
 */
public final class QueryFields {

    private static final Pattern TYPE_NAME = Pattern.compile("[A-Z][A-Za-z0-9]*");

    /** Field type; determines the GraphQL filter input type and the allowed operators. */
    public enum Type {
        /** {@code IdFilter}: eq, in, prefix, exists. */
        ID("IdFilter"),
        /** {@code StringFilter}: eq, in, prefix, exists, and match if it has a text path. */
        STRING("StringFilter"),
        /** {@code TextFilter}: match, exists. Not sortable. */
        TEXT("TextFilter"),
        /** {@code FloatFilter}: eq, in, gt, gte, lt, lte, exists. */
        NUMBER("FloatFilter"),
        /** {@code IntFilter}: eq, in, gt, gte, lt, lte, exists. */
        INTEGER("IntFilter"),
        /** {@code DateTimeFilter}: eq, gt, gte, lt, lte, exists (ISO-8601 values). */
        DATE_TIME("DateTimeFilter"),
        /** {@code BooleanFilter}: eq, exists. */
        BOOLEAN("BooleanFilter");

        private final String filterType;

        Type(String filterType) {
            this.filterType = filterType;
        }

        /** The GraphQL input type with this type's conditions, from the common schema. */
        public String filterType() {
            return filterType;
        }

        /** Numbers, whole or not: compared as numbers, with ranges. */
        public boolean numeric() {
            return this == NUMBER || this == INTEGER;
        }
    }

    /**
     * @param name        name of the field in the GraphQL schema
     * @param type        the field type
     * @param path        storage path for exact matching, ranges and sorting ({@code null} for
     *                    {@link Type#TEXT})
     * @param textPath    storage path of the analyzed (full-text) field, if any
     * @param description description of the field in the generated schema, if any
     */
    public record Field(String name, Type type, String path, String textPath, String description) {

        public Field(String name, Type type, String path, String textPath) {
            this(name, type, path, textPath, null);
        }

        /** Name of the field in a GraphQL sort enum: {@code updatedAt} → {@code UPDATED_AT}. */
        public String sortName() {
            return name.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toUpperCase(Locale.ROOT);
        }

        public boolean sortable() {
            return path != null;
        }

        Field withDescription(String text) {
            return new Field(name, type, path, textPath, text);
        }
    }

    private final String typeName;
    private final Map<String, Field> fields;
    private final Map<String, Field> bySortName = new LinkedHashMap<>();

    private QueryFields(String typeName, Map<String, Field> fields) {
        this.typeName = typeName;
        this.fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
        fields.values().forEach(f -> bySortName.put(f.sortName(), f));
    }

    /**
     * Fields whose GraphQL types are written by hand. Prefer {@link #builder(String)}, which
     * generates them.
     */
    public static Builder builder() {
        return new Builder(null);
    }

    /**
     * Fields of the GraphQL type {@code typeName}, e.g. {@code Product}; the service starter
     * generates {@code <typeName>Page}, {@code <typeName>Filter}, {@code <typeName>Sort} and
     * {@code <typeName>SortField} for them when they are a bean.
     */
    public static Builder builder(String typeName) {
        if (typeName == null || !TYPE_NAME.matcher(typeName).matches()) {
            throw new IllegalArgumentException("Type name '" + typeName + "' must start with a capital letter and "
                    + "contain only letters and digits, like a GraphQL type name");
        }
        return new Builder(typeName);
    }

    /** The GraphQL type these fields belong to, or empty when its query types are written by hand. */
    public Optional<String> typeName() {
        return Optional.ofNullable(typeName);
    }

    /** All fields, in the order they were declared. */
    public Collection<Field> fields() {
        return fields.values();
    }

    public Optional<Field> field(String name) {
        return Optional.ofNullable(fields.get(name));
    }

    /** Looks up a field by its sort enum name, e.g. {@code UPDATED_AT}. */
    public Optional<Field> sortField(String sortName) {
        return Optional.ofNullable(bySortName.get(sortName));
    }

    public static final class Builder {

        private final String typeName;
        private final Map<String, Field> fields = new LinkedHashMap<>();
        private Field last;

        private Builder(String typeName) {
            this.typeName = typeName;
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

        /** A decimal number ({@code FloatFilter}). */
        public Builder number(String name, String path) {
            return add(new Field(name, Type.NUMBER, path, null));
        }

        /** A whole number ({@code IntFilter}). */
        public Builder integer(String name, String path) {
            return add(new Field(name, Type.INTEGER, path, null));
        }

        public Builder dateTime(String name, String path) {
            return add(new Field(name, Type.DATE_TIME, path, null));
        }

        public Builder bool(String name, String path) {
            return add(new Field(name, Type.BOOLEAN, path, null));
        }

        /** Describes the field declared last, in the generated schema. */
        public Builder description(String text) {
            if (last == null) {
                throw new IllegalStateException("description(...) describes the field declared before it");
            }
            last = last.withDescription(text);
            fields.put(last.name(), last);
            return this;
        }

        public QueryFields build() {
            return new QueryFields(typeName, fields);
        }

        private Builder add(Field field) {
            if (RESERVED.contains(field.name())) {
                throw new IllegalArgumentException("'" + field.name() + "' is reserved for combining filters");
            }
            if (fields.putIfAbsent(field.name(), field) != null) {
                throw new IllegalArgumentException("Field '" + field.name() + "' is defined twice");
            }
            last = field;
            return this;
        }
    }

    /** Keys of a filter input that combine filters instead of naming a field. */
    static final Set<String> RESERVED = Set.of("and", "or", "not");
}
