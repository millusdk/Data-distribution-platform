package com.example.dataplatform.service;

/**
 * Paging information; matches the {@code PageInfo} GraphQL type that the starter adds to
 * every service's schema.
 */
public record PageInfo(int page, int size, long totalElements, int totalPages, boolean hasNext) {

    public static PageInfo of(int page, int size, long totalElements) {
        int totalPages = size == 0 ? 0 : (int) ((totalElements + size - 1) / size);
        return new PageInfo(page, size, totalElements, totalPages, page + 1 < totalPages);
    }
}
