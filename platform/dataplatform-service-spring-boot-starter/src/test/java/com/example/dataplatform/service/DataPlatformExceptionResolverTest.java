package com.example.dataplatform.service;

import static org.assertj.core.api.Assertions.assertThat;

import graphql.GraphQLError;
import graphql.execution.ExecutionStepInfo;
import graphql.execution.MergedField;
import graphql.execution.ResultPath;
import graphql.language.Field;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import graphql.schema.GraphQLObjectType;
import org.junit.jupiter.api.Test;

import org.springframework.graphql.execution.ErrorType;

class DataPlatformExceptionResolverTest {

    private final DataPlatformExceptionResolver resolver = new DataPlatformExceptionResolver();

    @Test
    void anInvalidQueryIsABadRequestWithItsMessage() {
        GraphQLError error = resolve(new InvalidQueryException("size must be between 1 and 100"));

        assertThat(error.getErrorType()).isEqualTo(ErrorType.BAD_REQUEST);
        assertThat(error.getMessage()).isEqualTo("size must be between 1 and 100");
    }

    @Test
    void anExpiredSnapshotIsABadRequest() {
        assertThat(resolve(new SnapshotExpiredException()).getErrorType()).isEqualTo(ErrorType.BAD_REQUEST);
    }

    @Test
    void anyOtherIllegalArgumentIsLeftToTheDefaultHandlingWhichHidesIt() {
        assertThat(resolve(new IllegalArgumentException("Unrecognized field \"price\" (class com.example.Internal)")))
                .isNull();
    }

    private GraphQLError resolve(Throwable ex) {
        DataFetchingEnvironment env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
                .executionStepInfo(ExecutionStepInfo.newExecutionStepInfo()
                        .type(GraphQLObjectType.newObject().name("Query").build())
                        .path(ResultPath.rootPath().segment("products"))
                        .build())
                .mergedField(MergedField.newMergedField(Field.newField("products").build()).build())
                .build();
        return resolver.resolveToSingleError(ex, env);
    }
}
