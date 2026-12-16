package com.example.dataplatform.loader.autoconfigure;

import com.example.dataplatform.events.Topology;
import com.example.dataplatform.loader.LoaderProperties;

import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;

/**
 * The queues a loader consumes, with the arguments its configuration needs. Used both to declare
 * them ({@code declare-topology=true}) and to check that the broker's bootstrap created them the
 * same way ({@link TopologyVerifier}).
 * <p>
 * The entity type's queue uses delayed retry (RabbitMQ 4.3): a message the loader rejects after
 * its n-th failed attempt is held for {@code min(n × base-delay, max-delay)} before it is
 * delivered again. The delivery limit dead-letters a message to {@code <queue>.dlq} once it has
 * failed more than {@code max-retries} times. Normally the loader dead-letters the message itself
 * on the last attempt, so it can add the reason; the limit covers a loader that stops without
 * answering. With {@code sequential=true}, the queue has a single active consumer: only one
 * consumer, across all replicas, gets messages; the others wait as standbys.
 */
final class LoaderQueues {

    private LoaderQueues() {
    }

    static Queue entityQueue(LoaderProperties properties) {
        LoaderProperties.Retry retry = properties.retry();
        QueueBuilder builder = QueueBuilder.durable(properties.queueName())
                .quorum()
                .deliveryLimit(retry.maxRetries())
                .withArgument("x-delayed-retry-type", "failed")
                .withArgument("x-delayed-retry-min", retry.baseDelay().toMillis())
                .withArgument("x-delayed-retry-max", retry.maxDelay().toMillis())
                .deadLetterExchange(Topology.deadLetterExchange(properties.system()))
                .deadLetterRoutingKey(deadLetterQueueName(properties));
        if (properties.sequential()) {
            builder.singleActiveConsumer();
        }
        return builder.build();
    }

    static Queue deadLetterQueue(LoaderProperties properties) {
        return QueueBuilder.durable(deadLetterQueueName(properties)).quorum().build();
    }

    private static String deadLetterQueueName(LoaderProperties properties) {
        return Topology.deadLetterQueue(properties.system(), properties.entityType());
    }
}
