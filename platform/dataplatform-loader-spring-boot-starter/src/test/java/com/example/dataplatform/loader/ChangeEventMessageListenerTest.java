package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.micrometer.observation.ObservationRegistry;

import com.example.dataplatform.contract.ChangeEvent;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

class ChangeEventMessageListenerTest {

    private static final long TAG = 42;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final ChangeEventProcessor processor = mock(ChangeEventProcessor.class,
            invocation -> invocation.getMethod().getReturnType() == ChangeEventProcessor.Outcome.class
                    ? ChangeEventProcessor.Outcome.STORED : null);
    private final DeadLetterPublisher deadLetters = mock(DeadLetterPublisher.class);
    private final Channel channel = mock(Channel.class);
    private final List<ProcessedEvent> recorded = new ArrayList<>();
    private final ChangeEventMessageListener listener = new ChangeEventMessageListener(jsonMapper, processor,
            TestProperties.loader("system", "crm", "entity-type", "customer"), deadLetters, ObservationRegistry.NOOP,
            recorded::add);

    @Test
    void processedMessageIsAcknowledged() throws Exception {
        listener.onMessage(event(null), channel);

        verify(processor).process(any(ChangeEvent.class));
        verify(channel).basicAck(TAG, false);
        verify(channel, never()).basicReject(anyLong(), anyBoolean());
        verifyNoInteractions(deadLetters);
    }

    @Test
    void fieldsTheContractDoesNotHaveAreIgnored() throws Exception {
        // As sent by publishers written against earlier versions, or newer ones
        listener.onMessage(message("{\"entityType\":\"item\",\"entityId\":\"1\",\"changeType\":\"DELETE\","
                + "\"schemaVersion\":2}", null), channel);

        verify(processor).process(any(ChangeEvent.class));
        verify(channel).basicAck(TAG, false);
        verifyNoInteractions(deadLetters);
    }

    @Test
    void transientFailureIsRejectedForDelayedRetry() throws Exception {
        doThrow(new IllegalStateException("source down")).when(processor).process(any());

        listener.onMessage(event(null), channel);

        // basic.reject (not basic.nack): only a reject counts as a failed delivery in RabbitMQ 4.3
        verify(channel).basicReject(TAG, true);
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
        verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
        verifyNoInteractions(deadLetters);
    }

    @Test
    void failureOfLastRetryIsDeadLettered() throws Exception {
        var failure = new IllegalStateException("source down");
        doThrow(failure).when(processor).process(any());
        Message message = event(5L); // 5 failed deliveries so far: this is the 6th and last attempt

        listener.onMessage(message, channel);

        verify(deadLetters).publish(same(message), same(failure), eq(6L));
        verify(channel).basicAck(TAG, false);
        verify(channel, never()).basicReject(anyLong(), anyBoolean());
    }

    @Test
    void failureBeforeLastRetryIsRetried() throws Exception {
        doThrow(new IllegalStateException("source down")).when(processor).process(any());

        listener.onMessage(event(4L), channel);

        verify(channel).basicReject(TAG, true);
        verifyNoInteractions(deadLetters);
    }

    @Test
    void unprocessableEventIsDeadLetteredAtOnce() throws Exception {
        var failure = new UnprocessableEventException("Elasticsearch rejected the document");
        doThrow(failure).when(processor).process(any());
        Message message = event(null);

        listener.onMessage(message, channel);

        verify(deadLetters).publish(same(message), same(failure), eq(1L));
        verify(channel).basicAck(TAG, false);
    }

    @Test
    void anUnprocessableEventWrappedByACustomLoaderIsDeadLetteredAtOnce() throws Exception {
        var failure = new IllegalStateException("fetch failed",
                new UnprocessableEventException("the source returned no product"));
        doThrow(failure).when(processor).process(any());
        Message message = event(null);

        listener.onMessage(message, channel);

        verify(deadLetters).publish(same(message), same(failure), eq(1L));
        verify(channel).basicAck(TAG, false);
    }

    @Test
    void malformedEventIsDeadLetteredAtOnce() throws Exception {
        Message message = message("{\"entityType\":\"item\"}", null); // no entityId

        listener.onMessage(message, channel);

        verify(deadLetters).publish(same(message), any(UnprocessableEventException.class), eq(1L));
        verify(channel).basicAck(TAG, false);
        verifyNoInteractions(processor);
    }

    @Test
    void messageIsLeftToTheBrokerWhenDeadLetterPublishingFails() throws Exception {
        doThrow(new UnprocessableEventException("bad")).when(processor).process(any());
        doThrow(new IllegalStateException("broker down")).when(deadLetters).publish(any(), any(), anyLong());

        listener.onMessage(event(null), channel);

        // The queue's dead-letter exchange takes over
        verify(channel).basicReject(TAG, false);
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
    }

