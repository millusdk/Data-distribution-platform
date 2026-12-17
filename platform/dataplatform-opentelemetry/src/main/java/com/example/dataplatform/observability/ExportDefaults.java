package com.example.dataplatform.observability;

import java.util.HashMap;
import java.util.Map;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Turns OTLP export of metrics and logs off unless the environment configures where to send
 * them. Spring Boot would otherwise send metrics to {@code localhost:4318} and log a failure every
 * minute in every environment without a collector. Traces are only exported once
 * {@code management.opentelemetry.tracing.export.otlp.endpoint} is set anyway.
 * <p>
 * Added as the last property source, so any configuration wins over it.
 */
public class ExportDefaults implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE = "dataplatformOpenTelemetryDefaults";

    static final String METRICS_URL = "management.otlp.metrics.export.url";
    static final String METRICS_ENABLED = "management.otlp.metrics.export.enabled";
    static final String LOGGING_ENDPOINT = "management.opentelemetry.logging.export.otlp.endpoint";
    static final String LOGGING_ENABLED = "management.logging.export.otlp.enabled";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Map<String, Object> defaults = new HashMap<>();
        if (!environment.containsProperty(METRICS_URL)) {
            defaults.put(METRICS_ENABLED, "false");
        }
        if (!environment.containsProperty(LOGGING_ENDPOINT)) {
            defaults.put(LOGGING_ENABLED, "false");
        }
        if (!defaults.isEmpty()) {
            environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE, defaults));
        }
    }
}
