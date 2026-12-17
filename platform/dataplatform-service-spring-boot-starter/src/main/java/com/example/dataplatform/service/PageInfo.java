package com.example.dataplatform.service;

/**
 * Paging information; matches the {@code PageInfo} GraphQL type that the starter adds to
 * every service's schema.
 *
 * @param page               zero-based page number, or {@code null} when the page was read
 *                           with a cursor ({@code after})
 * @param size               the page size
 * @param totalElements      the number of matches: exact when {@code totalElementsExact},
 *                           otherwise a lower bound (the count limit)
 * @param totalElementsExact whether {@code totalElements} is exact
 * @param totalPages         pages of {@code size} needed for {@code totalElements}
 * @param hasNext            whether more results follow this page; always exact
 * @param snapshot           id of the snapshot the page was read from, to pass with the next
 *                           pages; {@code null} when the search did not use one
 * @param cursor             position of the page's last result, to pass as {@code after} for
 *                           the next page; {@code null} when the page is empty
 */
public record PageInfo(Integer page, int size, long totalElements, boolean totalElementsExact, int totalPages,
        boolean hasNext, String snapshot, String cursor) {

    /** A page with an exact count, read by page number without a snapshot. */
    public static PageInfo of(int page, int size, long totalElements) {
        return of(page, size, totalElements, true, (long) (page + 1) * size < totalElements, null, null);
    }

    public static PageInfo of(Integer page, int size, long totalElements, boolean totalElementsExact,
            boolean hasNext, String snapshot, String cursor) {
        int totalPages = size == 0 ? 0 : (int) Math.min(Integer.MAX_VALUE, (totalElements + size - 1) / size);
        return new PageInfo(page, size, totalElements, totalElementsExact, totalPages, hasNext, snapshot, cursor);
    }
}
