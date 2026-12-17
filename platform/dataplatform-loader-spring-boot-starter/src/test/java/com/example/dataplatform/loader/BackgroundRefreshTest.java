package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;

import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.ChannelCallback;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;

import org.springframework.amqp.rabbit.core.RabbitOperations;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class BackgroundRefreshTest {

    private static final Instant NOW = Instant.parse("2026-12-16T12:00:00Z");

    private final RabbitOperations rabbit = mock(RabbitOperations.class);
    private final RefreshCandidates candidates = mock(RefreshCandidates.class);
    private final LoaderProperties properties = new Binder(new MapConfigurationPropertySource(Map.of(
            "dataplatform.loader.system", "crm",
            "dataplatform.loader.entity-type", "customer",
            "dataplatform.loader.refresh.batch-size", "2",
            "dataplatform.loader.refresh.min-age", "6h")))
            .bind("dataplatform.loader", LoaderProperties.class).get();
    private final List<Message> sent = new ArrayList<>();
    private final BackgroundRefresh refresh = new BackgroundRefresh(rabbit, candidates,
            new EntityRefresher(rabbit, JsonMapper.shared(), properties), properties, Clock.fixed(NOW, ZoneOffset.UTC));

    BackgroundRefreshTest() {
        org.mockito.Mockito.doAnswer(invocation -> sent.add(invocation.getArgument(2)))
                .when(rabbit).send(any(String.class), any(String.class), any(Message.class));
    }

    @Test
    void defaults() {
        LoaderProperties.Refresh defaults = LoaderProperties.Refresh.defaults();

        assertThat(defaults.enabled()).isTrue();
        assertThat(defaults.batchSize()).isEqualTo(100);
        assertThat(defaults.interval()).hasMinutes(1);
        assertThat(defaults.minAge()).hasDays(1);
    }

    @Test
    void invalidSettingsStopTheStartup() {
        assertThatIllegalStateException()
                .isThrownBy(() -> new LoaderProperties.Refresh(true, Duration.ZERO, 100, Duration.ofDays(1)))
                .withMessageContaining("refresh.interval");
        assertThatIllegalStateException()
                .isThrownBy(() -> new LoaderProperties.Refresh(true, Duration.ofMinutes(1), 0, Duration.ofDays(1)))
                .withMessageContaining("refresh.batch-size");
        assertThatIllegalStateException()
                .isThrownBy(() -> new LoaderProperties.Refresh(true, Duration.ofMinutes(1), 100, Duration.ofDays(-1)))
                .withMessageContaining("refresh.min-age");
    }

    @Test
    void eachRunIsObservedWithItsOutcome() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        ObservationRegistry observations = ObservationRegistry.create();
        observations.observationConfig().observationHandler(new DefaultMeterObservationHandler(meters));
        BackgroundRefresh observed = new BackgroundRefresh(rabbit, candidates,
                new EntityRefresher(rabbit, JsonMapper.shared(), properties), properties,
                Clock.fixed(NOW, ZoneOffset.UTC), observations);
        queued(3);

        observed.run();

        assertThat(meters.find(BackgroundRefresh.OBSERVATION)
                .tags("dp.entity_type", "customer", "dp.outcome", "busy").timer().count()).isEqualTo(1);
    }

    @Test
    void waitsWhileEventsAreQueued() {
        queued(3);

        refresh.run();

        verify(candidates, never()).oldest(any(), anyInt());
        assertThat(sent).isEmpty();
    }

    @Test
    void queuesTheOldestDocumentsOnItsOwnQueue() {
        queued(0);
        when(candidates.oldest(Instant.parse("2026-12-16T06:00:00Z"), 2)).thenReturn(List.of("7", "3"));

        refresh.run();

        assertThat(sent).hasSize(2);
        verify(rabbit, times(2)).send(eq(""), eq("dp.crm.customer"), any(Message.class));
        JsonNode event = JsonMapper.shared().readTree(sent.get(0).getBody());
        assertThat(event.path("entityId").asString()).isEqualTo("7");
        assertThat(event.path("entityType").asString()).isEqualTo("customer");
        assertThat(event.path("sourceSystem").asString()).isEqualTo("crm");
        assertThat(event.path("changeType").asString()).isEqualTo("UPSERT");
        assertThat(event.path("metadata").path("origin").asString()).isEqualTo("background-refresh");
        assertThat(sent.get(0).getMessageProperties().getContentType()).isEqualTo("application/json");
    }

    @Test
    void nothingDueMeansNothingQueued() {
        queued(0);
        when(candidates.oldest(any(), anyInt())).thenReturn(List.of());

        refresh.run();

        assertThat(sent).isEmpty();
    }

    @Test
    void failuresWaitForTheNextRun() {
        queued(0);
        when(candidates.oldest(any(), anyInt())).thenThrow(new IllegalStateException("Elasticsearch unavailable"));

        refresh.run();

        assertThat(sent).isEmpty();
    }

    @SuppressWarnings("unchecked")
    private void queued(int messages) {
        when(rabbit.execute(any(ChannelCallback.class))).thenReturn(messages);
    }
}
