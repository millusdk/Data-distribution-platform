package com.example.dataplatform.observability;

import co.elastic.clients.json.JsonpMapper;
import co.elastic.clients.transport.ElasticsearchTransport;
import co.elastic.clients.transport.instrumentation.OpenTelemetryForElasticsearch;
import co.elastic.clients.transport.rest5_client.Rest5ClientOptions;
import co.elastic.clients.transport.rest5_client.Rest5ClientTransport;
import co.elastic.clients.transport.rest5_client.low_level.Rest5Client;
import io.opentelemetry.api.OpenTelemetry;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.elasticsearch.autoconfigure.ElasticsearchClientAutoConfiguration;
import org.springframework.boot.elasticsearch.autoconfigure.ElasticsearchRestClientAutoConfiguration;
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Makes the Elasticsearch client report every request as a span of the application's
 * OpenTelemetry. The client only traces itself through {@code GlobalOpenTelemetry}, which
 * Spring Boot doesn't register, so without this, searches and writes are missing from traces.
 * Request bodies (search queries) are not recorded, as they can hold client input.
 */
@AutoConfiguration(after = { OpenTelemetrySdkAutoConfiguration.class, ElasticsearchRestClientAutoConfiguration.class },
        before = ElasticsearchClientAutoConfiguration.class)
@ConditionalOnClass({ Rest5ClientTransport.class, OpenTelemetry.class })
@ConditionalOnBean({ OpenTelemetry.class, Rest5Client.class })
public class ElasticsearchTracingAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ElasticsearchTransport.class)
    Rest5ClientTransport dataPlatformElasticsearchTransport(Rest5Client restClient,
            ObjectProvider<JsonpMapper> jsonpMapper, ObjectProvider<Rest5ClientOptions> options,
            OpenTelemetry openTelemetry) {
        return new Rest5ClientTransport(restClient, jsonpMapper.getObject(), options.getIfAvailable(),
                new OpenTelemetryForElasticsearch(openTelemetry, false));
    }
}
