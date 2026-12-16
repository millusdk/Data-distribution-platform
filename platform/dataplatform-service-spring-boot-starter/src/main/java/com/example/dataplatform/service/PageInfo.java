package com.example.dataplatform.service;

/**
 * Paging information; matches the {@code PageInfo} GraphQL type that the starter adds to
 * every service's schema.
 *
 * @param snapshot id of the snapshot the page was read from, to pass with the next pages;
 *                 {@code null} when the search did not use one
 */
public record PageInfo(int page, int size, long totalElements, int totalPages, boolean hasNext, String snapshot) {

    public static PageInfo of(int page, int size, long totalElements) {
        return of(page, size, totalElements, null);
    }

    public static PageInfo of(int page, int size, long totalElements, String snapshot) {
        int totalPages = size == 0 ? 0 : (int) ((totalElements + size - 1) / size);
        return new PageInfo(page, size, totalElements, totalPages, page + 1 < totalPages, snapshot);
    }
}
