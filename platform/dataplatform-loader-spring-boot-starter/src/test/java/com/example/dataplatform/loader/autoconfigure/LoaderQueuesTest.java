package com.example.dataplatform.loader.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;

import com.example.dataplatform.loader.LoaderProperties;
import org.junit.jupiter.api.Test;

import org.springframework.amqp.core.Queue;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class LoaderQueuesTest {

    @Test
    void entityQueueHasRetryAndDeadLetterArguments() {
        Queue queue = LoaderQueues.entityQueue(bind(Map.of()));

        assertThat(queue.getName()).isEqualTo("dp.crm.customer");
        assertThat(queue.isDurable()).isTrue();
        assertThat(queue.getArguments()).isEqualTo(Map.of(
                "x-queue-type", "quorum",
                "x-delivery-limit", 5,
                "x-delayed-retry-type", "failed",
                "x-delayed-retry-min", 60_000L,
                "x-delayed-retry-max", 300_000L,
                "x-dead-letter-exchange", "dp.crm.dlx",
                "x-dead-letter-routing-key", "dp.crm.customer.dlq"));
    }

    @Test
    void sequentialAddsSingleActiveConsumer() {
        Queue queue = LoaderQueues.entityQueue(bind(Map.of("dataplatform.loader.sequential", "true")));

        assertThat(queue.getArguments()).containsEntry("x-single-active-consumer", true);
    }

    @Test
    void deadLetterQueueIsAPlainQuorumQueue() {
        Queue queue = LoaderQueues.deadLetterQueue(bind(Map.of("dataplatform.loader.sequential", "true")));

        assertThat(queue.getName()).isEqualTo("dp.crm.customer.dlq");
        assertThat(queue.getArguments()).isEqualTo(Map.of("x-queue-type", "quorum"));
    }

    private static LoaderProperties bind(Map<String, String> extra) {
        Map<String, String> values = new HashMap<>(Map.of(
                "dataplatform.loader.system", "crm",
                "dataplatform.loader.entity-type", "customer"));
        values.putAll(extra);
        return new Binder(new MapConfigurationPropertySource(values))
                .bind("dataplatform.loader", LoaderProperties.class).get();
    }
}
