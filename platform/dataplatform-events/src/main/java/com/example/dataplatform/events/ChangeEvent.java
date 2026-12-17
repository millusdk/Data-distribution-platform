package com.example.dataplatform.events;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Notification published by an internal system when one of its entities is created, changed or
 * deleted. All three are the same event: it says which entity to look at, not what happened to it.
 * <p>
 * The event is a "thin" notification: it carries only the id of the changed entity and some
 * metadata, never the data itself. The loader always fetches the current state from the
 * internal system, which makes processing idempotent and tolerant of duplicates and
 * out-of-order delivery.
 * <p>
 * Loaders ignore fields they don't know, so fields can be added to the contract without
 * breaking older loaders, and publishers that send more (such as a {@code changeType}, which
 * earlier versions had) keep working.
 * <p>
 * JSON form (as published on RabbitMQ):
 * <pre>{@code
 * {
 *   "eventId": "6f1c...",
 *   "sourceSystem": "example",
 *   "entityType": "product",
 *   "entityId": "42",
 *   "occurredAt": "2026-12-16T10:15:30Z",
 *   "metadata": { "changedBy": "batch-job" }
 * }
 * }</pre>
 *
 * @param eventId      unique id of this event, useful for tracing and de-duplication
 * @param sourceSystem logical name of the internal system, e.g. {@code example}
 * @param entityType   type of entity within that system, e.g. {@code product}
 * @param entityId     id of the changed entity in the internal system
 * @param occurredAt   when the change happened in the internal system
 * @param metadata     free-form extra information (never required for processing)
 */
public record ChangeEvent(
        String eventId,
        String sourceSystem,
        String entityType,
        String entityId,
        Instant occurredAt,
        Map<String, String> metadata) {

    public ChangeEvent {
        Objects.requireNonNull(entityType, "entityType is required");
        Objects.requireNonNull(entityId, "entityId is required");
        eventId = eventId != null ? eventId : UUID.randomUUID().toString();
        occurredAt = occurredAt != null ? occurredAt : Instant.now();
        metadata = metadata != null ? Map.copyOf(metadata) : Map.of();
    }

    /** An event for the entity, with a new event id and the current time. */
    public static ChangeEvent of(String sourceSystem, String entityType, String entityId) {
        return new ChangeEvent(null, sourceSystem, entityType, entityId, null, null);
    }

    public ChangeEvent withMetadata(Map<String, String> extra) {
        return new ChangeEvent(eventId, sourceSystem, entityType, entityId, occurredAt, extra);
    }
}
