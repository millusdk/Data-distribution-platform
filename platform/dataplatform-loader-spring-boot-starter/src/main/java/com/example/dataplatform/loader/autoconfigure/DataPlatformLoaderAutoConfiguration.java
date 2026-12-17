package com.example.dataplatform.loader.autoconfigure;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import io.micrometer.observation.ObservationRegistry;
import com.example.dataplatform.events.Topology;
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
import com.example.dataplatform.loader.SourceAuthentication;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Exchange;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.annotation.RabbitListenerConfigurer;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerEndpoint;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.web.client.RestClient;

/**
 * Wires a loader application. A loader handles exactly one entity type of one internal
 * system: it consumes the queue {@code dp.<system>.<entityType>} (declared together with its
 * dead-letter queue) and writes to one Elasticsearch index alias.
 */
@AutoConfiguration
@ConditionalOnClass({ RabbitTemplate.class, ElasticsearchClient.class })
@EnableConfigurationProperties(LoaderProperties.class)
public class DataPlatformLoaderAutoConfiguration {

    /** Spring's in-process listener retry, which loaders don't use (see {@link LoaderProperties.Retry}). */
    static final String LISTENER_RETRY_PROPERTY = "spring.rabbitmq.listener.simple.retry.enabled";

    /**
     * Spring AMQP's listener observation, which would continue the publisher's trace. Loaders
     * start a new trace per event instead (see {@link ChangeEventMessageListener}).
     */
    static final String LISTENER_OBSERVATION_PROPERTY = "spring.rabbitmq.listener.simple.observation-enabled";

