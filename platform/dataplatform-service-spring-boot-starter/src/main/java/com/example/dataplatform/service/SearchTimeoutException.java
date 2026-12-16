package com.example.dataplatform.service;

import java.time.Duration;

/**
 * A search took longer than {@code dataplatform.service.search-timeout}. Elasticsearch stops
 * such a search and returns partial results, which the repository refuses to show as a page.
 */
public class SearchTimeoutException extends RuntimeException {

    public SearchTimeoutException(String index, Duration timeout) {
        super("Search in " + index + " took longer than " + timeout.toMillis() + " ms");
    }
}
