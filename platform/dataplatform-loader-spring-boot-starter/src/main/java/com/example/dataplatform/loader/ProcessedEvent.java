package com.example.dataplatform.loader;

import java.time.Instant;

/**
 * One message the loader handled, as recorded by a {@link ProcessedEventLog}.
 *
 * @param processedAt when handling the message ended
 * @param messageId   the RabbitMQ message id, if the publisher set one
 * @param eventId     the event's id; {@code null} if the message couldn't be parsed
 * @param entityId    the entity's id; {@code null} if the message couldn't be parsed
 * @param outcome     the same as the {@code dp.outcome} of the {@code dataplatform.loader.event}
 *                    metric: {@code stored}, {@code removed}, {@code retried},
 *                    {@code dead_lettered}, {@code rejected} or {@code failed}
 * @param origin      the {@link EntityRefresher#ORIGIN_KEY origin} of a refresh event, e.g.
 *                    {@code background-refresh}; {@code null} for a change event from the
 *                    internal system
 * @param attempt     which attempt this was, 1 for the first delivery
 * @param error       for a failed attempt, the exception's type and the first line of its message
 */
public record ProcessedEvent(
        Instant processedAt,
        String messageId,
        String eventId,
        String entityId,
        String outcome,
        String origin,
        long attempt,
        String error) {
}
