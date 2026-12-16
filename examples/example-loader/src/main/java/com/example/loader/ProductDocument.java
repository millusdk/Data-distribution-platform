package com.example.loader;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * The product as stored in Elasticsearch. This is the platform's own model, decoupled from
 * the internal system's API: map, rename or drop fields here as needed.
 */
public record ProductDocument(String id, String name, String description, BigDecimal price, long version,
        Instant updatedAt) {
}
