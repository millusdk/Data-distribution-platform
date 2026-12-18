package com.example.dataplatform.loader;

import java.util.Collection;
import java.util.Map;

import com.example.dataplatform.contract.ChangeEvent;
import com.example.dataplatform.contract.Topology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.core.RabbitOperations;

/**
 * Asks the loader to fetch entities from the source again: it puts a change event for each id
 * on the loader's own queue. Each is processed like any change event: the
 * current state is stored, or the document is removed when the entity no longer exists, with
 * the usual retries, dead-lettering and {@code sequential} processing.
 * <p>
 * The events go through the system's refresh exchange ({@code dp.<system>.refresh}), to which
 * only the loaders' queues are bound, not through the internal system's exchange, so no other
 * consumer sees them. Their metadata names the origin, for example
 * {@code origin=background-refresh}.
 * <p>
 * The loader checks on startup that the refresh exchange exists, but RabbitMQ can't show
 * whether it is bound to the queue. The starter therefore publishes with {@code mandatory}, and
 * {@link #logUnroutable} reports a refresh event that reached no queue.
 */
public class EntityRefresher {

    private static final Logger log = LoggerFactory.getLogger(EntityRefresher.class);

    /** Metadata key naming why the platform published a refresh event. */
    public static final String ORIGIN_KEY = "origin";

    private final RabbitOperations rabbit;
    private final JsonMapper jsonMapper;
    private final LoaderProperties properties;

    /**
     * @param rabbit publishes the events; the starter's has {@code mandatory} set and
     *               {@link #logUnroutable} as its returns callback
     */
    public EntityRefresher(RabbitOperations rabbit, JsonMapper jsonMapper, LoaderProperties properties) {
        this.rabbit = rabbit;
        this.jsonMapper = jsonMapper;
        this.properties = properties;
    }

    /**
     * Queues a refresh of each entity.
     *
     * @param origin why, recorded in the events' metadata, e.g. {@code manual}
     */
    public void refresh(Collection<String> entityIds, String origin) {
        String exchange = properties.refreshExchangeName();
        String routingKey = Topology.routingKey(properties.entityType());
        for (String entityId : entityIds) {
            ChangeEvent event = ChangeEvent.of(properties.system(), properties.entityType(), entityId)
                    .withMetadata(Map.of(ORIGIN_KEY, origin));
            var message = MessageBuilder.withBody(jsonMapper.writeValueAsBytes(event))
                    .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                    .setMessageId(event.eventId())
                    .build();
            rabbit.send(exchange, routingKey, message);
        }
        log.debug("Queued a refresh of {} {}(s) ({})", entityIds.size(), properties.entityType(), origin);
    }

    /** Returns callback: logs a refresh event RabbitMQ could not route to any queue. */
    public static void logUnroutable(ReturnedMessage returned) {
        log.warn("Refresh event {} reached no queue ({} {}): is exchange {} bound to the loader's queue with "
                + "routing key {}?", returned.getMessage().getMessageProperties().getMessageId(),
                returned.getReplyCode(), returned.getReplyText(), returned.getExchange(), returned.getRoutingKey());
    }
}
