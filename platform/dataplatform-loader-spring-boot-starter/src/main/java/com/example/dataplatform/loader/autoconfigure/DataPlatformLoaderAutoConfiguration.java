package com.example.dataplatform.loader.autoconfigure;

import java.util.List;
import java.util.function.Predicate;
import java.util.function.Supplier;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.example.dataplatform.events.Topology;
import com.example.dataplatform.loader.ChangeEventMessageListener;
import com.example.dataplatform.loader.ChangeEventProcessor;
import com.example.dataplatform.loader.DeadLetterRecoverer;
import com.example.dataplatform.loader.DocumentStore;
import com.example.dataplatform.loader.ElasticsearchDocumentStore;
import com.example.dataplatform.loader.EntityLoader;
import com.example.dataplatform.loader.HttpJsonEntityLoader;
import com.example.dataplatform.loader.LoaderProperties;
import com.example.dataplatform.loader.UnprocessableEventException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Exchange;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.rabbit.annotation.RabbitListenerConfigurer;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerEndpoint;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.rabbitmq.autoconfigure.RabbitListenerRetrySettingsCustomizer;
import org.springframework.context.annotation.Bean;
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

    private static final Logger log = LoggerFactory.getLogger(DataPlatformLoaderAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    DocumentStore dataPlatformDocumentStore(ElasticsearchClient client) {
        return new ElasticsearchDocumentStore(client);
    }

    /**
     * Uses the application's {@link EntityLoader} bean if it has one, otherwise an
     * {@link HttpJsonEntityLoader} for {@code dataplatform.loader.source-url}.
     */
    @Bean
    @ConditionalOnMissingBean
    ChangeEventProcessor changeEventProcessor(LoaderProperties properties, ObjectProvider<EntityLoader<?>> loaderBeans,
            ObjectProvider<RestClient.Builder> restClientBuilder, JsonMapper jsonMapper, DocumentStore store) {
        EntityLoader<?> loader = resolveLoader(properties, loaderBeans.orderedStream().toList(),
                () -> new HttpJsonEntityLoader(restClientBuilder.getIfAvailable(RestClient::builder).build(),
                        properties.sourceUrl(), jsonMapper));
        log.info("Loading {} of system '{}' from queue {} into index {}", properties.entityType(),
                properties.system(), properties.queueName(), properties.indexName());
        return new ChangeEventProcessor(properties, loader, store);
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

    @Bean
    @ConditionalOnMissingBean
    ChangeEventMessageListener changeEventMessageListener(JsonMapper jsonMapper, ChangeEventProcessor processor) {
        return new ChangeEventMessageListener(jsonMapper, processor);
    }

    /**
     * Registers the listener container consuming the loader's queue. Container settings
     * (concurrency, prefetch, retry) come from Spring Boot's
     * {@code rabbitListenerContainerFactory}.
     */
    @Bean
    RabbitListenerConfigurer dataPlatformListenerConfigurer(LoaderProperties properties,
            ChangeEventMessageListener listener) {
        return registrar -> {
            SimpleRabbitListenerEndpoint endpoint = new SimpleRabbitListenerEndpoint();
            endpoint.setId("dataplatform-" + properties.system() + "-" + properties.entityType());
            endpoint.setQueueNames(properties.queueName());
            endpoint.setMessageListener(listener);
            registrar.registerEndpoint(endpoint);
        };
    }

    /**
     * Used by the listener retry once an event fails for good: moves it to its dead-letter
     * queue with the reason in headers and logs a single line.
     */
    @Bean
    @ConditionalOnMissingBean
    MessageRecoverer dataPlatformMessageRecoverer(RabbitTemplate rabbitTemplate, LoaderProperties properties) {
        return new DeadLetterRecoverer(rabbitTemplate, properties.system());
    }

    /**
     * Events that can never succeed ({@link UnprocessableEventException}, or any
     * {@link AmqpRejectAndDontRequeueException}) skip the listener retries and go straight to
     * the dead-letter queue. Other failures are retried as configured in
     * {@code spring.rabbitmq.listener.simple.retry.*}.
     */
    @Bean
    RabbitListenerRetrySettingsCustomizer dataPlatformRetrySettingsCustomizer() {
        return settings -> {
            Predicate<Throwable> existing = settings.getExceptionPredicate();
            Predicate<Throwable> retryable = ex -> !isRejection(ex);
            settings.setExceptionPredicate(existing != null ? existing.and(retryable) : retryable);
        };
    }

    private static boolean isRejection(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof AmqpRejectAndDontRequeueException) {
                return true;
            }
        }
        return false;
    }

    /**
     * Declares the loader's part of the topology described in {@link Topology}: the system's
     * exchanges (shared with the system's other loaders; declaring them again is a no-op), and
     * the entity type's queue and dead-letter queue. Queues are quorum queues (replicated and
     * durable) and dead-letter to {@code <queue>.dlq} once retries are exhausted. The
     * broker-side delivery limit is a safety net that stops a failing message from being
     * redelivered forever, even when no listener retry is configured.
     */
    @Bean
    @ConditionalOnProperty(prefix = "dataplatform.loader", name = "declare-topology", matchIfMissing = true)
    Declarables dataPlatformTopology(LoaderProperties properties) {
        String system = properties.system();
        String entityType = properties.entityType();
        Exchange exchange = ExchangeBuilder.topicExchange(Topology.exchange(system)).durable(true).build();
        Exchange deadLetterExchange = ExchangeBuilder.directExchange(Topology.deadLetterExchange(system))
                .durable(true).build();

        String dlqName = Topology.deadLetterQueue(system, entityType);
        Queue queue = QueueBuilder.durable(properties.queueName())
                .quorum()
                .deliveryLimit(properties.deliveryLimit())
                .deadLetterExchange(Topology.deadLetterExchange(system))
                .deadLetterRoutingKey(dlqName)
                .build();
        Queue deadLetterQueue = QueueBuilder.durable(dlqName).quorum().build();
        return new Declarables(
                exchange,
                deadLetterExchange,
                queue,
                deadLetterQueue,
                BindingBuilder.bind(queue).to(exchange).with(Topology.routingKey(entityType)).noargs(),
                BindingBuilder.bind(deadLetterQueue).to(deadLetterExchange).with(dlqName).noargs());
    }
}
