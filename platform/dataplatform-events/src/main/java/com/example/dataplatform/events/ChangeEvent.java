package com.example.dataplatform.events;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Notification published by an internal system when one of its entities changes.
 * <p>
 * The event is a "thin" notification: it carries only the id of the changed entity and some
 * metadata, never the data itself. The loader always fetches the current state from the
 * internal system, which makes processing idempotent and tolerant of duplicates and
 * out-of-order delivery.
 * <p>
 * JSON form (as published on RabbitMQ):
 * <pre>{@code
 * {
 *   "eventId": "6f1c...",
 *   "sourceSystem": "example",
 *   "entityType": "product",
 *   "entityId": "42",
 *   "changeType": "UPSERT",
 *   "occurredAt": "2026-12-16T10:15:30Z",
 *   "metadata": { "changedBy": "batch-job" }
 * }
 * }</pre>
 *
 * @param eventId      unique id of this event, useful for tracing and de-duplication
 * @param sourceSystem logical name of the internal system, e.g. {@code example}
 * @param entityType   type of entity within that system, e.g. {@code product}
 * @param entityId     id of the changed entity in the internal system
 * @param changeType   whether the entity was upserted or deleted
 * @param occurredAt   when the change happened in the internal system
 * @param metadata     free-form extra information (never required for processing)
 */
public record ChangeEvent(
        String eventId,
        String sourceSystem,
        String entityType,
        String entityId,
        ChangeType changeType,
        Instant occurredAt,
        Map<String, String> metadata) {

    public ChangeEvent {
        Objects.requireNonNull(entityType, "entityType is required");
        Objects.requireNonNull(entityId, "entityId is required");
        eventId = eventId != null ? eventId : UUID.randomUUID().toString();
        changeType = changeType != null ? changeType : ChangeType.UPSERT;
        occurredAt = occurredAt != null ? occurredAt : Instant.now();
        metadata = metadata != null ? Map.copyOf(metadata) : Map.of();
    }

    public static ChangeEvent upsert(String sourceSystem, String entityType, String entityId) {
        return new ChangeEvent(null, sourceSystem, entityType, entityId, ChangeType.UPSERT, null, null);
    }

    public static ChangeEvent delete(String sourceSystem, String entityType, String entityId) {
        return new ChangeEvent(null, sourceSystem, entityType, entityId, ChangeType.DELETE, null, null);
    }

    public ChangeEvent withMetadata(Map<String, String> extra) {
        return new ChangeEvent(eventId, sourceSystem, entityType, entityId, changeType, occurredAt, extra);
    }
}
