package com.example.dataplatform.loader;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.listener.ListenerExecutionFailedException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

/**
 * Publishes a message that failed for good (retries exhausted, or unprocessable) to the
 * dead-letter queue of the queue it came from, and waits until RabbitMQ confirms it has the
 * message there. Only then does the caller acknowledge the original, so a dead letter can't be
 * lost between the two.
 * <p>
 * The message goes straight to the dead-letter queue, through the default exchange with the
 * queue's name as routing key, so it depends only on that queue existing (which the loader
 * checks on startup), not on the dead-letter exchange and its binding. It is published with
 * {@code mandatory} and a publisher confirm. If RabbitMQ returns it as unroutable (the queue is
 * gone), refuses it, or doesn't confirm it within the timeout, {@link #publish} throws, and the
 * caller leaves the original to the queue's own dead-lettering instead.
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
    private final Duration confirmTimeout;

    /**
     * @param rabbitTemplate a template with {@code mandatory} set, on a connection factory with
     *                       correlated publisher confirms and publisher returns
     * @param confirmTimeout how long to wait for RabbitMQ to confirm a dead letter
     */
    public DeadLetterPublisher(RabbitTemplate rabbitTemplate, Duration confirmTimeout) {
        this.rabbitTemplate = rabbitTemplate;
        this.confirmTimeout = confirmTimeout;
    }

    /**
     * @param attempts how many times processing was attempted, the failed one included
     * @throws IllegalStateException if the message was not consumed from a queue, or RabbitMQ
     *                               didn't confirm the dead letter (returned, refused or no
     *                               answer within the timeout)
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
        CorrelationData correlation = new CorrelationData(UUID.randomUUID().toString());
        rabbitTemplate.send("", deadLetterQueue, message, correlation);
        awaitConfirm(correlation, properties.getMessageId(), deadLetterQueue);

        log.warn("Moved message {} from {} to {} after {} attempt(s): {}", properties.getMessageId(), queue,
                deadLetterQueue, attempts, reason);
        log.debug("Failure details for message {}", properties.getMessageId(), cause);
    }

    private void awaitConfirm(CorrelationData correlation, String messageId, String deadLetterQueue) {
        CorrelationData.Confirm confirm;
        try {
            confirm = correlation.getFuture().get(confirmTimeout.toMillis(), TimeUnit.MILLISECONDS);
        }
        catch (TimeoutException ex) {
            throw new IllegalStateException("RabbitMQ did not confirm dead letter " + messageId + " on "
                    + deadLetterQueue + " within " + confirmTimeout, ex);
        }
        catch (ExecutionException ex) {
            throw new IllegalStateException("Could not confirm dead letter " + messageId + " on " + deadLetterQueue,
                    ex.getCause());
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the confirm of dead letter " + messageId,
                    ex);
        }
        ReturnedMessage returned = correlation.getReturned();
        if (returned != null) {
            throw new IllegalStateException("RabbitMQ could not route dead letter " + messageId + " to "
                    + deadLetterQueue + " (" + returned.getReplyCode() + " " + returned.getReplyText()
                    + "): does the queue exist?");
        }
        if (!confirm.ack()) {
            throw new IllegalStateException("RabbitMQ refused dead letter " + messageId + " on " + deadLetterQueue
                    + ": " + confirm.reason());
        }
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
