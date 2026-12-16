package com.example.dataplatform.loader.autoconfigure;

import java.util.List;

import com.example.dataplatform.events.Topology;
import com.example.dataplatform.loader.LoaderProperties;
import com.rabbitmq.client.ShutdownSignalException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.connection.RabbitUtils;
import org.springframework.amqp.rabbit.core.RabbitOperations;
import org.springframework.beans.factory.SmartInitializingSingleton;

/**
 * Checks at startup that the RabbitMQ topology this loader consumes exists, when the loader
 * does not declare it itself ({@code dataplatform.loader.declare-topology=false}, the default).
 * The topology is created by the broker's bootstrap, before loaders and internal systems are
 * deployed, so no event can be published before its queue exists.
 * <p>
 * Runs before the listener containers start. A passive declare only tests that a queue
 * exists; it neither creates nor changes anything. A missing queue stops the startup with a
 * message that says what to do.
 */
class TopologyVerifier implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(TopologyVerifier.class);

    private final RabbitOperations rabbit;
    private final LoaderProperties properties;

    TopologyVerifier(RabbitOperations rabbit, LoaderProperties properties) {
        this.rabbit = rabbit;
        this.properties = properties;
    }

    @Override
    public void afterSingletonsInstantiated() {
        List<String> queues = List.of(properties.queueName(),
                Topology.deadLetterQueue(properties.system(), properties.entityType()));
        for (String queue : queues) {
            verify(queue);
        }
        log.info("RabbitMQ topology present: {}", String.join(", ", queues));
    }

    private void verify(String queue) {
        try {
            rabbit.execute(channel -> channel.queueDeclarePassive(queue));
        }
        catch (AmqpException ex) {
            if (isNotFound(ex)) {
                throw new IllegalStateException("Queue " + queue + " does not exist. Loaders don't create the "
                        + "RabbitMQ topology: it is part of the broker's bootstrap, applied before loaders and "
                        + "internal systems are deployed (see the README, 'RabbitMQ topology'). For local "
                        + "development without the bootstrap, set dataplatform.loader.declare-topology=true.", ex);
            }
            throw ex;
        }
    }

    private static boolean isNotFound(Throwable ex) {
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof ShutdownSignalException signal && RabbitUtils.isPassiveDeclarationChannelClose(signal)) {
                return true;
            }
        }
        return false;
    }
}
