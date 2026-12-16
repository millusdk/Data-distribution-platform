package com.example.service;

import java.math.BigDecimal;
import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * The product as exposed to clients. Fields of the stored document that are not listed here
 * (e.g. the internal version) are not exposed.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Product(String id, String name, String description, BigDecimal price, Instant updatedAt) {
}
