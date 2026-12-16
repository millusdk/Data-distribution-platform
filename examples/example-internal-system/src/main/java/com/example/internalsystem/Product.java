package com.example.internalsystem;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A product as owned by the internal system. {@code version} increases on every change.
 */
public record Product(String id, String name, String description, BigDecimal price, long version, Instant updatedAt) {
}
