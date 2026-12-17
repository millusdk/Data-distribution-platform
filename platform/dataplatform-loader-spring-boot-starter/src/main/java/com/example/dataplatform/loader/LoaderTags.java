package com.example.dataplatform.loader;

/**
 * Names of the tags (key values) on the loader's metrics and traces, so dashboards and code use
 * the same ones.
 */
public final class LoaderTags {

    /** The internal system, e.g. {@code crm}. */
    public static final String SYSTEM = "dp.system";

    /** The entity type, e.g. {@code customer}. */
    public static final String ENTITY_TYPE = "dp.entity_type";

    /** What an event or a refresh run came to, e.g. {@code stored} or {@code busy}. */
    public static final String OUTCOME = "dp.outcome";

    /** The RabbitMQ message id, OpenTelemetry's name for it; on traces only. */
    public static final String MESSAGE_ID = "messaging.message.id";

    /** The event's id; on traces only. */
    public static final String EVENT_ID = "dp.event_id";

    /** The entity's id; on traces only. */
    public static final String ENTITY_ID = "dp.entity_id";

    /** How many refreshes a run queued; on traces only. */
    public static final String QUEUED = "dp.queued";

    private LoaderTags() {
    }
}
