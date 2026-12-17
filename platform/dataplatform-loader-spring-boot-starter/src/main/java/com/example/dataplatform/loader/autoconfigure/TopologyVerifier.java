package com.example.dataplatform.loader.autoconfigure;

import java.util.List;

import com.example.dataplatform.events.Topology;
import com.example.dataplatform.loader.LoaderProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.beans.factory.SmartInitializingSingleton;

/**
 * Checks at startup that the queues this loader consumes exist. Loaders never create the
 * RabbitMQ topology: the broker's bootstrap does, before loaders and internal systems are
 * deployed, so no event can be published before its queue exists.
 * <p>
 * Runs before the listener containers start; a missing queue stops the startup with a message
 * that says what to do.
 * <p>
 * Only existence is checked, not how the queues are configured. Outside local development,
 * RabbitMQ is configured by the hosting provider, which may set retry, dead-lettering and limits
 * as queue arguments or as policies; neither is visible to a loader alone. The settings the
 * README lists for the hand-over (in particular single active consumer for a sequential loader)
 * are the hosting provider's responsibility.
 */
class TopologyVerifier implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(TopologyVerifier.class);

    private static final String SEE_README = "Loaders don't create the RabbitMQ topology: it is part of the broker's "
            + "bootstrap, applied before loaders and internal systems are deployed (see the README, 'RabbitMQ "
            + "topology').";

    private final AmqpAdmin admin;
    private final LoaderProperties properties;

    TopologyVerifier(AmqpAdmin admin, LoaderProperties properties) {
        this.admin = admin;
        this.properties = properties;
    }

    @Override
    public void afterSingletonsInstantiated() {
        List<String> queues = List.of(properties.queueName(), Topology.deadLetterQueue(properties.queueName()));
        for (String queue : queues) {
            if (admin.getQueueInfo(queue) == null) {
                throw new IllegalStateException("Queue " + queue + " does not exist. " + SEE_README);
            }
        }
        log.info("RabbitMQ topology present: {}", String.join(", ", queues));
    }
}
