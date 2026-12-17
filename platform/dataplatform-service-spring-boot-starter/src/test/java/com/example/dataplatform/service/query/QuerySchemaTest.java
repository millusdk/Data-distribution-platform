package com.example.dataplatform.service.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import graphql.schema.GraphQLEnumType;
import graphql.schema.GraphQLInputObjectType;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLSchema;
import graphql.schema.GraphQLTypeUtil;
import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.SchemaGenerator;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;
import org.junit.jupiter.api.Test;

class QuerySchemaTest {

    private static final QueryFields PRODUCT = QueryFields.builder("Product")
            .id("id", "id")
            .string("name", "name.keyword", "name")
            .text("description", "description").description("Matched as full text.")
            .number("price", "price")
            .integer("stock", "stock")
            .dateTime("updatedAt", "updatedAt")
            .bool("active", "active")
            .build();

    @Test
    void generatesThePageFilterSortAndSortFieldTypes() {
        assertThat(QuerySchema.of(PRODUCT)).isEqualTo("""
                \"""One page of Product results.\"""
                type ProductPage {
                    \"""The results on this page, in order.\"""
                    items: [Product!]!
                    \"""Where this page is, and how to read the next one.\"""
                    pageInfo: PageInfo!
                }

                \"""Conditions on Product results. All conditions in one ProductFilter must match; use `and`, `or` and `not` to combine them differently.\"""
                input ProductFilter {
                    \"""All of the filters must match.\"""
                    and: [ProductFilter!]
                    \"""At least one of the filters must match.\"""
                    or: [ProductFilter!]
                    \"""The filter must not match.\"""
                    not: ProductFilter
                    id: IdFilter
                    name: StringFilter
                    \"""Matched as full text.\"""
                    description: TextFilter
                    price: FloatFilter
                    stock: IntFilter
                    updatedAt: DateTimeFilter
                    active: BooleanFilter
                }

                \"""What Product results can be sorted by. Results that compare equal are ordered by id.\"""
                enum ProductSortField {
                    ID
                    NAME
                    PRICE
                    STOCK
                    UPDATED_AT
                    ACTIVE
                }

                \"""One sort criterion for Product results.\"""
                input ProductSort {
                    field: ProductSortField!
                    direction: SortDirection = ASC
                }
                """);
    }

    @Test
    void buildsWithTheCommonSchema() throws IOException {
        GraphQLSchema schema = schema(QuerySchema.of(PRODUCT) + """
                type Query {
                    products(filter: ProductFilter, sort: [ProductSort!]): ProductPage!
                }
                type Product {
                    id: ID!
                }
                """);

        assertThat(GraphQLTypeUtil.simplePrint(((GraphQLObjectType) schema.getType("ProductPage"))
                .getFieldDefinition("items").getType())).isEqualTo("[Product!]!");
        GraphQLInputObjectType filter = (GraphQLInputObjectType) schema.getType("ProductFilter");
        assertThat(GraphQLTypeUtil.simplePrint(filter.getField("updatedAt").getType())).isEqualTo("DateTimeFilter");
        assertThat(GraphQLTypeUtil.simplePrint(filter.getField("or").getType())).isEqualTo("[ProductFilter!]");
        assertThat(((GraphQLEnumType) schema.getType("ProductSortField")).getValues())
                .extracting(value -> value.getName())
                .containsExactly("ID", "NAME", "PRICE", "STOCK", "UPDATED_AT", "ACTIVE");
        GraphQLInputObjectType sort = (GraphQLInputObjectType) schema.getType("ProductSort");
        assertThat(sort.getField("direction").getInputFieldDefaultValue().getValue()).isNotNull();
    }

    @Test
    void withoutSortableFieldsThereIsNoSorting() {
        String sdl = QuerySchema.of(QueryFields.builder("Note").text("body", "body").build());

        assertThat(sdl).contains("input NoteFilter").doesNotContain("NoteSort");
    }

    @Test
    void quotesInDescriptionsAreEscaped() throws IOException {
        String sdl = QuerySchema.of(QueryFields.builder("Note").id("id", "id")
                .description("Say \"\"\"hi\"\"\" here").build());

        assertThat(sdl).contains("\"\"\"Say \\\"\"\"hi\\\"\"\" here\"\"\"");
        // and the result still parses
        schema(sdl + "type Query { notes(filter: NoteFilter): NotePage! } type Note { id: ID! }");
    }

    @Test
    void typeNamesMustBeGraphQlTypeNames() {
        assertThatIllegalArgumentException().isThrownBy(() -> QueryFields.builder("product"));
        assertThatIllegalArgumentException().isThrownBy(() -> QueryFields.builder("Pro-duct"));
        assertThatIllegalArgumentException().isThrownBy(() -> QuerySchema.of(QueryFields.builder().id("id", "id").build()));
    }

    @Test
    void aDescriptionNeedsAFieldBeforeIt() {
        assertThatIllegalStateException().isThrownBy(() -> QueryFields.builder("Note").description("x"));
    }

    private static GraphQLSchema schema(String sdl) throws IOException {
        TypeDefinitionRegistry registry = new SchemaParser().parse(sdl);
        try (InputStream common = QuerySchemaTest.class.getResourceAsStream("/dataplatform/graphql/common.graphqls")) {
            registry.merge(new SchemaParser().parse(new String(common.readAllBytes(), StandardCharsets.UTF_8)));
        }
        return new SchemaGenerator().makeExecutableSchema(registry, RuntimeWiring.newRuntimeWiring().build());
    }
}