    @Test
    void theEventIsInTheLoggingContextWhileItIsProcessed() throws Exception {
        Map<String, String> seen = new HashMap<>();
        doAnswer(invocation -> {
            seen.putAll(MDC.getCopyOfContextMap());
            throw new IllegalStateException("source down");
        }).when(processor).process(any());
        Message message = message("{\"eventId\":\"e-7\",\"entityType\":\"item\",\"entityId\":\"42\"}", null);
        message.getMessageProperties().setMessageId("m-1");

        listener.onMessage(message, channel);

        assertThat(seen).containsEntry("messageId", "m-1").containsEntry("eventId", "e-7")
                .containsEntry("entityType", "item").containsEntry("entityId", "42");
        assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
    }

    @Test
    void aMalformedMessageHasItsMessageIdInTheLoggingContext() throws Exception {
        Map<String, String> seen = new HashMap<>();
        doAnswer(invocation -> {
            seen.putAll(MDC.getCopyOfContextMap());
            return null;
        }).when(deadLetters).publish(any(), any(), anyLong());
        Message message = message("not json", null);
        message.getMessageProperties().setMessageId("m-2");

        listener.onMessage(message, channel);

        assertThat(seen).containsOnly(Map.entry("messageId", "m-2"));
        assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
    }

    @Test
    void aProcessedEventIsRecordedWithItsOutcome() throws Exception {
        Message message = message("{\"eventId\":\"e-1\",\"entityType\":\"item\",\"entityId\":\"7\","
                + "\"metadata\":{\"origin\":\"manual\"}}", null);
        message.getMessageProperties().setMessageId("m-1");

        listener.onMessage(message, channel);

        assertThat(recorded).singleElement().satisfies(event -> {
            assertThat(event.messageId()).isEqualTo("m-1");
            assertThat(event.eventId()).isEqualTo("e-1");
            assertThat(event.entityId()).isEqualTo("7");
            assertThat(event.outcome()).isEqualTo("stored");
            assertThat(event.origin()).isEqualTo("manual");
            assertThat(event.attempt()).isEqualTo(1);
            assertThat(event.error()).isNull();
            assertThat(event.processedAt()).isNotNull();
        });
    }

    @Test
    void aRetriedEventIsRecordedWithItsAttemptAndError() throws Exception {
        doThrow(new IllegalStateException("source down\nmore detail")).when(processor).process(any());

        listener.onMessage(event(2L), channel);

        assertThat(recorded).singleElement().satisfies(event -> {
            assertThat(event.outcome()).isEqualTo("retried");
            assertThat(event.attempt()).isEqualTo(3);
            assertThat(event.error()).isEqualTo("IllegalStateException: source down");
            assertThat(event.origin()).isNull();
        });
    }

    @Test
    void aMalformedMessageIsRecordedWithoutEventIds() throws Exception {
        Message message = message("not json", null);
        message.getMessageProperties().setMessageId("m-3");

        listener.onMessage(message, channel);

        assertThat(recorded).singleElement().satisfies(event -> {
            assertThat(event.messageId()).isEqualTo("m-3");
            assertThat(event.eventId()).isNull();
            assertThat(event.entityId()).isNull();
            assertThat(event.outcome()).isEqualTo("dead_lettered");
            assertThat(event.error()).startsWith("UnprocessableEventException: Malformed change event");
        });
    }

    @Test
    void aFailureOfTheListenerItselfIsRecordedToo() throws Exception {
        doThrow(new IOException("channel closed")).when(channel).basicAck(anyLong(), anyBoolean());

        assertThatThrownBy(() -> listener.onMessage(event(null), channel)).isInstanceOf(IOException.class);

        assertThat(recorded).singleElement().satisfies(event -> {
            assertThat(event.outcome()).isEqualTo("failed");
            assertThat(event.error()).isEqualTo("IOException: channel closed");
        });
    }

    @Test
    void aFailingEventLogDoesNotAffectProcessing() throws Exception {
        ChangeEventMessageListener withBrokenLog = new ChangeEventMessageListener(jsonMapper, processor,
                TestProperties.loader("system", "crm", "entity-type", "customer"), deadLetters, ObservationRegistry.NOOP,
                event -> {
                    throw new IllegalStateException("log broken");
                });

        withBrokenLog.onMessage(event(null), channel);

        verify(channel).basicAck(TAG, false);
    }

    @Test
    void previousFailuresComeFromTheDeliveryCountHeader() {
        assertThat(ChangeEventMessageListener.previousFailures(event(null))).isZero();
        assertThat(ChangeEventMessageListener.previousFailures(event(3L))).isEqualTo(3);
        Message intHeader = event(null);
        intHeader.getMessageProperties().setHeader("x-delivery-count", 2);
        assertThat(ChangeEventMessageListener.previousFailures(intHeader)).isEqualTo(2);
    }

    private static Message event(Long deliveryCount) {
        return message("{\"sourceSystem\":\"demo\",\"entityType\":\"item\",\"entityId\":\"1\"}", deliveryCount);
    }

    private static Message message(String body, Long deliveryCount) {
        MessageProperties properties = new MessageProperties();
        properties.setDeliveryTag(TAG);
        properties.setConsumerQueue("dp.demo.item");
        if (deliveryCount != null) {
            properties.setHeader("x-delivery-count", deliveryCount);
        }
        return new Message(body.getBytes(), properties);
    }
}
