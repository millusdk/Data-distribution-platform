package com.example.dataplatform.loader;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

import com.example.dataplatform.events.ChangeEvent;
import com.rabbitmq.client.Channel;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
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
 * <p>
 * While a message is handled, its {@code messageId} and, once parsed, the event's
 * {@code eventId}, {@code entityType} and {@code entityId} are in the logging MDC, so every
 * line logged meanwhile (also by the HTTP client or Elasticsearch) carries them. Structured
 * logging ({@code logging.structured.format.console}) writes them as fields.
 * <p>
 * Handling a message is one observation, {@value #OBSERVATION}: a timer tagged with system,
 * entity type and outcome ({@code stored}, {@code removed}, {@code retried},
 * {@code dead_lettered}, {@code rejected}, {@code failed}), and the root span of the event's
 * trace, under which the fetch from the source and the Elasticsearch writes appear. The trace
 * context of the publisher is deliberately not continued: each event starts a new trace in the
 * loader.
 */
public class ChangeEventMessageListener implements ChannelAwareMessageListener {

    /** Number of failed deliveries of a message so far, set by quorum queues on redelivery. */
    static final String DELIVERY_COUNT_HEADER = "x-delivery-count";

    /** MDC keys set while a message is handled. */
    public static final String MDC_MESSAGE_ID = "messageId";
    public static final String MDC_EVENT_ID = "eventId";
    public static final String MDC_ENTITY_TYPE = "entityType";
    public static final String MDC_ENTITY_ID = "entityId";

    private static final List<String> MDC_KEYS = List.of(MDC_MESSAGE_ID, MDC_EVENT_ID, MDC_ENTITY_TYPE, MDC_ENTITY_ID);

    private static final Logger log = LoggerFactory.getLogger(ChangeEventMessageListener.class);

    /**
     * Observation of handling one message: a timer (count and duration per outcome) and the root
     * span of the event's trace.
     */
    public static final String OBSERVATION = "dataplatform.loader.event";
    static final String KEY_SYSTEM = "dp.system";
    static final String KEY_ENTITY_TYPE = "dp.entity_type";
    static final String KEY_OUTCOME = "dp.outcome";
    static final String KEY_MESSAGE_ID = "messaging.message.id";
    static final String KEY_EVENT_ID = "dp.event_id";
    static final String KEY_ENTITY_ID = "dp.entity_id";
    static final String OUTCOME_RETRIED = "retried";
    static final String OUTCOME_DEAD_LETTERED = "dead_lettered";
    /** Dead-lettering failed; the message was left to the queue's own dead-lettering. */
    static final String OUTCOME_REJECTED = "rejected";
    /** The listener itself failed (e.g. the channel closed); the broker redelivers the message. */
    static final String OUTCOME_FAILED = "failed";

    private final JsonMapper jsonMapper;
    private final ChangeEventProcessor processor;
    private final LoaderProperties.Retry retry;
    private final DeadLetterPublisher deadLetters;
    private final ObservationRegistry observations;
    private final String system;
    private final String entityType;

    public ChangeEventMessageListener(JsonMapper jsonMapper, ChangeEventProcessor processor,
            LoaderProperties.Retry retry, DeadLetterPublisher deadLetters) {
        this(jsonMapper, processor, retry, deadLetters, ObservationRegistry.NOOP, "unknown", "unknown");
    }

    /**
     * @param observations where each message's observation ({@link #OBSERVATION}) is reported
     * @param system       the loader's system, a tag of the observation
     * @param entityType   the loader's entity type, a tag of the observation
     */
    public ChangeEventMessageListener(JsonMapper jsonMapper, ChangeEventProcessor processor,
            LoaderProperties.Retry retry, DeadLetterPublisher deadLetters, ObservationRegistry observations,
            String system, String entityType) {
        this.jsonMapper = jsonMapper;
        this.processor = processor;
        this.retry = retry;
        this.deadLetters = deadLetters;
        this.observations = observations;
        this.system = system;
        this.entityType = entityType;
    }

    @Override
    public void onMessage(Message message, Channel channel) throws IOException {
        String messageId = message.getMessageProperties().getMessageId();
        // A new trace per event: the trace context of the publisher, if any, is not continued
        Observation observation = Observation.createNotStarted(OBSERVATION, observations)
                .parentObservation(null)
                .contextualName("process " + entityType)
                .lowCardinalityKeyValue(KEY_SYSTEM, system)
                .lowCardinalityKeyValue(KEY_ENTITY_TYPE, entityType)
                .lowCardinalityKeyValue(KEY_OUTCOME, OUTCOME_FAILED);
        if (messageId != null) {
            observation.highCardinalityKeyValue(KEY_MESSAGE_ID, messageId);
        }
        observation.start();
        putContext(MDC_MESSAGE_ID, messageId);
        try (Observation.Scope scope = observation.openScope()) {
            observation.lowCardinalityKeyValue(KEY_OUTCOME, handle(message, channel, observation));
        }
        catch (IOException | RuntimeException ex) {
            observation.error(ex);
            throw ex;
        }
        finally {
            MDC_KEYS.forEach(MDC::remove);
            observation.stop();
        }
    }

    /** @return the outcome, for the observation */
    private String handle(Message message, Channel channel, Observation observation) throws IOException {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        long attempt = previousFailures(message) + 1;
        ChangeEventProcessor.Outcome outcome;
        try {
            ChangeEvent event = parse(message);
            putContext(MDC_EVENT_ID, event.eventId());
            putContext(MDC_ENTITY_TYPE, event.entityType());
            putContext(MDC_ENTITY_ID, event.entityId());
            observation.highCardinalityKeyValue(KEY_EVENT_ID, event.eventId());
            observation.highCardinalityKeyValue(KEY_ENTITY_ID, event.entityId());
            outcome = processor.process(event);
        }
        catch (RuntimeException ex) {
            observation.error(ex);
            if (isUnprocessable(ex) || attempt > retry.maxRetries()) {
                return deadLetter(message, channel, ex, attempt);
            }
            retryLater(message, channel, ex, attempt);
            return OUTCOME_RETRIED;
        }
        channel.basicAck(deliveryTag, false);
        return (outcome != null ? outcome : ChangeEventProcessor.Outcome.STORED).name().toLowerCase(Locale.ROOT);
    }

    private ChangeEvent parse(Message message) {
        try {
            // Unknown fields are ignored whatever the application configured, so the contract can
            // grow, and publishers that still send a changeType keep working
            return jsonMapper.readerFor(ChangeEvent.class)
                    .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(message.getBody());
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

    private String deadLetter(Message message, Channel channel, RuntimeException cause, long attempts)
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
            return OUTCOME_REJECTED;
        }
        channel.basicAck(deliveryTag, false);
        return OUTCOME_DEAD_LETTERED;
    }

    private static void putContext(String key, String value) {
        if (value != null) {
            MDC.put(key, value);
        }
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
