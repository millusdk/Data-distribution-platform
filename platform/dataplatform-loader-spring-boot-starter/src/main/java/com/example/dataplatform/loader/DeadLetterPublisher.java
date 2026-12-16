package com.example.dataplatform.loader;

import java.time.Instant;

import com.example.dataplatform.events.Topology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.listener.ListenerExecutionFailedException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

/**
 * Publishes a message that failed for good (retries exhausted, or unprocessable) to the
 * dead-letter queue of the queue it came from. The caller acknowledges the original.
 * <p>
 * The reason is logged as a single line and stored in message headers, so whoever inspects
 * the DLQ can see why each message is there:
 * <ul>
 * <li>{@code x-dp-error}: exception type and message</li>
 * <li>{@code x-dp-attempts}: how many times processing was attempted</li>
 * <li>{@code x-dp-original-queue}: queue the message was consumed from</li>
 * <li>{@code x-dp-failed-at}: when it was dead-lettered</li>
 * </ul>
 * Full stack traces are logged at DEBUG.
 */
public class DeadLetterPublisher {

    private static final Logger log = LoggerFactory.getLogger(DeadLetterPublisher.class);

    private final RabbitTemplate rabbitTemplate;
    private final String system;

    public DeadLetterPublisher(RabbitTemplate rabbitTemplate, String system) {
        this.rabbitTemplate = rabbitTemplate;
        this.system = system;
    }

    /**
     * @param attempts how many times processing was attempted, the failed one included
     * @throws IllegalStateException if the message was not consumed from a queue
     */
    public void publish(Message message, Throwable cause, long attempts) {
        MessageProperties properties = message.getMessageProperties();
        String queue = properties.getConsumerQueue();
        if (queue == null) {
            throw new IllegalStateException("Message " + properties.getMessageId() + " has no consumer queue");
        }
        String deadLetterQueue = queue + ".dlq";
        String reason = describe(cause);

        properties.setHeader("x-dp-error", reason);
        properties.setHeader("x-dp-attempts", attempts);
        properties.setHeader("x-dp-original-queue", queue);
        properties.setHeader("x-dp-failed-at", Instant.now().toString());
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        rabbitTemplate.send(Topology.deadLetterExchange(system), deadLetterQueue, message);

        log.warn("Moved message {} from {} to {} after {} attempt(s): {}", properties.getMessageId(), queue,
                deadLetterQueue, attempts, reason);
        log.debug("Failure details for message {}", properties.getMessageId(), cause);
    }

    /** Describes the most relevant exception, skipping the listener container's wrappers. */
    static String describe(Throwable cause) {
        Throwable relevant = cause;
        while (relevant != null && (relevant instanceof ListenerExecutionFailedException
                || (relevant.getClass() == AmqpRejectAndDontRequeueException.class && relevant.getCause() != null))) {
            relevant = relevant.getCause();
        }
        if (relevant == null) {
            relevant = cause;
        }
        String message = String.valueOf(relevant.getMessage()).lines().findFirst().orElse("").strip();
        return relevant.getClass().getSimpleName() + ": " + message;
    }
}
