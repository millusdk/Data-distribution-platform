package com.example.dataplatform.loader.autoconfigure;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import io.micrometer.observation.ObservationRegistry;
import com.example.dataplatform.loader.BackgroundRefresh;
import com.example.dataplatform.loader.ChangeEventMessageListener;
import com.example.dataplatform.loader.ChangeEventProcessor;
import com.example.dataplatform.loader.DeadLetterPublisher;
import com.example.dataplatform.loader.DocumentStore;
import com.example.dataplatform.loader.DocumentValidator;
import com.example.dataplatform.loader.ElasticsearchDocumentStore;
import com.example.dataplatform.loader.ElasticsearchRefreshCandidates;
import com.example.dataplatform.loader.QueueDepthGauges;
import com.example.dataplatform.loader.EntityLoader;
import com.example.dataplatform.loader.EntityRefresher;
import com.example.dataplatform.loader.HttpJsonEntityLoader;
import com.example.dataplatform.loader.JsonSchemaDocumentValidator;
import com.example.dataplatform.loader.LoaderProperties;
import com.example.dataplatform.loader.RefreshCandidates;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.annotation.RabbitListenerConfigurer;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerEndpoint;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;

/**
 * Wires a loader application. A loader handles exactly one entity type of one internal
 * system: it consumes the queue {@code dp.<system>.<entityType>}, which the broker's bootstrap
 * creates with its dead-letter queue, and writes to one Elasticsearch index alias.
 */
