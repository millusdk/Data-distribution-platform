package com.example.dataplatform.observability;

import static org.assertj.core.api.Assertions.assertThat;

import co.elastic.clients.transport.ElasticsearchTransport;
import io.opentelemetry.api.OpenTelemetry;
import org.junit.jupiter.api.Test;

import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.elasticsearch.autoconfigure.ElasticsearchClientAutoConfiguration;
import org.springframework.boot.elasticsearch.autoconfigure.ElasticsearchRestClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class ElasticsearchTracingAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ElasticsearchRestClientAutoConfiguration.class,
                    ElasticsearchTracingAutoConfiguration.class, ElasticsearchClientAutoConfiguration.class));

    @Test
    void theElasticsearchClientReportsToTheApplicationsOpenTelemetry() {
        runner.withBean(OpenTelemetry.class, OpenTelemetry::noop).run(context -> {
            assertThat(context).hasSingleBean(ElasticsearchTransport.class);
            assertThat(context).hasBean("dataPlatformElasticsearchTransport");
        });
    }

    @Test
    void withoutOpenTelemetrySpringBootsTransportIsUsed() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(ElasticsearchTransport.class);
            assertThat(context).doesNotHaveBean("dataPlatformElasticsearchTransport");
        });
    }
}
