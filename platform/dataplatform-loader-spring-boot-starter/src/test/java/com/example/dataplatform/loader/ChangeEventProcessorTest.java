package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import com.example.dataplatform.events.ChangeEvent;
import org.junit.jupiter.api.Test;

class ChangeEventProcessorTest {

    private final Map<String, RawJson> source = new HashMap<>();

    private final EntityLoader<RawJson> itemLoader = entityId -> Optional.ofNullable(source.get(entityId));

    private final DocumentStore store = mock(DocumentStore.class);
    private final ChangeEventProcessor processor = new ChangeEventProcessor(
            new LoaderProperties("demo", "item", null, null, true, null, null, null, null, false, null), itemLoader, store);

    @Test
    void upsertStoresWhatTheSourceReturns() {
        source.put("1", RawJson.of("{\"anything\":[1,2,3]}"));

        processor.process(ChangeEvent.upsert("demo", "item", "1"));

        verify(store).upsert("dp-demo-item", "1", RawJson.of("{\"anything\":[1,2,3]}"));
    }

    @Test
    void documentThatFailsValidationIsNotStored() {
        source.put("1", RawJson.of("{\"anything\":[1,2,3]}"));
        ChangeEventProcessor validating = new ChangeEventProcessor(
                new LoaderProperties("demo", "item", null, null, true, null, null, null, null, false, null), itemLoader, store,
                (entityId, document) -> {
                    throw new UnprocessableEventException("Document " + entityId + " is missing name");
                });

        assertThatExceptionOfType(UnprocessableEventException.class)
                .isThrownBy(() -> validating.process(ChangeEvent.upsert("demo", "item", "1")))
                .withMessage("Document 1 is missing name");
        verifyNoInteractions(store);
    }

    @Test
    void deleteIsNotValidated() {
        ChangeEventProcessor validating = new ChangeEventProcessor(
                new LoaderProperties("demo", "item", null, null, true, null, null, null, null, false, null), itemLoader, store,
                (entityId, document) -> {
                    throw new AssertionError("must not be called");
                });

        validating.process(ChangeEvent.delete("demo", "item", "9"));

        verify(store).delete("dp-demo-item", "9");
    }

    @Test
    void upsertOfMissingEntityDeletesDocument() {
        processor.process(ChangeEvent.upsert("demo", "item", "2"));

        verify(store).delete("dp-demo-item", "2");
        verify(store, never()).upsert(any(), any(), any());
    }

    @Test
    void deleteEventOfEntityThatStillExistsStoresIt() {
        // e.g. deleted and recreated before the DELETE event was processed: the source wins
        source.put("3", RawJson.of("{\"name\":\"recreated\"}"));

        processor.process(ChangeEvent.delete("demo", "item", "3"));

        verify(store).upsert("dp-demo-item", "3", RawJson.of("{\"name\":\"recreated\"}"));
        verify(store, never()).delete(any(), any());
    }

    @Test
    void deleteEventOfMissingEntityDeletesDocument() {
        processor.process(ChangeEvent.delete("demo", "item", "4"));

        verify(store).delete("dp-demo-item", "4");
    }

    @Test
    void upsertAndDeleteAddressTheDocumentByTheEventsEntityId() {
        // The document's own content (here an "id" field) never determines where it is stored
        source.put("crm-7", RawJson.of("{\"id\":\"7\"}"));
        processor.process(ChangeEvent.upsert("demo", "item", "crm-7"));

        source.remove("crm-7");
        processor.process(ChangeEvent.delete("demo", "item", "crm-7"));

        verify(store).upsert("dp-demo-item", "crm-7", RawJson.of("{\"id\":\"7\"}"));
        verify(store).delete("dp-demo-item", "crm-7");
    }

    @Test
    void eventForAnotherEntityTypeIsUnprocessable() {
        assertThatExceptionOfType(UnprocessableEventException.class)
                .isThrownBy(() -> processor.process(ChangeEvent.upsert("demo", "order", "1")));
        verifyNoInteractions(store);
    }

    @Test
    void writesToConfiguredIndex() {
        ChangeEventProcessor custom = new ChangeEventProcessor(
                new LoaderProperties("demo", "item", null, "items-v2", true, null, null, null, null, false, null), itemLoader, store);
        source.put("5", RawJson.of("{}"));

        custom.process(ChangeEvent.upsert("demo", "item", "5"));

        verify(store).upsert("items-v2", "5", RawJson.of("{}"));
    }
}
