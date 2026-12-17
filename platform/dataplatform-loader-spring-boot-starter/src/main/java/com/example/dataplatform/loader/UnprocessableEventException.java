package com.example.dataplatform.loader;

/**
 * An event that can never succeed (malformed, unknown entity type, a document that doesn't fit).
 * It is sent straight to the dead-letter queue instead of being retried, also when a custom
 * {@link EntityLoader} throws it wrapped in another exception.
 */
public class UnprocessableEventException extends RuntimeException {

    public UnprocessableEventException(String message) {
        super(message);
    }

    public UnprocessableEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
