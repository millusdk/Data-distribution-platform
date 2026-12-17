package com.example.dataplatform.loader.autoconfigure;

import java.util.ArrayList;
import java.util.List;

import com.example.dataplatform.loader.ChangeEventMessageListener;
import com.example.dataplatform.loader.DeadLetterPublisher;
import com.example.dataplatform.loader.EntityLoader;
import com.example.dataplatform.loader.HttpJsonEntityLoader;
import com.example.dataplatform.loader.LoaderProperties;

import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;

/**
 * Refuses to start a loader whose setup would quietly work differently from what the platform
 * promises. All such rules are here, so this class is the list of what a loader won't start
 * with:
 * <ul>
 * <li>Spring's in-process listener retry ({@value #LISTENER_RETRY_PROPERTY}): loaders retry
 * through the broker ({@link LoaderProperties.Retry}), and Spring's retry would retry on top of
 * that.</li>
 * <li>Spring AMQP's listener observation ({@value #LISTENER_OBSERVATION_PROPERTY}): it would
 * continue the publisher's trace, while loaders start a new trace per event (see
 * {@link ChangeEventMessageListener}).</li>
 * <li>A RabbitMQ connection without correlated publisher confirms and publisher returns: the
 * {@link DeadLetterPublisher} needs them to know RabbitMQ has a dead letter before it
 * acknowledges the original. {@link PublisherConfirmDefaults} turns them on unless the
 * configuration turns them off.</li>
 * <li>A {@code source-url} next to an {@link EntityLoader} bean of the application's own: only
 * one of them can fetch the entities.</li>
 * </ul>
 * Every broken rule is reported in one message. Missing or invalid {@code dataplatform.loader.*}
 * values are reported earlier, when {@link LoaderProperties} is bound, and missing queues by
 * {@link TopologyVerifier}.
 */
class LoaderSetupCheck implements InitializingBean {

    static final String LISTENER_RETRY_PROPERTY = "spring.rabbitmq.listener.simple.retry.enabled";
    static final String LISTENER_OBSERVATION_PROPERTY = "spring.rabbitmq.listener.simple.observation-enabled";

    private final LoaderProperties properties;
    private final Environment environment;
    private final ConnectionFactory connectionFactory;
    private final EntityLoader<?> loader;

    LoaderSetupCheck(LoaderProperties properties, Environment environment, ConnectionFactory connectionFactory,
            EntityLoader<?> loader) {
        this.properties = properties;
        this.environment = environment;
        this.connectionFactory = connectionFactory;
        this.loader = loader;
    }

    @Override
    public void afterPropertiesSet() {
        List<String> problems = new ArrayList<>();
        if (environment.getProperty(LISTENER_RETRY_PROPERTY, Boolean.class, false)) {
            problems.add("Remove '" + LISTENER_RETRY_PROPERTY + "': loaders retry failed events through the broker, "
                    + "configured with 'dataplatform.loader.retry.*'");
        }
        if (environment.getProperty(LISTENER_OBSERVATION_PROPERTY, Boolean.class, false)) {
            problems.add("Remove '" + LISTENER_OBSERVATION_PROPERTY + "': loaders start a new trace for each event "
                    + "and do not continue the publisher's trace");
        }
        if (!connectionFactory.isPublisherConfirms() || !connectionFactory.isPublisherReturns()) {
            problems.add("Loaders need correlated publisher confirms and publisher returns, to know that RabbitMQ "
                    + "has each dead letter before they acknowledge the original. Remove "
                    + "spring.rabbitmq.publisher-confirm-type and spring.rabbitmq.publisher-returns, or set them to "
                    + "correlated and true.");
        }
        if (properties.sourceUrl() != null && !(loader instanceof HttpJsonEntityLoader)) {
            problems.add("Configure either 'dataplatform.loader.source-url' or an EntityLoader bean, not both (found "
                    + loader.getClass().getName() + ")");
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException("This loader can't start:\n  - " + String.join("\n  - ", problems));
        }
    }
}
