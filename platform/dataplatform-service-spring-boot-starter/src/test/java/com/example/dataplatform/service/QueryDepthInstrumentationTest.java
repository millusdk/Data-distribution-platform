package com.example.dataplatform.service;

import static org.assertj.core.api.Assertions.assertThat;

import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.introspection.IntrospectionQuery;
import graphql.schema.GraphQLSchema;
import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.SchemaGenerator;
import graphql.schema.idl.SchemaParser;
import org.junit.jupiter.api.Test;

class QueryDepthInstrumentationTest {

    private final GraphQL graphQL = GraphQL.newGraphQL(schema())
            .instrumentation(new QueryDepthInstrumentation(TestProperties.service("max-query-depth", "3")))
            .build();

    @Test
    void allowsFullIntrospectionQueryDespiteItsDepth() {
        ExecutionResult result = graphQL.execute(IntrospectionQuery.INTROSPECTION_QUERY);

        assertThat(result.getErrors()).isEmpty();
    }

    @Test
    void allowsQueriesWithinLimit() {
        assertThat(graphQL.execute("{ node { child { name } } }").getErrors()).isEmpty();
    }

    @Test
    void rejectsQueriesBeyondLimit() {
        ExecutionResult result = graphQL.execute("{ node { child { child { child { name } } } } }");

        assertThat(result.getErrors()).singleElement()
                .satisfies(error -> assertThat(error.getMessage()).contains("maximum query depth exceeded"));
    }

    @Test
    void doesNotExemptQueriesMixingIntrospectionAndData() {
        ExecutionResult result = graphQL.execute("{ __typename node { child { child { child { name } } } } }");

        assertThat(result.getErrors()).isNotEmpty();
    }

    private static GraphQLSchema schema() {
        String sdl = """
                type Query { node: Node }
                type Node { name: String, child: Node }
                """;
        return new SchemaGenerator().makeExecutableSchema(new SchemaParser().parse(sdl),
                RuntimeWiring.newRuntimeWiring().build());
    }
}
