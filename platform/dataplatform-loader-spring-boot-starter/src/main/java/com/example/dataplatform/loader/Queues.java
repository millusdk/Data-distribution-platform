package com.example.dataplatform.loader;

import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;

/** Asks RabbitMQ about the loader's queues. */
final class Queues {

    private Queues() {
    }

    /**
     * The messages waiting in {@code queue}; those a consumer has received but not yet
     * acknowledged are not counted.
     *
     * @throws IllegalStateException if the queue does not exist
     */
    static long messageCount(AmqpAdmin admin, String queue) {
        QueueInformation info = admin.getQueueInfo(queue);
        if (info == null) {
            throw new IllegalStateException("Queue " + queue + " does not exist");
        }
        return info.getMessageCount();
    }
}
