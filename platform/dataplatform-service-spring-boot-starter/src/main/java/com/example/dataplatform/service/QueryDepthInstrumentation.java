package com.example.dataplatform.service;

import graphql.ExecutionResult;
import graphql.analysis.MaxQueryDepthInstrumentation;
import graphql.execution.instrumentation.InstrumentationContext;
import graphql.execution.instrumentation.InstrumentationState;
import graphql.execution.instrumentation.SimpleInstrumentationContext;
import graphql.execution.instrumentation.parameters.InstrumentationExecuteOperationParameters;
import graphql.language.Field;
import graphql.language.OperationDefinition;

/**
 * Limits the nesting depth of client queries, but lets schema introspection through.
 * <p>
 * The standard introspection query used by GraphiQL, IDEs and code generators to download the
 * schema is 13 levels deep, so a plain depth limit would break those tools. Introspection
 * only reads schema metadata and is cheap. Disable it altogether with
 * {@code spring.graphql.schema.introspection.enabled=false} if clients should not see the
 * schema.
 */
public class QueryDepthInstrumentation extends MaxQueryDepthInstrumentation {

    /** Allows queries up to {@link ServiceProperties#maxQueryDepth()} levels deep. */
    public QueryDepthInstrumentation(ServiceProperties properties) {
        super(properties.maxQueryDepth());
    }

    @Override
    public InstrumentationContext<ExecutionResult> beginExecuteOperation(
            InstrumentationExecuteOperationParameters parameters, InstrumentationState state) {
        if (isIntrospectionOnly(parameters.getExecutionContext().getOperationDefinition())) {
            return SimpleInstrumentationContext.noOp();
        }
        return super.beginExecuteOperation(parameters, state);
    }

    /** True if every top-level selection is an introspection field ({@code __schema}, {@code __type}, ...). */
    static boolean isIntrospectionOnly(OperationDefinition operation) {
        if (operation.getOperation() != OperationDefinition.Operation.QUERY) {
            return false;
        }
        var selections = operation.getSelectionSet().getSelections();
        return !selections.isEmpty() && selections.stream()
                .allMatch(selection -> selection instanceof Field field && field.getName().startsWith("__"));
    }
}