@AutoConfiguration
@ConditionalOnClass({ RabbitTemplate.class, ElasticsearchClient.class })
@EnableConfigurationProperties(LoaderProperties.class)
@Import(HttpSourceConfiguration.class)
public class DataPlatformLoaderAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(DataPlatformLoaderAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    DocumentStore dataPlatformDocumentStore(ElasticsearchClient client, JsonMapper jsonMapper,
            LoaderProperties properties) {
        return new ElasticsearchDocumentStore(client, properties.indexName(), jsonMapper, Clock.systemUTC());
    }

    /**
     * Processes events with the one {@link EntityLoader}: the application's own bean, or the
     * {@link HttpJsonEntityLoader} for {@code dataplatform.loader.source-url} (see
     * {@link HttpSourceConfiguration}). With more than one loader bean, Spring stops the startup;
     * {@link LoaderSetupCheck} refuses a {@code source-url} next to a loader bean.
     */
    @Bean
    @ConditionalOnMissingBean
    ChangeEventProcessor changeEventProcessor(LoaderProperties properties, EntityLoader<?> loader,
            JsonMapper jsonMapper, DocumentStore store, DocumentValidator validator) {
        LoaderProperties.Retry retry = properties.retry();
        log.info("Loading {} of system '{}' from queue {} into index {} ({} retries, {} to {} apart)",
                properties.entityType(), properties.system(), properties.queueName(), properties.indexName(),
                retry.maxRetries(), retry.baseDelay(), retry.maxDelay());
        return new ChangeEventProcessor(properties, loader, store, validator, jsonMapper);
    }

    /**
     * Validates fetched documents against the JSON Schema of {@code dataplatform.loader.schema};
     * without one, every document is accepted. A missing or invalid schema stops the startup.
     */
    @Bean
    @ConditionalOnMissingBean
    DocumentValidator dataPlatformDocumentValidator(LoaderProperties properties, ResourceLoader resourceLoader,
            JsonMapper jsonMapper) throws IOException {
        if (properties.schema() == null) {
            return DocumentValidator.NONE;
        }
        Resource resource = resourceLoader.getResource(properties.schema());
        if (!resource.exists()) {
            throw new IllegalStateException(
                    "Property 'dataplatform.loader.schema': " + properties.schema() + " does not exist");
        }
        byte[] schema;
        try (InputStream in = resource.getInputStream()) {
            schema = in.readAllBytes();
        }
        log.info("Validating documents against the JSON Schema {}", properties.schema());
        return new JsonSchemaDocumentValidator(schema, properties.schema(), jsonMapper);
    }

    /**
     * Moves events that failed for good to their dead-letter queue, with the reason in
     * headers, and logs a single line. Needs publisher confirms and returns on the connection,
     * which {@link PublisherConfirmDefaults} turns on and {@link LoaderSetupCheck} checks.
     */
    @Bean
    @ConditionalOnMissingBean
    DeadLetterPublisher dataPlatformDeadLetterPublisher(ConnectionFactory connectionFactory,
            LoaderProperties properties) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMandatory(true);
        return new DeadLetterPublisher(template, properties.retry().deadLetterConfirmTimeout());
    }

    @Bean
    @ConditionalOnMissingBean
    ChangeEventMessageListener changeEventMessageListener(JsonMapper jsonMapper, ChangeEventProcessor processor,
            LoaderProperties properties, DeadLetterPublisher deadLetters,
            ObjectProvider<ObservationRegistry> observations) {
        return new ChangeEventMessageListener(jsonMapper, processor, properties.retry(), deadLetters,
                observations.getIfAvailable(() -> ObservationRegistry.NOOP), properties.system(),
                properties.entityType());
    }

    /**
     * Registers the listener container consuming the loader's queue. Concurrency and prefetch
     * come from Spring Boot's {@code rabbitListenerContainerFactory}. The listener acknowledges
     * messages itself, so it can retry them through the broker (see
     * {@link LoaderProperties.Retry}); {@link LoaderSetupCheck} refuses Spring's in-process listener
     * retry, which would retry on top of that.
     * <p>
     * With {@code dataplatform.loader.sequential=true}, the container has exactly one consumer,
     * whatever the concurrency settings say.
     */
    @Bean
    RabbitListenerConfigurer dataPlatformListenerConfigurer(LoaderProperties properties,
            ChangeEventMessageListener listener) {
        return registrar -> {
            SimpleRabbitListenerEndpoint endpoint = new SimpleRabbitListenerEndpoint();
            endpoint.setId("dataplatform-" + properties.system() + "-" + properties.entityType());
            endpoint.setQueueNames(properties.queueName());
            endpoint.setAckMode(AcknowledgeMode.MANUAL);
            endpoint.setMessageListener(listener);
            if (properties.sequential()) {
                // One consumer thread; the queue's single active consumer keeps other replicas
                // of this loader on standby
                endpoint.setConcurrency("1-1");
            }
            registrar.registerEndpoint(endpoint);
        };
    }

    /** Queues refreshes of entities; also the building block for refreshes triggered by hand. */
    @Bean
    @ConditionalOnMissingBean
    EntityRefresher dataPlatformEntityRefresher(RabbitTemplate rabbitTemplate, JsonMapper jsonMapper,
            LoaderProperties properties) {
        return new EntityRefresher(rabbitTemplate, jsonMapper, properties);
    }

    @Bean
    @ConditionalOnMissingBean
    RefreshCandidates dataPlatformRefreshCandidates(ElasticsearchClient client, LoaderProperties properties) {
        return new ElasticsearchRefreshCandidates(client, properties.indexName());
    }

    /** Gauges of the messages in the loader's queue and dead-letter queue. */
    @Bean
    QueueDepthGauges dataPlatformQueueDepthGauges(AmqpAdmin admin, LoaderProperties properties) {
        return new QueueDepthGauges(admin, properties);
    }

    /** Refreshes the oldest documents while the queue is empty, see {@link LoaderProperties.Refresh}. */
    @Bean
    @ConditionalOnProperty(prefix = "dataplatform.loader.refresh", name = "enabled", havingValue = "true",
            matchIfMissing = true)
    BackgroundRefresh dataPlatformBackgroundRefresh(AmqpAdmin admin, RefreshCandidates candidates,
            EntityRefresher refresher, LoaderProperties properties, ObjectProvider<ObservationRegistry> observations) {
        return new BackgroundRefresh(admin, candidates, refresher, properties, Clock.systemUTC(),
                observations.getIfAvailable(() -> ObservationRegistry.NOOP));
    }

    /** Refuses a setup that would not work as the platform promises; see {@link LoaderSetupCheck}. */
    @Bean
    LoaderSetupCheck dataPlatformLoaderSetupCheck(LoaderProperties properties, Environment environment,
            ConnectionFactory connectionFactory, EntityLoader<?> loader) {
        return new LoaderSetupCheck(properties, environment, connectionFactory, loader);
    }

    /** Checks that the bootstrap created this loader's queues; stops the startup if not. */
    @Bean
    TopologyVerifier dataPlatformTopologyVerifier(AmqpAdmin admin, LoaderProperties properties) {
        return new TopologyVerifier(admin, properties);
    }
}
