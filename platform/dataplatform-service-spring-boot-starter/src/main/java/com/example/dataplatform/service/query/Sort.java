package com.example.dataplatform.service.query;

/**
 * Sort on one storage field.
 *
 * @param field     storage path, e.g. {@code price} or {@code name.keyword}
 * @param ascending sort direction
 */
public record Sort(String field, boolean ascending) {
}
