package com.example.dataplatform.observability;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import org.springframework.boot.SpringApplication;
import org.springframework.mock.env.MockEnvironment;

class ExportDefaultsTest {

    @Test
    void exportIsOffWithoutAnEndpoint() {
        MockEnvironment environment = new MockEnvironment();

        new ExportDefaults().postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(ExportDefaults.METRICS_ENABLED)).isEqualTo("false");
        assertThat(environment.getProperty(ExportDefaults.LOGGING_ENABLED)).isEqualTo("false");
    }

    @Test
    void anEndpointLeavesExportOn() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty(ExportDefaults.METRICS_URL, "http://collector:4318/v1/metrics");

        new ExportDefaults().postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(ExportDefaults.METRICS_ENABLED)).isNull();
    }

    @Test
    void explicitConfigurationWins() {
        MockEnvironment environment = new MockEnvironment().withProperty(ExportDefaults.METRICS_ENABLED, "true");

        new ExportDefaults().postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(ExportDefaults.METRICS_ENABLED)).isEqualTo("true");
    }
}
