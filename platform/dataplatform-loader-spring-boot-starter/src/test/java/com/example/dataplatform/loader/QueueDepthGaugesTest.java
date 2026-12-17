package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;

class QueueDepthGaugesTest {

    private final AmqpAdmin admin = mock(AmqpAdmin.class);
    private final QueueDepthGauges gauges = new QueueDepthGauges(admin,
            TestProperties.loader("system", "crm", "entity-type", "customer"));
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    QueueDepthGaugesTest() {
        gauges.bindTo(meters);
    }

    @Test
    void reportsBothQueues() {
        when(admin.getQueueInfo("dp.crm.customer")).thenReturn(new QueueInformation("dp.crm.customer", 12, 1));
        when(admin.getQueueInfo("dp.crm.customer.dlq")).thenReturn(new QueueInformation("dp.crm.customer.dlq", 2, 0));

        gauges.update();

        assertThat(value(QueueDepthGauges.QUEUE_DEPTH)).isEqualTo(12);
        assertThat(value(QueueDepthGauges.DEAD_LETTER_DEPTH)).isEqualTo(2);
    }

    @Test
    void unknownUntilTheBrokerAnswers() {
        when(admin.getQueueInfo(any())).thenThrow(new IllegalStateException("broker down"));

        gauges.update();

        assertThat(value(QueueDepthGauges.QUEUE_DEPTH)).isNaN();
    }

    @Test
    void aMissingQueueLeavesTheGaugesUnknown() {
        gauges.update();

        assertThat(value(QueueDepthGauges.QUEUE_DEPTH)).isNaN();
    }

    private double value(String name) {
        return meters.get(name).tags("dp.system", "crm", "dp.entity_type", "customer").gauge().value();
    }
}
