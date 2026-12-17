package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.example.dataplatform.events.ChangeEvent;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class ChangeEventProcessorTest {

    private static final JsonMapper JSON = JsonMapper.shared();
    private static final LoaderProperties PROPERTIES = TestProperties.loader("system", "demo", "entity-type", "item");

    private final Map<String, Object> source = new HashMap<>();
    private final EntityLoader<Object> itemLoader = entityId -> Optional.ofNullable(source.get(entityId));

    private final DocumentStore store = mock(DocumentStore.class);
    private final ChangeEventProcessor processor = processor(PROPERTIES, DocumentValidator.NONE);

    @Test
    void anExistingEntityIsStoredAsTheSourceReturnsIt() {
        source.put("1", json("{\"anything\":[1,2,3]}"));

        processor.process(ChangeEvent.of("demo", "item", "1"));

        verify(store).upsert("dp-demo-item", "1", json("{\"anything\":[1,2,3]}"));
    }

    @Test
    void documentsOfACustomLoaderAreConvertedToJson() {
        record Item(String id, String name) {
        }
        source.put("1", new Item("1", "Mug"));

        processor.process(ChangeEvent.of("demo", "item", "1"));

        verify(store).upsert("dp-demo-item", "1", json("{\"id\":\"1\",\"name\":\"Mug\"}"));
    }

    @Test
    void aDocumentThatIsNoJsonObjectIsUnprocessable() {
        source.put("1", List.of(1, 2));

        assertThatExceptionOfType(UnprocessableEventException.class)
                .isThrownBy(() -> processor.process(ChangeEvent.of("demo", "item", "1")))
                .withMessageContaining("not a JSON object");
        verifyNoInteractions(store);
    }

    @Test
    void documentThatFailsValidationIsNotStored() {
        source.put("1", json("{\"anything\":[1,2,3]}"));
        ChangeEventProcessor validating = processor(PROPERTIES, (entityId, document) -> {
            throw new UnprocessableEventException("Document " + entityId + " is missing name");
        });

        assertThatExceptionOfType(UnprocessableEventException.class)
                .isThrownBy(() -> validating.process(ChangeEvent.of("demo", "item", "1")))
                .withMessage("Document 1 is missing name");
        verifyNoInteractions(store);
    }

    @Test
    void aRemovalIsNotValidated() {
        ChangeEventProcessor validating = processor(PROPERTIES, (entityId, document) -> {
            throw new AssertionError("must not be called");
        });

        validating.process(ChangeEvent.of("demo", "item", "9"));

        verify(store).delete("dp-demo-item", "9");
    }

    @Test
    void anEntityThatNoLongerExistsIsRemoved() {
        processor.process(ChangeEvent.of("demo", "item", "2"));

        verify(store).delete("dp-demo-item", "2");
        verify(store, never()).upsert(any(), any(), any());
    }

    @Test
    void storingAndRemovingAddressTheDocumentByTheEventsEntityId() {
        // The document's own content (here an "id" field) never determines where it is stored
        source.put("crm-7", json("{\"id\":\"7\"}"));
        processor.process(ChangeEvent.of("demo", "item", "crm-7"));

        source.remove("crm-7");
        processor.process(ChangeEvent.of("demo", "item", "crm-7"));

        verify(store).upsert("dp-demo-item", "crm-7", json("{\"id\":\"7\"}"));
        verify(store).delete("dp-demo-item", "crm-7");
    }

    @Test
    void eventForAnotherEntityTypeIsUnprocessable() {
        assertThatExceptionOfType(UnprocessableEventException.class)
                .isThrownBy(() -> processor.process(ChangeEvent.of("demo", "order", "1")));
        verifyNoInteractions(store);
    }

    @Test
    void writesToConfiguredIndex() {
        ChangeEventProcessor custom = processor(
                TestProperties.loader("system", "demo", "entity-type", "item", "index", "items-v2"),
                DocumentValidator.NONE);
        source.put("5", json("{}"));

        custom.process(ChangeEvent.of("demo", "item", "5"));

        verify(store).upsert("items-v2", "5", json("{}"));
    }

    private ChangeEventProcessor processor(LoaderProperties properties, DocumentValidator validator) {
        return new ChangeEventProcessor(properties, itemLoader, store, validator, JSON);
    }

    private static ObjectNode json(String json) {
        return (ObjectNode) JSON.readTree(json);
    }
}
