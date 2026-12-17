package com.example.dataplatform.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import graphql.ExecutionInput;
import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.execution.CoercedVariables;
import graphql.introspection.IntrospectionQuery;
import graphql.parser.Parser;
import graphql.schema.DataFetcher;
import graphql.schema.GraphQLSchema;
import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.SchemaGenerator;
import graphql.schema.idl.SchemaParser;
import org.junit.jupiter.api.Test;

class QueryCostInstrumentationTest {

    /**
     * Products are searched (Query.products) or looked up (Query.product); category, related
     * and reviews are fetched by code of their own; the other fields come from the document.
     */
    private static final String SDL = """
            directive @cost(weight: Int!) on FIELD_DEFINITION
            type Query {
                products(size: Int): ProductPage!
                product(id: ID!): Product
            }
            type ProductPage { items: [Product!]!, pageInfo: PageInfo! }
            type PageInfo { hasNext: Boolean! }
            type Product {
                id: ID!
                name: String
                tags: [String!]
                category: Category
                related: [Product!]
                reviews(size: Int): [Review!]
                summary: String @cost(weight: 50)
            }
            type Category { name: String }
            type Review { text: String }
            """;

    private static final GraphQLSchema SCHEMA = schema();

    /** Defaults, except a page size of 20 and at most 100. */
    private final QueryCostInstrumentation instrumentation = new QueryCostInstrumentation(ServiceProperties.defaults());

    @Test
    void searchCostsTheSearchPlusEachItemsFields() {
        // 10 (search) + items: 1 + 100 × 2 + pageInfo: 1 + 1
        assertThat(cost("{ products(size: 100) { items { id name } pageInfo { hasNext } } }")).isEqualTo(213);
    }

    @Test
    void missingSizeCountsAsDefaultPageSize() {
        // 10 + 1 + 20 × 1
        assertThat(cost("{ products { items { id } } }")).isEqualTo(31);
    }

    @Test
    void sizeCanComeFromAVariable() {
        assertThat(cost("query($n: Int) { products(size: $n) { items { id } } }", Map.of("n", 50))).isEqualTo(61);
    }

    @Test
    void listsInTheLoadedDocumentDoNotMultiply() {
        // tags is part of the document: 10 + 1 + 10 × 1
        assertThat(cost("{ products(size: 10) { items { tags } } }")).isEqualTo(21);
    }

    @Test
    void fetchedFieldsCostMoreAndMultiplyWithThePage() {
        // 10 + 1 + 10 × (category: 10 + name: 1)
        assertThat(cost("{ products(size: 10) { items { category { name } } } }")).isEqualTo(121);
    }

    @Test
    void fetchedListWithoutSizeCountsAsMaximumPageSize() {
        // 10 (lookup) + related: 10 + 100 × 1
        assertThat(cost("{ product(id: \"1\") { related { id } } }")).isEqualTo(120);
    }

    @Test
    void fetchedListWithSizeUsesItsSize() {
        // 10 + reviews: 10 + 5 × 1
        assertThat(cost("{ product(id: \"1\") { reviews(size: 5) { text } } }")).isEqualTo(25);
    }

    @Test
    void costDirectiveOverridesTheFieldsOwnCost() {
        assertThat(cost("{ product(id: \"1\") { summary } }")).isEqualTo(60);
    }

    @Test
    void typenameAndFragmentsAreHandled() {
        assertThat(cost("{ products(size: 10) { __typename ...page } } fragment page on ProductPage { items { id } }"))
                .isEqualTo(21);
    }

    @Test
    void nestedPagesMultiply() {
        // 10 + 1 + 100 × (related: 10 + 100 × (category: 10 + 1)) = 111,011
        assertThat(cost("{ products(size: 100) { items { related { category { name } } } } }")).isEqualTo(111_011);
    }

    @Test
    void rejectsTooManyTopLevelFields() {
        String aliases = IntStream.rangeClosed(1, 11).mapToObj(i -> "p" + i + ": product(id: \"1\") { id }")
                .collect(Collectors.joining(" "));

        ExecutionResult result = execute("{ " + aliases + " }", ServiceProperties.defaults());

        assertThat(result.getErrors()).singleElement().satisfies(error -> assertThat(error.getMessage())
                .contains("11 top-level fields, more than the limit of 10"));
    }

    @Test
    void rejectsQueriesAboveTheCostLimit() {
        ExecutionResult result = execute("{ products(size: 100) { items { id name } } }", withMaxCost(200));

        assertThat(result.getErrors()).singleElement().satisfies(error -> assertThat(error.getMessage())
                .contains("estimated cost is 211, more than the limit of 200"));
    }

    @Test
    void allowsQueriesWithinTheLimits() {
        assertThat(execute("{ products(size: 100) { items { id name } } }", withMaxCost(211)).getErrors()).isEmpty();
    }

    @Test
    void allowsIntrospectionWhateverItsCost() {
        assertThat(execute(IntrospectionQuery.INTROSPECTION_QUERY, withMaxCost(1)).getErrors()).isEmpty();
    }

    private long cost(String query) {
        return cost(query, Map.of());
    }

    private long cost(String query, Map<String, Object> variables) {
        return instrumentation.measure(SCHEMA, Parser.parse(query), null, CoercedVariables.of(variables)).total();
    }

    private static ExecutionResult execute(String query, ServiceProperties properties) {
        GraphQL graphQL = GraphQL.newGraphQL(SCHEMA).instrumentation(new QueryCostInstrumentation(properties)).build();
        return graphQL.execute(ExecutionInput.newExecutionInput(query).build());
    }

    private static ServiceProperties withMaxCost(int maxQueryCost) {
        return new ServiceProperties(20, 100, 10, maxQueryCost, 10, 5, 50, 256, 2, Duration.ofSeconds(5), "id", Duration.ofMinutes(1), 10_000, Duration.ofMinutes(2), null);
    }

    private static GraphQLSchema schema() {
        DataFetcher<?> page = env -> Map.of("items", List.of(), "pageInfo", Map.of("hasNext", false));
        DataFetcher<?> none = env -> null;
        RuntimeWiring wiring = RuntimeWiring.newRuntimeWiring()
                .type("Query", t -> t.dataFetcher("products", page).dataFetcher("product", none))
                .type("Product", t -> t.dataFetcher("category", none).dataFetcher("related", none)
                        .dataFetcher("reviews", none))
                .build();
        return new SchemaGenerator().makeExecutableSchema(new SchemaParser().parse(SDL), wiring);
    }
}
