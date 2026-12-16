package com.example.dataplatform.loader;

import com.example.dataplatform.events.ChangeEvent;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageListener;

/**
 * Parses RabbitMQ messages into {@link ChangeEvent}s and hands them to the
 * {@link ChangeEventProcessor}.
 * <p>
 * The JSON body is parsed directly (no {@code __TypeId__} header needed), so internal systems
 * can publish events from any language. Exceptions propagate to the listener container,
 * which retries according to {@code spring.rabbitmq.listener.simple.retry.*} and then
 * dead-letters the message.
 */
public class ChangeEventMessageListener implements MessageListener {

    private final JsonMapper jsonMapper;
    private final ChangeEventProcessor processor;

    public ChangeEventMessageListener(JsonMapper jsonMapper, ChangeEventProcessor processor) {
        this.jsonMapper = jsonMapper;
        this.processor = processor;
    }

    @Override
    public void onMessage(Message message) {
        processor.process(parse(message));
    }

    private ChangeEvent parse(Message message) {
        try {
            return jsonMapper.readValue(message.getBody(), ChangeEvent.class);
        }
        catch (JacksonException | IllegalArgumentException | NullPointerException ex) {
            throw new UnprocessableEventException("Malformed change event: " + ex.getMessage(), ex);
        }
    }
}
