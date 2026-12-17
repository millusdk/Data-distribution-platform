package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Map;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import org.springframework.amqp.rabbit.core.ChannelCallback;
import org.springframework.amqp.rabbit.core.RabbitOperations;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class QueueDepthGaugesTest {

    private final RabbitOperations rabbit = mock(RabbitOperations.class);
    private final LoaderProperties properties = new Binder(new MapConfigurationPropertySource(Map.of(
            "dataplatform.loader.system", "crm",
            "dataplatform.loader.entity-type", "customer")))
            .bind("dataplatform.loader", LoaderProperties.class).get();
    private final QueueDepthGauges gauges = new QueueDepthGauges(rabbit, properties, Duration.ofSeconds(30));
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    QueueDepthGaugesTest() {
        gauges.bindTo(meters);
    }

    @Test
    void reportsBothQueues() throws Exception {
        Channel channel = mock(Channel.class);
        when(channel.queueDeclarePassive("dp.crm.customer")).thenReturn(new AMQP.Queue.DeclareOk.Builder()
                .queue("dp.crm.customer").messageCount(12).build());
        when(channel.queueDeclarePassive("dp.crm.customer.dlq")).thenReturn(new AMQP.Queue.DeclareOk.Builder()
                .queue("dp.crm.customer.dlq").messageCount(2).build());
        when(rabbit.execute(any(ChannelCallback.class)))
                .thenAnswer(invocation -> invocation.<ChannelCallback<?>>getArgument(0).doInRabbit(channel));

        gauges.update();

        assertThat(value(QueueDepthGauges.QUEUE_DEPTH)).isEqualTo(12);
        assertThat(value(QueueDepthGauges.DEAD_LETTER_DEPTH)).isEqualTo(2);
    }

    @Test
    void unknownUntilTheBrokerAnswers() {
        when(rabbit.execute(any(ChannelCallback.class))).thenThrow(new IllegalStateException("broker down"));

        gauges.update();

        assertThat(value(QueueDepthGauges.QUEUE_DEPTH)).isNaN();
    }

    private double value(String name) {
        return meters.get(name).tags("dp.system", "crm", "dp.entity_type", "customer").gauge().value();
    }
}
