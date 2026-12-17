package com.example.dataplatform.service;

import java.util.HashMap;
import java.util.Map;

import graphql.ExecutionResult;
import graphql.TrivialDataFetcher;
import graphql.analysis.QueryTraverser;
import graphql.analysis.QueryVisitorFieldEnvironment;
import graphql.analysis.QueryVisitorStub;
import graphql.execution.AbortExecutionException;
import graphql.execution.CoercedVariables;
import graphql.execution.ExecutionContext;
import graphql.execution.instrumentation.InstrumentationContext;
import graphql.execution.instrumentation.InstrumentationState;
import graphql.execution.instrumentation.SimpleInstrumentationContext;
import graphql.execution.instrumentation.SimplePerformantInstrumentation;
import graphql.execution.instrumentation.parameters.InstrumentationExecuteOperationParameters;
import graphql.language.Document;
import graphql.schema.DataFetcher;
import graphql.schema.FieldCoordinates;
import graphql.schema.GraphQLAppliedDirective;
import graphql.schema.GraphQLAppliedDirectiveArgument;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLSchema;
import graphql.schema.GraphQLTypeUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Rejects GraphQL operations that would be too expensive, before they run: operations with
 * too many top-level fields (aliases make one request run the same search many times), and
 * operations whose estimated cost exceeds a limit.
 * <p>
 * The cost is derived from each service's own schema, so it needs no code per data model:
 * <ul>
 * <li>A field that is read from the document already loaded costs 1.</li>
 * <li>A field that causes a fetch costs {@value #FETCH_COST}: any field with its own data
 * fetcher, i.e. a {@code @QueryMapping}, {@code @SchemaMapping} or {@code @BatchMapping}.
 * Plain document fields use graphql-java's trivial property fetcher.</li>
 * <li>{@code @cost(weight: n)} on a field in the schema overrides either value.</li>
 * <li>A list field multiplies the cost of what it contains by the number of items it can
 * return: its {@code size} argument if it has one, otherwise the {@code size} argument of the
 * field that returns its page (such as {@code items} in {@code products(size: 50)}), otherwise
 * the maximum page size if the list is fetched, and 1 for a list that is part of the loaded
 * document. A missing {@code size} counts as the default page size.</li>
 * </ul>
 * For example, {@code products(size: 100) { items { id name price } pageInfo { hasNext } } }
 * costs 10 (the search) + 1 + 100 × 3 (the items) + 1 + 1 (the page info) = 313.
 * <p>
 * Schema introspection (GraphiQL, IDEs, code generators) is exempt, as in
 * {@link QueryDepthInstrumentation}. The cost of each operation is logged at DEBUG, to tune
 * the limit against real queries.
 */
public class QueryCostInstrumentation extends SimplePerformantInstrumentation {

    /** Cost of a field that is fetched by code of its own (a search or lookup). */
    static final int FETCH_COST = 10;

    /** Argument that tells how many items a list (or a page) returns. */
    static final String SIZE_ARGUMENT = "size";

    /** Schema directive overriding a field's own cost; declared in the starter's common schema. */
    static final String COST_DIRECTIVE = "cost";

    private static final Logger log = LoggerFactory.getLogger(QueryCostInstrumentation.class);

    private final ServiceProperties properties;

    public QueryCostInstrumentation(ServiceProperties properties) {
        this.properties = properties;
    }

    @Override
    public InstrumentationContext<ExecutionResult> beginExecuteOperation(
            InstrumentationExecuteOperationParameters parameters, InstrumentationState state) {
        ExecutionContext context = parameters.getExecutionContext();
        if (!QueryDepthInstrumentation.isIntrospectionOnly(context.getOperationDefinition())) {
            Cost cost = measure(context.getGraphQLSchema(), context.getDocument(),
                    context.getOperationDefinition().getName(), context.getCoercedVariables());
            log.debug("Operation {} costs {} with {} root field(s)", context.getOperationDefinition().getName(),
                    cost.total(), cost.rootFields());
            check(cost);
        }
        return SimpleInstrumentationContext.noOp();
    }

    /** The estimated cost of an operation, and its number of top-level fields. */
    record Cost(long total, int rootFields) {
    }

    Cost measure(GraphQLSchema schema, Document document, String operationName, CoercedVariables variables) {
        Map<QueryVisitorFieldEnvironment, Long> costOfChildren = new HashMap<>();
        int[] rootFields = new int[1];
        QueryTraverser.newQueryTraverser()
                .schema(schema)
                .document(document)
                .operationName(operationName)
                .coercedVariables(variables != null ? variables : CoercedVariables.emptyVariables())
                .build()
                .visitPostOrder(new QueryVisitorStub() {
                    @Override
                    public void visitField(QueryVisitorFieldEnvironment env) {
                        if (env.isTypeNameIntrospectionField()) {
                            return;
                        }
                        long children = costOfChildren.getOrDefault(env, 0L);
                        long cost = add(ownCost(env), multiply(children, items(env)));
                        QueryVisitorFieldEnvironment parent = env.getParentEnvironment();
                        if (parent == null) {
                            rootFields[0]++;
                        }
                        costOfChildren.merge(parent, cost, QueryCostInstrumentation::add);
                    }
                });
        return new Cost(costOfChildren.getOrDefault(null, 0L), rootFields[0]);
    }

    void check(Cost cost) {
        if (cost.rootFields() > properties.maxRootFields()) {
            throw new AbortExecutionException("The query has " + cost.rootFields() + " top-level fields, more than "
                    + "the limit of " + properties.maxRootFields() + ". Split it into several requests.");
        }
        if (cost.total() > properties.maxQueryCost()) {
            throw new AbortExecutionException("The query is too expensive: its estimated cost is " + cost.total()
                    + ", more than the limit of " + properties.maxQueryCost() + ". Ask for smaller pages (size), "
                    + "fewer nested lists, or split it into several requests.");
        }
    }

    private long ownCost(QueryVisitorFieldEnvironment env) {
        GraphQLAppliedDirective directive = env.getFieldDefinition().getAppliedDirective(COST_DIRECTIVE);
        if (directive != null) {
            GraphQLAppliedDirectiveArgument weight = directive.getArgument("weight");
            if (weight != null && weight.getValue() instanceof Number number) {
                return Math.max(number.longValue(), 0);
            }
        }
        return isFetched(env) ? FETCH_COST : 1;
    }

    /** How many times the field's selection is resolved, per occurrence of the field. */
    private long items(QueryVisitorFieldEnvironment env) {
        if (!isList(env.getFieldDefinition())) {
            return 1;
        }
        Long own = size(env);
        if (own != null) {
            return own;
        }
        // The items of a page, e.g. items in products(size: 50) { items { ... } }
        for (QueryVisitorFieldEnvironment p = env.getParentEnvironment(); p != null; p = p.getParentEnvironment()) {
            if (isList(p.getFieldDefinition())) {
                break;
            }
            Long pageSize = size(p);
            if (pageSize != null) {
                return pageSize;
            }
        }
        return isFetched(env) ? properties.maxPageSize() : 1;
    }

    /** The field's {@code size} argument; the default page size if it has one but it isn't given. */
    private Long size(QueryVisitorFieldEnvironment env) {
        if (env.getFieldDefinition().getArgument(SIZE_ARGUMENT) == null) {
            return null;
        }
        Object value = env.getArguments().get(SIZE_ARGUMENT);
        return value instanceof Number number ? Math.max(number.longValue(), 0) : properties.defaultPageSize();
    }

    /** Whether the field has a data fetcher of its own, rather than being read from its parent. */
    private static boolean isFetched(QueryVisitorFieldEnvironment env) {
        GraphQLFieldDefinition field = env.getFieldDefinition();
        FieldCoordinates coordinates = FieldCoordinates.coordinates(env.getFieldsContainer().getName(),
                field.getName());
        DataFetcher<?> fetcher = env.getSchema().getCodeRegistry().getDataFetcher(coordinates, field);
        return !(fetcher instanceof TrivialDataFetcher);
    }

    private static boolean isList(GraphQLFieldDefinition field) {
        return GraphQLTypeUtil.isList(GraphQLTypeUtil.unwrapNonNull(field.getType()));
    }

    private static long add(long a, long b) {
        long sum = a + b;
        return sum < 0 ? Long.MAX_VALUE : sum;
    }

    private static long multiply(long a, long b) {
        try {
            return Math.multiplyExact(a, b);
        }
        catch (ArithmeticException ex) {
            return Long.MAX_VALUE;
        }
    }
}
