package com.example.dataplatform.loader.autoconfigure;

import java.util.List;

import com.example.dataplatform.loader.LoaderProperties;
import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.ShutdownSignalException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitOperations;
import org.springframework.beans.factory.SmartInitializingSingleton;

/**
 * Checks at startup that the RabbitMQ topology this loader consumes exists, and was created
 * with the arguments this loader's configuration needs, when the loader does not declare it
 * itself ({@code dataplatform.loader.declare-topology=false}, the default). The topology is
 * created by the broker's bootstrap, before loaders and internal systems are deployed, so no
 * event can be published before its queue exists.
 * <p>
 * Runs before the listener containers start. For each queue, a passive declare tests that it
 * exists, without creating it. A second declare with the arguments of {@link LoaderQueues}
 * then changes nothing when they match, and is refused by RabbitMQ when the bootstrap created
 * the queue with other arguments (retry settings, dead-lettering, single active consumer).
 * Either problem stops the startup with a message that says what to do.
 */
class TopologyVerifier implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(TopologyVerifier.class);

    private static final int NOT_FOUND = 404;
    private static final int PRECONDITION_FAILED = 406;

    private static final String SEE_README = "Loaders don't create the RabbitMQ topology: it is part of the broker's "
            + "bootstrap, applied before loaders and internal systems are deployed (see the README, 'RabbitMQ "
            + "topology'). For local development without the bootstrap, set dataplatform.loader.declare-topology=true.";

    private final RabbitOperations rabbit;
    private final LoaderProperties properties;

    TopologyVerifier(RabbitOperations rabbit, LoaderProperties properties) {
        this.rabbit = rabbit;
        this.properties = properties;
    }

    @Override
    public void afterSingletonsInstantiated() {
        List<Queue> queues = List.of(LoaderQueues.entityQueue(properties), LoaderQueues.deadLetterQueue(properties));
        for (Queue queue : queues) {
            verify(queue);
        }
        log.info("RabbitMQ topology present: {}", String.join(", ", queues.stream().map(Queue::getName).toList()));
    }

    private void verify(Queue queue) {
        String name = queue.getName();
        try {
            rabbit.execute(channel -> channel.queueDeclarePassive(name));
        }
        catch (AmqpException ex) {
            if (replyCode(ex) == NOT_FOUND) {
                throw new IllegalStateException("Queue " + name + " does not exist. " + SEE_README, ex);
            }
            throw ex;
        }
        try {
            rabbit.execute(channel -> channel.queueDeclare(name, queue.isDurable(), queue.isExclusive(),
                    queue.isAutoDelete(), queue.getArguments()));
        }
        catch (AmqpException ex) {
            if (replyCode(ex) == PRECONDITION_FAILED) {
                throw new IllegalStateException("Queue " + name + " was created with other arguments than this "
                        + "loader's configuration needs (" + replyText(ex) + "). Expected: " + queue.getArguments()
                        + ". Correct the broker's bootstrap, or the loader's dataplatform.loader.retry.* and "
                        + "sequential settings; RabbitMQ only applies queue arguments when it creates a queue, so "
                        + "changing them means recreating the queue. " + SEE_README, ex);
            }
            throw ex;
        }
    }

    private static int replyCode(Throwable ex) {
        AMQP.Channel.Close close = channelClose(ex);
        return close == null ? -1 : close.getReplyCode();
    }

    private static String replyText(Throwable ex) {
        AMQP.Channel.Close close = channelClose(ex);
        return close == null ? ex.getMessage() : close.getReplyText();
    }

    private static AMQP.Channel.Close channelClose(Throwable ex) {
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof ShutdownSignalException signal && !signal.isHardError()
                    && signal.getReason() instanceof AMQP.Channel.Close close) {
                return close;
            }
        }
        return null;
    }
}
