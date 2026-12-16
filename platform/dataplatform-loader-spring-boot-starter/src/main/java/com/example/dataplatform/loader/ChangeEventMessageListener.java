package com.example.dataplatform.loader;

import java.io.IOException;

import com.example.dataplatform.events.ChangeEvent;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.listener.api.ChannelAwareMessageListener;

/**
 * Parses RabbitMQ messages into {@link ChangeEvent}s, hands them to the
 * {@link ChangeEventProcessor}, and acknowledges, retries or dead-letters each message.
 * <p>
 * The JSON body is parsed directly (no {@code __TypeId__} header needed), so internal systems
 * can publish events from any language.
 * <p>
 * The listener runs with manual acknowledgement and decides the outcome itself:
 * <ul>
 * <li>processed: the message is acknowledged;</li>
 * <li>unprocessable ({@link AmqpRejectAndDontRequeueException}, e.g. malformed): it is moved
 * to the dead-letter queue at once;</li>
 * <li>any other failure: it is rejected with {@code basic.reject} and requeue. The quorum
 * queue's delayed retry (RabbitMQ 4.3) holds it for a growing delay before it is delivered
 * again. Only {@code basic.reject}, not {@code basic.nack}, counts as a failed delivery;</li>
 * <li>a failure on the last allowed attempt: it is moved to the dead-letter queue, with the
 * error in its headers.</li>
 * </ul>
 * The queue's delivery limit dead-letters the message as well (without the error headers) if
 * the loader stops without answering, e.g. when it crashes on the last attempt.
 */
public class ChangeEventMessageListener implements ChannelAwareMessageListener {

    /** Number of failed deliveries of a message so far, set by quorum queues on redelivery. */
    static final String DELIVERY_COUNT_HEADER = "x-delivery-count";

    private static final Logger log = LoggerFactory.getLogger(ChangeEventMessageListener.class);

    private final JsonMapper jsonMapper;
    private final ChangeEventProcessor processor;
    private final LoaderProperties.Retry retry;
    private final DeadLetterPublisher deadLetters;

    public ChangeEventMessageListener(JsonMapper jsonMapper, ChangeEventProcessor processor,
            LoaderProperties.Retry retry, DeadLetterPublisher deadLetters) {
        this.jsonMapper = jsonMapper;
        this.processor = processor;
        this.retry = retry;
        this.deadLetters = deadLetters;
    }

    @Override
    public void onMessage(Message message, Channel channel) throws IOException {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        long attempt = previousFailures(message) + 1;
        try {
            processor.process(parse(message));
        }
        catch (RuntimeException ex) {
            if (isUnprocessable(ex) || attempt > retry.maxRetries()) {
                deadLetter(message, channel, ex, attempt);
            }
            else {
                retryLater(message, channel, ex, attempt);
            }
            return;
        }
        channel.basicAck(deliveryTag, false);
    }

    private ChangeEvent parse(Message message) {
        try {
            return jsonMapper.readValue(message.getBody(), ChangeEvent.class);
        }
        catch (JacksonException | IllegalArgumentException | NullPointerException ex) {
            throw new UnprocessableEventException("Malformed change event: " + ex.getMessage(), ex);
        }
    }

    private void retryLater(Message message, Channel channel, RuntimeException cause, long attempt)
            throws IOException {
        MessageProperties properties = message.getMessageProperties();
        log.warn("Attempt {} of {} failed for message {} on {}, retrying in {}: {}", attempt,
                retry.maxRetries() + 1, properties.getMessageId(), properties.getConsumerQueue(),
                retry.delayBefore(attempt), DeadLetterPublisher.describe(cause));
        log.debug("Failure details for message {}", properties.getMessageId(), cause);
        channel.basicReject(properties.getDeliveryTag(), true);
    }

    private void deadLetter(Message message, Channel channel, RuntimeException cause, long attempts)
            throws IOException {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        try {
            deadLetters.publish(message, cause, attempts);
        }
        catch (RuntimeException publishFailure) {
            // Let the broker dead-letter it through the queue's dead-letter exchange instead
            // (without the x-dp-* headers), so the message is not lost
            log.error("Could not publish message {} to its dead-letter queue ({}); rejecting it instead",
                    message.getMessageProperties().getMessageId(), DeadLetterPublisher.describe(cause),
                    publishFailure);
            channel.basicReject(deliveryTag, false);
            return;
        }
        channel.basicAck(deliveryTag, false);
    }

    /** Failed deliveries so far: 0 on the first delivery. */
    static long previousFailures(Message message) {
        Object count = message.getMessageProperties().getHeaders().get(DELIVERY_COUNT_HEADER);
        return count instanceof Number number ? Math.max(number.longValue(), 0) : 0;
    }

    private static boolean isUnprocessable(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof AmqpRejectAndDontRequeueException) {
                return true;
            }
        }
        return false;
    }
}
