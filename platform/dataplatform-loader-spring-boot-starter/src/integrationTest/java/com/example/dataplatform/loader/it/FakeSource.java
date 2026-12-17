package com.example.dataplatform.loader.it;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.example.dataplatform.loader.EntityLoader;

/**
 * The internal system, as the tests control it: entities to return, and ids whose fetch fails a
 * number of times (or always) before it succeeds.
 */
public class FakeSource implements EntityLoader<Map<String, Object>> {

    private final Map<String, Map<String, Object>> entities = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> failuresLeft = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> fetches = new ConcurrentHashMap<>();

    public void put(String id, Map<String, Object> entity) {
        entities.put(id, entity);
    }

    public void remove(String id) {
        entities.remove(id);
    }

    /** The next {@code times} fetches of the id fail; {@link Integer#MAX_VALUE} for always. */
    public void failNext(String id, int times) {
        failuresLeft.put(id, new AtomicInteger(times));
    }

    public int fetches(String id) {
        AtomicInteger count = fetches.get(id);
        return count == null ? 0 : count.get();
    }

    @Override
    public Optional<Map<String, Object>> fetch(String entityId) {
        fetches.computeIfAbsent(entityId, id -> new AtomicInteger()).incrementAndGet();
        AtomicInteger failures = failuresLeft.get(entityId);
        if (failures != null && failures.getAndDecrement() > 0) {
            throw new IllegalStateException("Source unavailable for " + entityId);
        }
        return Optional.ofNullable(entities.get(entityId));
    }
}
