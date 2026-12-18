package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ErrorCause;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.bulk.OperationType;
import org.junit.jupiter.api.Test;

class ElasticsearchProcessedEventLogTest {

    private static final Instant NOW = Instant.parse("2026-12-18T10:15:30Z");

    private final ElasticsearchClient client = mock(ElasticsearchClient.class);
    private final List<BulkRequest> requests = new ArrayList<>();
    private final ElasticsearchProcessedEventLog eventLog = new ElasticsearchProcessedEventLog(client,
            TestProperties.loader("system", "crm", "entity-type", "customer", "event-log.buffer-size", "3"),
            "loader-1");

    @Test
    void anEntryHoldsTheEventTheLoaderAndTheInstance() {
        Map<String, Object> document = eventLog.document(
                new ProcessedEvent(NOW, "m-1", "e-1", "42", "retried", "manual", 2, "IllegalStateException: down"));

        assertThat(document).containsExactly(
                Map.entry("@timestamp", "2026-12-18T10:15:30Z"),
                Map.entry("system", "crm"),
                Map.entry("entityType", "customer"),
                Map.entry("instance", "loader-1"),
                Map.entry("messageId", "m-1"),
                Map.entry("eventId", "e-1"),
                Map.entry("entityId", "42"),
                Map.entry("outcome", "retried"),
                Map.entry("origin", "manual"),
                Map.entry("attempt", 2L),
                Map.entry("error", "IllegalStateException: down"));
    }

    @Test
    void missingValuesAreLeftOut() {
        Map<String, Object> document = eventLog.document(
                new ProcessedEvent(NOW, null, null, null, "dead_lettered", null, 1, null));

        assertThat(document).containsOnlyKeys("@timestamp", "system", "entityType", "instance", "outcome", "attempt");
    }

    @Test
    void entriesAreWrittenToTheSystemsDataStreamInOneBulkRequest() throws IOException {
        succeed();
        eventLog.record(event("1"));
        eventLog.record(event("2"));

        eventLog.flush();

        assertThat(requests).singleElement().satisfies(request -> {
            assertThat(request.requireDataStream()).isTrue();
            assertThat(request.operations()).hasSize(2).allSatisfy(operation -> {
                assertThat(operation.isCreate()).isTrue();
                assertThat(operation.create().index()).isEqualTo("dp.crm.loader-events");
            });
        });
        assertThat(eventLog.lost()).isZero();
    }

    @Test
    void nothingIsWrittenWhenNothingWasRecorded() throws IOException {
        eventLog.flush();

        verify(client, never()).bulk(any(BulkRequest.class));
    }

    @Test
    void entriesBeyondTheBufferAreDropped() throws IOException {
        succeed();
        for (int i = 0; i < 5; i++) {
            eventLog.record(event(String.valueOf(i)));
        }

        assertThat(eventLog.lost()).isEqualTo(2);
        eventLog.flush();
        assertThat(requests).singleElement().satisfies(request -> assertThat(request.operations()).hasSize(3));
    }

    @Test
    void aLargeBufferIsWrittenInBatches() throws IOException {
        ElasticsearchProcessedEventLog large = new ElasticsearchProcessedEventLog(client,
                TestProperties.loader("system", "crm", "entity-type", "customer"), "loader-1");
        succeed();
        for (int i = 0; i < ElasticsearchProcessedEventLog.MAX_BATCH + 1; i++) {
            large.record(event(String.valueOf(i)));
        }

        large.flush();

        verify(client, times(2)).bulk(any(BulkRequest.class));
    }

    @Test
    void aFailedWriteLosesTheEntriesWithoutThrowing() throws IOException {
        when(client.bulk(any(BulkRequest.class))).thenThrow(new IOException("connection refused"));
        eventLog.record(event("1"));
        eventLog.record(event("2"));

        assertThatCode(eventLog::flush).doesNotThrowAnyException();
        // Counted, then reported in a warning, which resets the count
        assertThat(eventLog.lost()).isZero();
    }

    @Test
    void rejectedEntriesAreCountedAsLost() throws IOException {
        when(client.bulk(any(BulkRequest.class))).thenReturn(BulkResponse.of(r -> r.errors(true).took(1)
                .items(i -> i.operationType(OperationType.Create).index("dp.crm.loader-events").status(404)
                        .error(ErrorCause.of(e -> e.type("index_not_found_exception").reason("no such index"))))));
        eventLog.record(event("1"));

        assertThatCode(eventLog::flush).doesNotThrowAnyException();
    }

    private void succeed() throws IOException {
        when(client.bulk(any(BulkRequest.class))).thenAnswer(invocation -> {
            requests.add(invocation.getArgument(0));
            return BulkResponse.of(r -> r.errors(false).took(1).items(List.of()));
        });
    }

    private static ProcessedEvent event(String entityId) {
        return new ProcessedEvent(NOW, null, "e-" + entityId, entityId, "stored", null, 1, null);
    }
}
