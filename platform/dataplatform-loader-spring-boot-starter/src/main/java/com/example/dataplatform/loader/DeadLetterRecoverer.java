package com.example.dataplatform.loader;

import java.time.Instant;

import com.example.dataplatform.events.Topology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.amqp.listener.ListenerExecutionFailedException;

/**
 * Moves a message that failed for good (retries exhausted, or unprocessable) to the
 * dead-letter queue of the queue it came from, and acknowledges the original.
 * <p>
 * The reason is logged as a single line and stored in message headers, so whoever inspects
 * the DLQ can see why each message is there:
 * <ul>
 * <li>{@code x-dp-error}: exception type and message</li>
 * <li>{@code x-dp-original-queue}: queue the message was consumed from</li>
 * <li>{@code x-dp-failed-at}: when it was dead-lettered</li>
 * </ul>
 * Full stack traces are logged at DEBUG.
 */
public class DeadLetterRecoverer implements MessageRecoverer {

    private static final Logger log = LoggerFactory.getLogger(DeadLetterRecoverer.class);

    private final RabbitTemplate rabbitTemplate;
    private final String system;

    public DeadLetterRecoverer(RabbitTemplate rabbitTemplate, String system) {
        this.rabbitTemplate = rabbitTemplate;
        this.system = system;
    }

    @Override
    public void recover(Message message, Throwable cause) {
        MessageProperties properties = message.getMessageProperties();
        String queue = properties.getConsumerQueue();
        if (queue == null) {
            // Not consumed through a listener container: let the broker dead-letter it
            throw new AmqpRejectAndDontRequeueException("Message could not be processed", cause);
        }
        String deadLetterQueue = queue + ".dlq";
        String reason = describe(cause);

        properties.setHeader("x-dp-error", reason);
        properties.setHeader("x-dp-original-queue", queue);
        properties.setHeader("x-dp-failed-at", Instant.now().toString());
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        rabbitTemplate.send(Topology.deadLetterExchange(system), deadLetterQueue, message);

        log.warn("Moved message {} from {} to {}: {}", properties.getMessageId(), queue, deadLetterQueue, reason);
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
