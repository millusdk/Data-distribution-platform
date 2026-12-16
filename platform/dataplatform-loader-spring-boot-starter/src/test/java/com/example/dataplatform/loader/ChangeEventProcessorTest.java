package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;

import com.example.dataplatform.events.ChangeEvent;
import org.junit.jupiter.api.Test;

class ChangeEventProcessorTest {

    record Item(String id, long revision) {
    }

    private final Map<String, Item> source = new java.util.HashMap<>();

    private final EntityLoader<Item> itemLoader = new EntityLoader<>() {
        @Override
        public String entityType() {
            return "item";
        }

        @Override
        public Optional<Item> fetch(String entityId) {
            return Optional.ofNullable(source.get(entityId));
        }

        @Override
        public OptionalLong version(Item document) {
            return OptionalLong.of(document.revision());
        }
    };

    private final DocumentStore store = mock(DocumentStore.class);
    private final ChangeEventProcessor processor = new ChangeEventProcessor(
            new EntityLoaderRegistry(new LoaderProperties("demo", true, 5, null), List.of(itemLoader)), store);

    @Test
    void upsertStoresCurrentStateWithVersion() {
        source.put("1", new Item("1", 7));

        processor.process(ChangeEvent.upsert("demo", "item", "1"));

        verify(store).ensureIndex("item");
        verify(store).upsert("dp-demo-item", "1", new Item("1", 7), OptionalLong.of(7));
    }

    @Test
    void upsertOfMissingEntityDeletesDocument() {
        processor.process(ChangeEvent.upsert("demo", "item", "2"));

        verify(store).delete("dp-demo-item", "2");
        verify(store, never()).upsert(any(), any(), any(), any());
    }

    @Test
    void deleteEventDeletesWithoutFetching() {
        source.put("3", new Item("3", 1));

        processor.process(ChangeEvent.delete("demo", "item", "3"));

        verify(store).delete("dp-demo-item", "3");
        verify(store, never()).upsert(any(), any(), any(), any());
    }

    @Test
    void unknownEntityTypeIsUnprocessable() {
        assertThatExceptionOfType(UnprocessableEventException.class)
                .isThrownBy(() -> processor.process(ChangeEvent.upsert("demo", "order", "1")));
    }
}
