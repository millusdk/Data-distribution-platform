package com.example.dataplatform.loader;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

import com.example.dataplatform.contract.ChangeEvent;
import com.rabbitmq.client.Channel;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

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
 * <li>unprocessable ({@link UnprocessableEventException}, e.g. malformed): it is moved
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
 * <p>
 * Once handled, every message is recorded in the {@link ProcessedEventLog}, with the same
 * outcome.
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
    static final String OUTCOME_RETRIED = "retried";
    static final String OUTCOME_DEAD_LETTERED = "dead_lettered";
    /** Dead-lettering failed; the message was left to the queue's own dead-lettering. */
    static final String OUTCOME_REJECTED = "rejected";
    /** The listener itself failed (e.g. the channel closed); the broker redelivers the message. */
    static final String OUTCOME_FAILED = "failed";

    private final JsonMapper jsonMapper;
    private final ChangeEventProcessor processor;
    private final LoaderProperties properties;
    private final DeadLetterPublisher deadLetters;
    private final ObservationRegistry observations;
    private final ProcessedEventLog eventLog;

    /**
     * @param observations where each message's observation ({@link #OBSERVATION}) is reported
     * @param eventLog     where each handled message is recorded
     */
    public ChangeEventMessageListener(JsonMapper jsonMapper, ChangeEventProcessor processor,
            LoaderProperties properties, DeadLetterPublisher deadLetters, ObservationRegistry observations,
            ProcessedEventLog eventLog) {
        this.jsonMapper = jsonMapper;
        this.processor = processor;
        this.properties = properties;
        this.deadLetters = deadLetters;
        this.observations = observations;
        this.eventLog = eventLog;
    }

    @Override
    public void onMessage(Message message, Channel channel) throws IOException {
        String messageId = message.getMessageProperties().getMessageId();
        // A new trace per event: the trace context of the publisher, if any, is not continued
        Observation observation = LoaderObservations.newTrace(OBSERVATION, "process " + properties.entityType(),
                properties, observations)
                .lowCardinalityKeyValue(LoaderTags.OUTCOME, OUTCOME_FAILED);
        if (messageId != null) {
            observation.highCardinalityKeyValue(LoaderTags.MESSAGE_ID, messageId);
        }
        observation.start();
        putContext(MDC_MESSAGE_ID, messageId);
        Handling handling = new Handling(previousFailures(message) + 1);
        String outcome = OUTCOME_FAILED;
        try (Observation.Scope scope = observation.openScope()) {
            outcome = handle(message, channel, observation, handling);
            observation.lowCardinalityKeyValue(LoaderTags.OUTCOME, outcome);
        }
        catch (IOException | RuntimeException ex) {
            observation.error(ex);
            handling.error = ex;
            throw ex;
        }
        finally {
            MDC_KEYS.forEach(MDC::remove);
            observation.stop();
            record(messageId, handling, outcome);
        }
    }

    /** What is known about a message while it is handled, for the {@link ProcessedEventLog}. */
    private static final class Handling {

        final long attempt;
        ChangeEvent event;
        Exception error;

        Handling(long attempt) {
            this.attempt = attempt;
        }
    }

    private void record(String messageId, Handling handling, String outcome) {
        ChangeEvent event = handling.event;
        try {
            eventLog.record(new ProcessedEvent(Instant.now(), messageId,
                    event != null ? event.eventId() : null,
                    event != null ? event.entityId() : null,
                    outcome,
                    event != null ? event.metadata().get(EntityRefresher.ORIGIN_KEY) : null,
                    handling.attempt,
                    handling.error != null ? DeadLetterPublisher.describe(handling.error) : null));
        }
        catch (RuntimeException ex) {
            // Recording must never affect processing
            log.debug("Could not record message {}", messageId, ex);
        }
    }

    /** @return the outcome, for the observation */
    private String handle(Message message, Channel channel, Observation observation, Handling handling)
            throws IOException {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        long attempt = handling.attempt;
        ChangeEventProcessor.Outcome outcome;
        try {
            ChangeEvent event = parse(message);
            handling.event = event;
            putContext(MDC_EVENT_ID, event.eventId());
            putContext(MDC_ENTITY_TYPE, event.entityType());
            putContext(MDC_ENTITY_ID, event.entityId());
            observation.highCardinalityKeyValue(LoaderTags.EVENT_ID, event.eventId());
            observation.highCardinalityKeyValue(LoaderTags.ENTITY_ID, event.entityId());
            outcome = processor.process(event);
        }
        catch (RuntimeException ex) {
            observation.error(ex);
            handling.error = ex;
            if (isUnprocessable(ex) || attempt > properties.retry().maxRetries()) {
                return deadLetter(message, channel, ex, attempt);
            }
            retryLater(message, channel, ex, attempt);
            return OUTCOME_RETRIED;
        }
        channel.basicAck(deliveryTag, false);
        return outcome.name().toLowerCase(Locale.ROOT);
    }

    private ChangeEvent parse(Message message) {
        try {
            // Unknown fields are ignored whatever the application configured, so the contract can
            // grow without breaking publishers or loaders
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
        MessageProperties messageProperties = message.getMessageProperties();
        LoaderProperties.Retry retry = properties.retry();
        log.warn("Attempt {} of {} failed for message {} on {}, retrying in {}: {}", attempt,
                retry.maxRetries() + 1, messageProperties.getMessageId(), messageProperties.getConsumerQueue(),
                retry.delayBefore(attempt), DeadLetterPublisher.describe(cause));
        log.debug("Failure details for message {}", messageProperties.getMessageId(), cause);
        channel.basicReject(messageProperties.getDeliveryTag(), true);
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
            if (t instanceof UnprocessableEventException) {
                return true;
            }
        }
        return false;
    }
}
