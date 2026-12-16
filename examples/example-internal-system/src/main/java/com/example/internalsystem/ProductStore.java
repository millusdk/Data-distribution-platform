package com.example.internalsystem;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/**
 * In-memory "database" of the example system, seeded with a few products.
 */
@Component
public class ProductStore {

    private final Map<String, Product> products = new ConcurrentHashMap<>();

    public ProductStore() {
        save("1", "Coffee mug", "Ceramic mug, 350 ml", new BigDecimal("9.95"));
        save("2", "Notebook", "A5 dotted notebook, 120 pages", new BigDecimal("12.50"));
        save("3", "Desk lamp", "LED desk lamp with dimmer", new BigDecimal("39.00"));
    }

    public Optional<Product> find(String id) {
        return Optional.ofNullable(products.get(id));
    }

    public Collection<Product> findAll() {
        return products.values();
    }

    public Product save(String id, String name, String description, BigDecimal price) {
        return products.compute(id, (key, existing) -> new Product(id, name, description, price,
                existing == null ? 1 : existing.version() + 1, Instant.now()));
    }

    public boolean delete(String id) {
        return products.remove(id) != null;
    }
}
