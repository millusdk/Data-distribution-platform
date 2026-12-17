package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import com.rabbitmq.client.Channel;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

/** The observation of each message: its outcome as a timer tag, and a new trace per event. */
class ChangeEventObservationTest {

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final List<Observation.Context> started = new ArrayList<>();
    private final ObservationRegistry observations = ObservationRegistry.create();
    private final ChangeEventProcessor processor = mock(ChangeEventProcessor.class,
            invocation -> invocation.getMethod().getReturnType() == ChangeEventProcessor.Outcome.class
                    ? ChangeEventProcessor.Outcome.STORED : null);
    private final DeadLetterPublisher deadLetters = mock(DeadLetterPublisher.class);
    private final ChangeEventMessageListener listener = new ChangeEventMessageListener(JsonMapper.shared(),
            processor, TestProperties.loader("system", "crm", "entity-type", "customer", "retry.max-retries", "1").retry(), deadLetters, observations,
            "crm", "customer");

    ChangeEventObservationTest() {
        observations.observationConfig().observationHandler(new DefaultMeterObservationHandler(meters));
        observations.observationConfig().observationHandler(new ObservationHandler<>() {
            @Override
            public void onStart(Observation.Context context) {
                started.add(context);
            }

            @Override
            public boolean supportsContext(Observation.Context context) {
                return true;
            }
        });
    }

    @Test
    void eachOutcomeIsCounted() throws Exception {
        when(processor.process(any())).thenReturn(ChangeEventProcessor.Outcome.STORED,
                ChangeEventProcessor.Outcome.REMOVED, ChangeEventProcessor.Outcome.STORED);
        listener.onMessage(message("{\"entityType\":\"customer\",\"entityId\":\"1\"}", 0), mock(Channel.class));
        listener.onMessage(message("{\"entityType\":\"customer\",\"entityId\":\"2\"}", 0), mock(Channel.class));
        listener.onMessage(message("{\"entityType\":\"customer\",\"entityId\":\"3\"}", 0), mock(Channel.class));
        listener.onMessage(message("not json", 0), mock(Channel.class));

        assertThat(count("stored")).isEqualTo(2);
        assertThat(count("removed")).isEqualTo(1);
        assertThat(count("dead_lettered")).isEqualTo(1);
    }

    @Test
    void aFailureIsRetriedAndThenDeadLettered() throws Exception {
        doThrow(new IllegalStateException("source down")).when(processor).process(any());

        listener.onMessage(message("{\"entityType\":\"customer\",\"entityId\":\"1\"}", 0), mock(Channel.class));
        listener.onMessage(message("{\"entityType\":\"customer\",\"entityId\":\"1\"}", 1), mock(Channel.class));

        assertThat(count("retried")).isEqualTo(1);
        assertThat(count("dead_lettered")).isEqualTo(1);
    }

    @Test
    void eachEventStartsANewTraceWithItsIds() throws Exception {
        Observation outer = Observation.start("publisher", observations);
        try (Observation.Scope scope = outer.openScope()) {
            listener.onMessage(message("{\"eventId\":\"e-1\",\"entityType\":\"customer\",\"entityId\":\"7\"}", 0),
                    mock(Channel.class));
        }
        outer.stop();

        Observation.Context event = started.stream()
                .filter(context -> ChangeEventMessageListener.OBSERVATION.equals(context.getName()))
                .findFirst().orElseThrow();
        assertThat(event.getParentObservation()).isNull();
        assertThat(event.getContextualName()).isEqualTo("process customer");
        assertThat(event.getHighCardinalityKeyValue("dp.entity_id").getValue()).isEqualTo("7");
        assertThat(event.getHighCardinalityKeyValue("dp.event_id").getValue()).isEqualTo("e-1");
        assertThat(event.getHighCardinalityKeyValue("messaging.message.id").getValue()).isEqualTo("m-1");
    }

    private long count(String outcome) {
        Timer timer = meters.find(ChangeEventMessageListener.OBSERVATION)
                .tags("dp.system", "crm", "dp.entity_type", "customer", "dp.outcome", outcome).timer();
        return timer == null ? 0 : timer.count();
    }

    private static Message message(String body, long deliveryCount) {
        MessageProperties properties = new MessageProperties();
        properties.setMessageId("m-1");
        properties.setDeliveryTag(1);
        properties.getHeaders().put(ChangeEventMessageListener.DELIVERY_COUNT_HEADER, deliveryCount);
        return new Message(body.getBytes(), properties);
    }
}
