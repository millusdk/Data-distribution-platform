package com.example.dataplatform.loader.autoconfigure;

import java.util.Map;

import com.example.dataplatform.loader.DeadLetterPublisher;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Turns on correlated publisher confirms and publisher returns for the loader's RabbitMQ
 * connection: {@link DeadLetterPublisher} needs them to know that RabbitMQ has each dead letter
 * before the original message is acknowledged.
 * <p>
 * Added as the last property source, so any configuration wins over it; the
 * {@link DeadLetterPublisher} bean stops the startup if the configuration turns them off.
 */
public class PublisherConfirmDefaults implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE = "dataplatformLoaderDefaults";

    static final String CONFIRM_TYPE = "spring.rabbitmq.publisher-confirm-type";
    static final String RETURNS = "spring.rabbitmq.publisher-returns";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE,
                Map.of(CONFIRM_TYPE, "correlated", RETURNS, "true")));
    }
}
