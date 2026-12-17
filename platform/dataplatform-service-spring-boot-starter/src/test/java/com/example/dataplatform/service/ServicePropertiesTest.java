package com.example.dataplatform.service;

import static com.example.dataplatform.service.TestProperties.rejection;
import static com.example.dataplatform.service.TestProperties.service;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class ServicePropertiesTest {

    @Test
    void defaults() {
        ServiceProperties properties = service();

        assertThat(properties.defaultPageSize()).isEqualTo(20);
        assertThat(properties.maxPageSize()).isEqualTo(100);
        assertThat(properties.maxQueryCost()).isEqualTo(5000);
        assertThat(properties.maxRootFields()).isEqualTo(10);
        assertThat(properties.maxInputLength()).isEqualTo(256);
        assertThat(properties.minPrefixLength()).isEqualTo(2);
        assertThat(properties.searchTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(properties.tieBreakerField()).isEqualTo("id");
        assertThat(properties.indexes()).isEmpty();
    }

    @Test
    void invalidLimitsAreRejected() {
        assertThat(rejection("max-query-cost", "0")).contains("maxQueryCost");
        assertThat(rejection("search-timeout", "0s")).contains("searchTimeout");
        assertThat(rejection("snapshot-keep-alive", "500ms")).contains("snapshotKeepAlive");
        assertThat(rejection("tie-breaker-field", " ")).contains("tieBreakerField");
        assertThat(rejection("min-prefix-length", "-1")).contains("minPrefixLength");
    }

    @Test
    void limitsThatContradictEachOtherAreRejected() {
        assertThat(rejection("default-page-size", "200")).contains("default-page-size");
        assertThat(rejection("max-input-length", "1")).contains("min-prefix-length");
    }
}
