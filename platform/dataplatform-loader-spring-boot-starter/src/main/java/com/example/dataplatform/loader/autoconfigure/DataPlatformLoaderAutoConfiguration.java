package com.example.dataplatform.loader.autoconfigure;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.example.dataplatform.events.Topology;
import com.example.dataplatform.loader.ChangeEventMessageListener;
import com.example.dataplatform.loader.ChangeEventProcessor;
import com.example.dataplatform.loader.DeadLetterRecoverer;
import com.example.dataplatform.loader.DocumentStore;
import com.example.dataplatform.loader.ElasticsearchDocumentStore;
import com.example.dataplatform.loader.EntityLoader;
import com.example.dataplatform.loader.EntityLoaderRegistry;
import com.example.dataplatform.loader.LoaderProperties;
import com.example.dataplatform.loader.UnprocessableEventException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Declarable;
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
import org.springframework.core.io.ResourceLoader;

/**
 * Wires a loader application: every {@link EntityLoader} bean gets a durable queue bound to
 * the system's exchange, a dead-letter queue, and an Elasticsearch index.
 */
@AutoConfiguration
@ConditionalOnClass({ RabbitTemplate.class, ElasticsearchClient.class })
@EnableConfigurationProperties(LoaderProperties.class)
public class DataPlatformLoaderAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(DataPlatformLoaderAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    EntityLoaderRegistry entityLoaderRegistry(LoaderProperties properties, ObjectProvider<EntityLoader<?>> loaders) {
        EntityLoaderRegistry registry = new EntityLoaderRegistry(properties, loaders.orderedStream().toList());
        if (registry.entityTypes().isEmpty()) {
            log.warn("No EntityLoader beans found; this loader will not consume any events");
        }
        return registry;
    }

    @Bean
    @ConditionalOnMissingBean
    DocumentStore dataPlatformDocumentStore(ElasticsearchClient client, EntityLoaderRegistry registry,
            ResourceLoader resourceLoader) {
        return new ElasticsearchDocumentStore(client, registry, resourceLoader);
    }

    @Bean
    @ConditionalOnMissingBean
    ChangeEventProcessor changeEventProcessor(EntityLoaderRegistry registry, DocumentStore store) {
        return new ChangeEventProcessor(registry, store);
    }

    @Bean
    @ConditionalOnMissingBean
    ChangeEventMessageListener changeEventMessageListener(JsonMapper jsonMapper, ChangeEventProcessor processor) {
        return new ChangeEventMessageListener(jsonMapper, processor);
    }

    /**
     * Registers one listener container consuming the queues of all entity types. Container
     * settings (concurrency, prefetch, retry) come from Spring Boot's
     * {@code rabbitListenerContainerFactory}.
     */
    @Bean
    RabbitListenerConfigurer dataPlatformListenerConfigurer(EntityLoaderRegistry registry,
            ChangeEventMessageListener listener) {
        return registrar -> {
            if (registry.entityTypes().isEmpty()) {
                return;
            }
            SimpleRabbitListenerEndpoint endpoint = new SimpleRabbitListenerEndpoint();
            endpoint.setId("dataplatform-" + registry.system());
            endpoint.setQueueNames(registry.entityTypes().stream().map(registry::queueName).toArray(String[]::new));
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
    MessageRecoverer dataPlatformMessageRecoverer(RabbitTemplate rabbitTemplate, EntityLoaderRegistry registry) {
        return new DeadLetterRecoverer(rabbitTemplate, registry.system());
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
     * Declares the topology described in {@link Topology}. Queues are quorum queues
     * (replicated and durable) and dead-letter to {@code <queue>.dlq} once retries are
     * exhausted. The broker-side delivery limit is a safety net that stops a failing message
     * from being redelivered forever, even when no listener retry is configured.
     */
    @Bean
    @ConditionalOnProperty(prefix = "dataplatform.loader", name = "declare-topology", matchIfMissing = true)
    Declarables dataPlatformTopology(EntityLoaderRegistry registry, LoaderProperties properties) {
        String system = registry.system();
        Exchange exchange = ExchangeBuilder.topicExchange(Topology.exchange(system)).durable(true).build();
        Exchange deadLetterExchange = ExchangeBuilder.directExchange(Topology.deadLetterExchange(system))
                .durable(true).build();

        List<Declarable> declarables = new ArrayList<>(List.of(exchange, deadLetterExchange));
        for (String entityType : registry.entityTypes()) {
            String dlqName = Topology.deadLetterQueue(system, entityType);
            Queue queue = QueueBuilder.durable(Topology.queue(system, entityType))
                    .quorum()
                    .deliveryLimit(properties.deliveryLimit())
                    .deadLetterExchange(Topology.deadLetterExchange(system))
                    .deadLetterRoutingKey(dlqName)
                    .build();
            Queue deadLetterQueue = QueueBuilder.durable(dlqName).quorum().build();
            declarables.add(queue);
            declarables.add(deadLetterQueue);
            declarables.add(BindingBuilder.bind(queue).to(exchange).with(Topology.routingKey(entityType)).noargs());
            declarables.add(BindingBuilder.bind(deadLetterQueue).to(deadLetterExchange).with(dlqName).noargs());
        }
        return new Declarables(declarables);
    }
}
