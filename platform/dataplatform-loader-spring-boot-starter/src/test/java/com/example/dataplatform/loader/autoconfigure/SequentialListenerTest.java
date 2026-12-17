package com.example.dataplatform.loader.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.example.dataplatform.loader.ChangeEventMessageListener;
import com.example.dataplatform.loader.LoaderProperties;
import com.example.dataplatform.loader.TestProperties;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerEndpoint;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpoint;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistrar;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * {@code dataplatform.loader.sequential=true} must give exactly one consumer, whatever Spring
 * Boot's listener concurrency settings say. (Other replicas are kept on standby by the queue's
 * single active consumer, which the broker's bootstrap sets; exclusive consumers don't work on
 * quorum queues.)
 */
class SequentialListenerTest {

    @Test
    void concurrentByDefault() {
        SimpleMessageListenerContainer container = container(null);

        assertThat(field(container, "concurrentConsumers")).isEqualTo(1);
        assertThat(field(container, "maxConcurrentConsumers")).isEqualTo(4);
        assertThat(field(container, "exclusive")).isEqualTo(false);
    }

    @Test
    void sequentialMeansOneConsumer() {
        SimpleMessageListenerContainer container = container("true");

        assertThat(field(container, "concurrentConsumers")).isEqualTo(1);
        assertThat(field(container, "maxConcurrentConsumers")).isEqualTo(1);
        assertThat(field(container, "exclusive")).isEqualTo(false);
    }

    /** Builds the container the way Spring Boot would, with max-concurrency 4 configured. */
    private static SimpleMessageListenerContainer container(String sequential) {
        LoaderProperties properties = TestProperties.loader("system", "crm", "entity-type", "customer",
                "sequential", sequential);

        RabbitListenerEndpointRegistrar registrar = mock(RabbitListenerEndpointRegistrar.class);
        new DataPlatformLoaderAutoConfiguration()
                .dataPlatformListenerConfigurer(properties, mock(ChangeEventMessageListener.class))
                .configureRabbitListeners(registrar);
        ArgumentCaptor<RabbitListenerEndpoint> endpoint = ArgumentCaptor.forClass(RabbitListenerEndpoint.class);
        verify(registrar).registerEndpoint(endpoint.capture());

        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(mock(ConnectionFactory.class));
        factory.setConcurrentConsumers(1);
        factory.setMaxConcurrentConsumers(4);
        factory.setPrefetchCount(10);
        return factory.createListenerContainer((SimpleRabbitListenerEndpoint) endpoint.getValue());
    }

    private static Object field(SimpleMessageListenerContainer container, String name) {
        return ReflectionTestUtils.getField(container, name);
    }
}
