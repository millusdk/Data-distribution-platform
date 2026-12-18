package com.example.internalsystem;

import com.example.dataplatform.contract.ChangeEvent;
import com.example.dataplatform.contract.Topology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Publishes change notifications to the data platform. Only the entity id and metadata are
 * sent; the loader fetches the data itself.
 * <p>
 * In a real system, publish from a transactional outbox (or after commit) so an event is
 * never lost or sent for a change that was rolled back.
 */
@Component
public class ChangeEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(ChangeEventPublisher.class);

    private final RabbitTemplate rabbitTemplate;
    private final JsonMapper jsonMapper;
    private final String system;

    public ChangeEventPublisher(RabbitTemplate rabbitTemplate, JsonMapper jsonMapper,
            @Value("${example.system.name}") String system) {
        this.rabbitTemplate = rabbitTemplate;
        this.jsonMapper = jsonMapper;
        this.system = system;
    }

    /** Created, changed or deleted: the same event, the loader fetches the current state. */
    public void productChanged(String id) {
        publish(ChangeEvent.of(system, "product", id));
    }

    private void publish(ChangeEvent event) {
        var message = MessageBuilder.withBody(jsonMapper.writeValueAsBytes(event))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setMessageId(event.eventId())
                .build();
        rabbitTemplate.send(Topology.exchange(system), Topology.routingKey(event.entityType()), message);
        log.info("Published change of {} {} (event {})", event.entityType(), event.entityId(),
                event.eventId());
    }
}
