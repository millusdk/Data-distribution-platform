package com.example.dataplatform.service;

/**
 * The client's request is invalid: a filter, sort, paging argument, cursor or snapshot it
 * passed. The message is shown to the client as a bad request, so it must explain what to change
 * and must not reveal internals.
 * <p>
 * Services use it for their own input checks too. Any other exception, including a plain
 * {@link IllegalArgumentException} from a library or a bug, is hidden from the client and
 * logged as an internal error; see {@link DataPlatformExceptionResolver}.
 * <p>
 * Extends {@link IllegalArgumentException}, so code that catches that keeps working.
 */
public class InvalidQueryException extends IllegalArgumentException {

    public InvalidQueryException(String message) {
        super(message);
    }
}
