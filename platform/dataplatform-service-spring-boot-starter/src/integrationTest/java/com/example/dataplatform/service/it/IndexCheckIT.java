package com.example.dataplatform.service.it;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

/** A service checks the index of each repository on startup and doesn't start on a missing or wrong one. */
class IndexCheckIT {

    @Test
    void aMissingIndexStopsTheService() {
        assertThatThrownBy(() -> service("dp-it-check-missing").run())
                .hasStackTraceContaining("Index 'dp-it-check-missing' doesn't match what the service needs")
                .hasStackTraceContaining("it doesn't exist");
    }

    @Test
    void aWrongMappingStopsTheServiceNamingTheProblem() {
        // The tie-breaker (id) as text instead of keyword, and no _dp.refreshedAt
        Infrastructure.createIndex(Infrastructure.elasticsearch(), "dp-it-check-wrong",
                "{\"properties\":{\"id\":{\"type\":\"text\"},\"name\":{\"type\":\"text\"}}}");

        assertThatThrownBy(() -> service("dp-it-check-wrong").run())
                .hasStackTraceContaining("Index 'dp-it-check-wrong' doesn't match what the service needs")
                .hasStackTraceContaining("id")
                .hasStackTraceContaining("_dp.refreshedAt");
    }

    private static SpringApplicationBuilder service(String alias) {
        return new SpringApplicationBuilder(ServiceTestApplication.class)
                .web(WebApplicationType.NONE)
                .properties("it.alias=" + alias,
                        "dataplatform.service.index-check-timeout=5s",
                        "spring.elasticsearch.uris=" + Infrastructure.uri());
    }
}
