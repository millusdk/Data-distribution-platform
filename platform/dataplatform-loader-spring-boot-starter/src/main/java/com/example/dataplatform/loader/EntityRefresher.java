package com.example.dataplatform.loader;

import java.util.Collection;
import java.util.Map;

import com.example.dataplatform.events.ChangeEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitOperations;

/**
 * Asks the loader to fetch entities from the source again: it puts an {@code UPSERT} change
 * event for each id on the loader's own queue. Each is processed like any change event: the
 * current state is stored, or the document is removed when the entity no longer exists, with
 * the usual retries, dead-lettering and {@code sequential} processing.
 * <p>
 * The events go straight to the loader's queue (through the default exchange), not to the
 * internal system's exchange, so no other consumer sees them. Their metadata names the
 * origin, for example {@code origin=background-refresh}.
 */
public class EntityRefresher {

    private static final Logger log = LoggerFactory.getLogger(EntityRefresher.class);

    /** Metadata key naming why the platform published a refresh event. */
    public static final String ORIGIN = "origin";

    private final RabbitOperations rabbit;
    private final JsonMapper jsonMapper;
    private final LoaderProperties properties;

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
        for (String entityId : entityIds) {
            ChangeEvent event = ChangeEvent.upsert(properties.system(), properties.entityType(), entityId)
                    .withMetadata(Map.of(ORIGIN, origin));
            var message = MessageBuilder.withBody(jsonMapper.writeValueAsBytes(event))
                    .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                    .setMessageId(event.eventId())
                    .build();
            rabbit.send("", properties.queueName(), message);
        }
        log.debug("Queued a refresh of {} {}(s) ({})", entityIds.size(), properties.entityType(), origin);
    }
}
