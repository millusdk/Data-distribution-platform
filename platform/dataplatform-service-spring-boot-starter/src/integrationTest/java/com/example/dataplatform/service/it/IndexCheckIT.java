package com.example.dataplatform.service.it;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

/** A service checks its indexes on startup and doesn't start on a missing or wrong one. */
class IndexCheckIT {

    @Test
    void aMissingIndexStopsTheService() {
        assertThatThrownBy(() -> service("dp-it-check-missing").run())
                .hasStackTraceContaining("index 'dp-it-check-missing' doesn't exist");
    }

    @Test
    void aWrongMappingStopsTheServiceNamingTheProblem() {
        // The tie-breaker (id) as text instead of keyword, and no _dp.refreshedAt
        Infrastructure.createIndex(Infrastructure.elasticsearch(), "dp-it-check-wrong",
                "{\"properties\":{\"id\":{\"type\":\"text\"},\"name\":{\"type\":\"text\"}}}");

        assertThatThrownBy(() -> service("dp-it-check-wrong").run())
                .hasStackTraceContaining("The service's indexes don't match what it needs")
                .hasStackTraceContaining("id")
                .hasStackTraceContaining("_dp.refreshedAt");
    }

    private static SpringApplicationBuilder service(String alias) {
        return new SpringApplicationBuilder(ServiceTestApplication.class)
                .web(WebApplicationType.NONE)
                .properties("it.alias=" + alias,
                        "dataplatform.service.indexes=" + alias,
                        "dataplatform.service.index-check-timeout=5s",
                        "spring.elasticsearch.uris=" + Infrastructure.uri());
    }
}
