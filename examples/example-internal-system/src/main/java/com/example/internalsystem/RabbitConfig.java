package com.example.internalsystem;

import com.example.dataplatform.events.Topology;

import org.springframework.amqp.core.Exchange;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class RabbitConfig {

    /**
     * The publisher only declares the exchange it publishes to. Queues belong to the
     * platform and are declared by the loader.
     */
    @Bean
    Exchange changeExchange(@Value("${dataplatform.system}") String system) {
        return ExchangeBuilder.topicExchange(Topology.exchange(system)).durable(true).build();
    }
}
