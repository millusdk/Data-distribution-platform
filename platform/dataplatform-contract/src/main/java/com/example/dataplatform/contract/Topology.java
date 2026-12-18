package com.example.dataplatform.contract;

import java.util.regex.Pattern;

/**
 * Naming conventions for the RabbitMQ topology and the Elasticsearch indexes, shared by
 * publishers, loaders and services so all sides agree on where events and documents go.
 *
 * <pre>
 *   exchange (topic)  dp.&lt;system&gt;.changes          routing key = &lt;entityType&gt;
 *     └─ queue        dp.&lt;system&gt;.&lt;entityType&gt;     consumed by the system's loader
 *   refreshes         dp.&lt;system&gt;.refresh (direct) routing key = &lt;entityType&gt;
 *     └─ queue        dp.&lt;system&gt;.&lt;entityType&gt;     the same queue
 *   dead letters      dp.&lt;system&gt;.dlx (direct)
 *     └─ queue        dp.&lt;system&gt;.&lt;entityType&gt;.dlq
 *
 *   index (alias)     dp-&lt;system&gt;-&lt;entityType&gt;     the loader writes, the service reads
 *   data stream       dp.&lt;system&gt;.loader-events     what the system's loaders processed lately
 * </pre>
 *
 * System and entity type names must already be in this form (lowercase letters, digits,
 * {@code -} and {@code _}); anything else is rejected, not converted.
 */
public final class Topology {

    private static final Pattern VALID_NAME = Pattern.compile("[a-z0-9][a-z0-9_-]*");

    private Topology() {
    }

    public static String exchange(String system) {
        return "dp." + name(system) + ".changes";
    }

    public static String routingKey(String entityType) {
        return name(entityType);
    }

    public static String queue(String system, String entityType) {
        return "dp." + name(system) + "." + name(entityType);
    }

    /**
     * The exchange refresh events are published to, e.g. {@code dp.crm.refresh}: a direct
     * exchange bound to each of the system's loader queues with {@link #routingKey}. Unlike
     * {@link #exchange}, nothing but the loaders' queues is bound to it, so other consumers of
     * the system's changes never see refreshes. A system of its own also lets RabbitMQ
     * permissions limit who may queue refreshes for which system.
     */
    public static String refreshExchange(String system) {
        return "dp." + name(system) + ".refresh";
    }

    public static String deadLetterExchange(String system) {
        return "dp." + name(system) + ".dlx";
    }

    public static String deadLetterQueue(String system, String entityType) {
        return deadLetterQueue(queue(system, entityType));
    }

    /** The dead-letter queue of {@code queue}, e.g. {@code dp.crm.customer.dlq}. */
    public static String deadLetterQueue(String queue) {
        return queue + ".dlq";
    }

    /** Default Elasticsearch index (alias) name for an entity type. */
    public static String index(String system, String entityType) {
        return "dp-" + name(system) + "-" + name(entityType);
    }

    /**
     * The Elasticsearch data stream where a system's loaders record the events they processed,
     * e.g. {@code dp.crm.loader-events}. One per system, so access can be granted per system.
     * The dots keep it apart from every {@link #index} name, which names can't contain.
     */
    public static String loaderEvents(String system) {
        return "dp." + name(system) + ".loader-events";
    }

    private static String name(String value) {
        if (value == null) {
            throw new IllegalArgumentException("Name must not be null");
        }
        // Checked, not converted: a name is used as written elsewhere too (e.g. the entityType of
        // an event), so "Product" here and "product" there must not quietly meet
        if (!VALID_NAME.matcher(value).matches()) {
            throw new IllegalArgumentException(
                    "Invalid name '" + value + "': use lowercase letters, digits, '-' and '_', starting with a "
                    + "letter or digit");
        }
        return value;
    }
}
