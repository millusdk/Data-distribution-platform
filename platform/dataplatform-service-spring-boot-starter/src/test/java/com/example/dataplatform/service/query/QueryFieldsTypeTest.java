package com.example.dataplatform.service.query;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

import graphql.language.InputObjectTypeDefinition;
import graphql.language.InputValueDefinition;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Each {@link QueryFields.Type} declares the operators the parser accepts; the common schema
 * declares the same operators for clients. They must not drift apart.
 */
class QueryFieldsTypeTest {

    private static final TypeDefinitionRegistry COMMON_SCHEMA = commonSchema();

    @ParameterizedTest
    @EnumSource(QueryFields.Type.class)
    void operatorsAreTheFieldsOfTheFilterInput(QueryFields.Type type) {
        InputObjectTypeDefinition input = COMMON_SCHEMA
                .getType(type.filterType(), InputObjectTypeDefinition.class)
                .orElseThrow(() -> new AssertionError("The common schema has no input " + type.filterType()));

        assertThat(input.getInputValueDefinitions().stream().map(InputValueDefinition::getName)
                .collect(Collectors.toSet())).isEqualTo(type.operators());
    }

    private static TypeDefinitionRegistry commonSchema() {
        try (InputStream in = QueryFieldsTypeTest.class.getResourceAsStream("/dataplatform/graphql/common.graphqls")) {
            return new SchemaParser().parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