    private static final Logger log = LoggerFactory.getLogger(DataPlatformLoaderAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    DocumentStore dataPlatformDocumentStore(ElasticsearchClient client, JsonMapper jsonMapper) {
        return new ElasticsearchDocumentStore(client, jsonMapper, Clock.systemUTC());
    }

    /**
     * Uses the application's {@link EntityLoader} bean if it has one, otherwise an
     * {@link HttpJsonEntityLoader} for {@code dataplatform.loader.source-url}.
     */
    @Bean
    @ConditionalOnMissingBean
    ChangeEventProcessor changeEventProcessor(LoaderProperties properties, ObjectProvider<EntityLoader<?>> loaderBeans,
            ObjectProvider<RestClient.Builder> restClientBuilder,
            ObjectProvider<ClientHttpRequestFactoryBuilder<?>> requestFactoryBuilder,
            ObjectProvider<HttpClientSettings> httpClientSettings, ObjectProvider<SslBundles> sslBundles,
            JsonMapper jsonMapper, DocumentStore store, DocumentValidator validator) {
        EntityLoader<?> loader = resolveLoader(properties, loaderBeans.orderedStream().toList(),
                () -> httpLoader(properties, restClientBuilder.getIfAvailable(RestClient::builder),
                        requestFactoryBuilder.getIfAvailable(ClientHttpRequestFactoryBuilder::detect),
                        httpClientSettings.getIfAvailable(HttpClientSettings::defaults), sslBundles.getIfAvailable(),
                        jsonMapper));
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
     * The configuration-only loader. Its request factory starts from the application's HTTP
     * client settings ({@code spring.http.clients.*}, e.g. an SSL bundle) with the loader's own
     * timeouts, so a source that doesn't answer can't hold a consumer thread for minutes.
     */
    static HttpJsonEntityLoader httpLoader(LoaderProperties properties, RestClient.Builder builder,
            ClientHttpRequestFactoryBuilder<?> requestFactoryBuilder, HttpClientSettings settings,
            SslBundles sslBundles, JsonMapper jsonMapper) {
        LoaderProperties.Http http = properties.http();
        HttpClientSettings loaderSettings = settings.withTimeouts(http.connectTimeout(), http.readTimeout());
        builder.requestFactory(requestFactoryBuilder.build(loaderSettings));
        LoaderProperties.Auth auth = properties.auth();
        switch (auth.type()) {
            case NONE -> { }
            case BASIC -> builder.requestInterceptor(SourceAuthentication.basic(auth.basic()));
            case OAUTH2 -> {
                if (sslBundles == null) {
                    throw new IllegalStateException("dataplatform.loader.auth.type=oauth2 needs SSL bundles "
                            + "(spring.ssl.bundle.*) for the client certificate");
                }
                // The client certificate is presented only to the token endpoint
                HttpClientSettings tokenSettings = HttpClientSettings.ofSslBundle(
                        sslBundles.getBundle(auth.oauth2().sslBundle()))
                        .withTimeouts(http.connectTimeout(), http.readTimeout());
                builder.requestInterceptor(SourceAuthentication.oauth2(auth.oauth2(),
                        requestFactoryBuilder.build(tokenSettings)));
            }
        }
        if (auth.type() != LoaderProperties.Auth.Type.NONE && properties.sourceUrl().startsWith("http://")) {
            log.warn("Sending {} credentials to {} without TLS", auth.type().name().toLowerCase(Locale.ROOT),
                    properties.sourceUrl());
        }
        log.info("Fetching from {} (authentication {}, connect timeout {}, read timeout {}, at most {})",
                properties.sourceUrl(), auth.type().name().toLowerCase(Locale.ROOT), http.connectTimeout(),
                http.readTimeout(), http.maxResponseSize());
        return new HttpJsonEntityLoader(builder.build(), properties.sourceUrl(), jsonMapper,
                (int) http.maxResponseSize().toBytes());
    }

    static EntityLoader<?> resolveLoader(LoaderProperties properties, List<EntityLoader<?>> beans,
            Supplier<EntityLoader<?>> httpLoader) {
        if (beans.size() > 1) {
            throw new IllegalStateException("A loader handles one entity type, but found " + beans.size()
                    + " EntityLoader beans: " + beans.stream().map(b -> b.getClass().getName()).toList());
        }
        if (beans.size() == 1 && properties.sourceUrl() != null) {
            throw new IllegalStateException("Configure either 'dataplatform.loader.source-url' or an EntityLoader "
                    + "bean, not both (found " + beans.get(0).getClass().getName() + ")");
        }
        if (beans.size() == 1) {
            return beans.get(0);
        }
        if (properties.sourceUrl() == null) {
            throw new IllegalStateException("Property 'dataplatform.loader.source-url' must be set (or provide an "
                    + "EntityLoader bean) for entity type '" + properties.entityType() + "'");
        }
        return httpLoader.get();
    }

    /**
     * Moves events that failed for good to their dead-letter queue, with the reason in
     * headers, and logs a single line.
     */
    @Bean
    @ConditionalOnMissingBean
    DeadLetterPublisher dataPlatformDeadLetterPublisher(ConnectionFactory connectionFactory,
            LoaderProperties properties) {
        if (!connectionFactory.isPublisherConfirms() || !connectionFactory.isPublisherReturns()) {
            throw new IllegalStateException("Loaders need correlated publisher confirms and publisher returns, to "
                    + "know that RabbitMQ has each dead letter before they acknowledge the original. Remove "
                    + "spring.rabbitmq.publisher-confirm-type and spring.rabbitmq.publisher-returns, or set them to "
                    + "correlated and true.");
        }
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMandatory(true);
        return new DeadLetterPublisher(template, properties.retry().deadLetterConfirmTimeout());
    }

    /**
     * Turns on correlated publisher confirms and publisher returns for the loader's RabbitMQ
     * connection, which {@link DeadLetterPublisher} needs. Simple confirms can't be combined
     * with that and stop the startup.
     */
    @Bean
    static BeanPostProcessor dataPlatformPublisherConfirms() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String beanName) {
                if (bean instanceof CachingConnectionFactory connectionFactory) {
                    if (connectionFactory.isSimplePublisherConfirms()) {
                        throw new IllegalStateException("Loaders need correlated publisher confirms, but "
                                + "spring.rabbitmq.publisher-confirm-type is simple");
                    }
                    connectionFactory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
                    connectionFactory.setPublisherReturns(true);
                }
                return bean;
            }
        };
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
     * {@link LoaderProperties.Retry}). Spring's in-process listener retry would retry on top of
     * that, so it must stay disabled.
     * <p>
     * With {@code dataplatform.loader.sequential=true}, the container has exactly one consumer,
     * whatever the concurrency settings say.
     */
    @Bean
    RabbitListenerConfigurer dataPlatformListenerConfigurer(LoaderProperties properties,
            ChangeEventMessageListener listener, Environment environment) {
        if (environment.getProperty(LISTENER_RETRY_PROPERTY, Boolean.class, false)) {
            throw new IllegalStateException("Remove '" + LISTENER_RETRY_PROPERTY + "': loaders retry failed events "
                    + "through the broker, configured with 'dataplatform.loader.retry.*'");
        }
        if (environment.getProperty(LISTENER_OBSERVATION_PROPERTY, Boolean.class, false)) {
            throw new IllegalStateException("Remove '" + LISTENER_OBSERVATION_PROPERTY + "': loaders start a new "
                    + "trace for each event and do not continue the publisher's trace");
        }
        return registrar -> {
            SimpleRabbitListenerEndpoint endpoint = new SimpleRabbitListenerEndpoint();
            endpoint.setId("dataplatform-" + properties.system() + "-" + properties.entityType());
            endpoint.setQueueNames(properties.queueName());
            endpoint.setAckMode(AcknowledgeMode.MANUAL);
            endpoint.setMessageListener(listener);
            if (properties.sequential()) {
                // One consumer thread; the queue's single active consumer keeps other replicas
                // of this loader on standby (see LoaderQueues)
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

    /** Gauges of the messages in the loader's queue and dead-letter queue, checked every 30 seconds. */
    @Bean
    QueueDepthGauges dataPlatformQueueDepthGauges(RabbitTemplate rabbitTemplate, LoaderProperties properties) {
        return new QueueDepthGauges(rabbitTemplate, properties, Duration.ofSeconds(30));
    }

    /** Refreshes the oldest documents while the queue is empty, see {@link LoaderProperties.Refresh}. */
    @Bean
    @ConditionalOnProperty(prefix = "dataplatform.loader.refresh", name = "enabled", havingValue = "true",
            matchIfMissing = true)
    BackgroundRefresh dataPlatformBackgroundRefresh(RabbitTemplate rabbitTemplate, RefreshCandidates candidates,
            EntityRefresher refresher, LoaderProperties properties, ObjectProvider<ObservationRegistry> observations) {
        return new BackgroundRefresh(rabbitTemplate, candidates, refresher, properties, Clock.systemUTC(),
                observations.getIfAvailable(() -> ObservationRegistry.NOOP));
    }

    /** Checks that the bootstrap created this loader's queues; stops the startup if not. */
    @Bean
    @ConditionalOnProperty(prefix = "dataplatform.loader", name = "declare-topology", havingValue = "false",
            matchIfMissing = true)
    TopologyVerifier dataPlatformTopologyVerifier(RabbitTemplate rabbitTemplate, LoaderProperties properties) {
        return new TopologyVerifier(rabbitTemplate, properties);
    }

    /**
     * Declares the loader's part of the topology described in {@link Topology}: the system's
     * exchanges (shared with the system's other loaders; declaring them again is a no-op), and
     * the entity type's queue and dead-letter queue, as described in {@link LoaderQueues}.
     * <p>
     * Only with {@code declare-topology=true}, for local development: normally the broker's
     * bootstrap creates exactly this topology, and {@link TopologyVerifier} checks it.
     */
    @Bean
    @ConditionalOnProperty(prefix = "dataplatform.loader", name = "declare-topology", havingValue = "true")
    Declarables dataPlatformTopology(LoaderProperties properties) {
        String system = properties.system();
        String entityType = properties.entityType();
        Exchange exchange = ExchangeBuilder.topicExchange(Topology.exchange(system)).durable(true).build();
        Exchange deadLetterExchange = ExchangeBuilder.directExchange(Topology.deadLetterExchange(system))
                .durable(true).build();

        String dlqName = Topology.deadLetterQueue(system, entityType);
        Queue queue = LoaderQueues.entityQueue(properties);
        Queue deadLetterQueue = LoaderQueues.deadLetterQueue(properties);
        return new Declarables(
                exchange,
                deadLetterExchange,
                queue,
                deadLetterQueue,
                BindingBuilder.bind(queue).to(exchange).with(Topology.routingKey(entityType)).noargs(),
                BindingBuilder.bind(deadLetterQueue).to(deadLetterExchange).with(dlqName).noargs());
    }
}
