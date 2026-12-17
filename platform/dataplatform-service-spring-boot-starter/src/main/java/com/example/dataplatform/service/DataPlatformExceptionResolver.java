package com.example.dataplatform.service;

import java.io.UncheckedIOException;

import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import graphql.GraphQLError;
import graphql.GraphqlErrorBuilder;
import graphql.schema.DataFetchingEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.graphql.execution.DataFetcherExceptionResolverAdapter;
import org.springframework.graphql.execution.ErrorType;

/**
 * Translates exceptions into GraphQL errors without exposing internals to (possibly external)
 * clients.
 * <p>
 * <ul>
 * <li>{@link InvalidQueryException}: reaches the client with its message, as a bad request.</li>
 * <li>{@link SearchTimeoutException}: logged as a warning; the client gets a fixed message that
 * asks it to narrow the search down.</li>
 * <li>A failure of the storage layer (an Elasticsearch error or an I/O error): logged as an
 * error; the client gets a fixed message that the data is temporarily unavailable.</li>
 * <li>Any other exception, also a plain {@link IllegalArgumentException} from a library or a
 * bug: left to Spring for GraphQL's default handling, which logs it as an error with its stack
 * trace and reports it to the client as {@code INTERNAL_ERROR} without details.</li>
 * </ul>
 */
public class DataPlatformExceptionResolver extends DataFetcherExceptionResolverAdapter {

    private static final Logger log = LoggerFactory.getLogger(DataPlatformExceptionResolver.class);

    @Override
    protected GraphQLError resolveToSingleError(Throwable ex, DataFetchingEnvironment env) {
        if (ex instanceof InvalidQueryException) {
            return error(env, ErrorType.BAD_REQUEST, ex.getMessage());
        }
        if (ex instanceof SearchTimeoutException) {
            log.warn("{} while fetching {}", ex.getMessage(), env.getExecutionStepInfo().getPath());
            return error(env, ErrorType.INTERNAL_ERROR, "The search took too long. Narrow it down with a filter "
                    + "or a more specific search text, or try again later.");
        }
        if (ex instanceof ElasticsearchException || ex instanceof UncheckedIOException) {
            log.error("Storage layer failure while fetching {}", env.getExecutionStepInfo().getPath(), ex);
            return error(env, ErrorType.INTERNAL_ERROR, "Data is temporarily unavailable");
        }
        return null; // fall back to the default handling
    }

    private static GraphQLError error(DataFetchingEnvironment env, ErrorType type, String message) {
        return GraphqlErrorBuilder.newError(env).errorType(type).message(message).build();
    }
}
