package com.example.dataplatform.loader;

import org.springframework.amqp.AmqpRejectAndDontRequeueException;

/**
 * An event that can never succeed (malformed, unknown entity type). It is sent straight to
 * the dead-letter queue instead of being retried.
 */
public class UnprocessableEventException extends AmqpRejectAndDontRequeueException {

    public UnprocessableEventException(String message) {
        super(message);
    }

    public UnprocessableEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
