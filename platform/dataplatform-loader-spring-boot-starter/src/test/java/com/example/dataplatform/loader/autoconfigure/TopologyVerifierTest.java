package com.example.dataplatform.loader.autoconfigure;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;

import com.example.dataplatform.loader.TestProperties;
import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.ShutdownSignalException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.AmqpIOException;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.RabbitOperations;

class TopologyVerifierTest {

    private final AmqpAdmin admin = mock(AmqpAdmin.class);
    private final RabbitOperations rabbit = mock(RabbitOperations.class);
    private final TopologyVerifier verifier = new TopologyVerifier(admin, rabbit,
            TestProperties.loader("system", "example", "entity-type", "product"));

    @BeforeEach
    void queuesExist() {
        when(admin.getQueueInfo(any())).thenAnswer(invocation -> new QueueInformation(invocation.getArgument(0), 0, 0));
    }

    @Test
    void existingQueuesAndExchangePass() {
        assertThatCode(verifier::afterSingletonsInstantiated).doesNotThrowAnyException();
    }

    @Test
    void missingQueueStopsTheStartupWithAHint() {
        when(admin.getQueueInfo("dp.example.product")).thenReturn(null);

        assertThatIllegalStateException().isThrownBy(verifier::afterSingletonsInstantiated)
                .withMessageContaining("Queue dp.example.product does not exist")
                .withMessageContaining("bootstrap");
    }

    @Test
    void aMissingDeadLetterQueueStopsTheStartupToo() {
        when(admin.getQueueInfo("dp.example.product.dlq")).thenReturn(null);

        assertThatIllegalStateException().isThrownBy(verifier::afterSingletonsInstantiated)
                .withMessageContaining("Queue dp.example.product.dlq does not exist");
    }

    @Test
    void aMissingRefreshExchangeStopsTheStartup() {
        AMQP.Channel.Close notFound = new AMQP.Channel.Close.Builder().replyCode(AMQP.NOT_FOUND)
                .replyText("NOT_FOUND - no exchange 'dp.example.refresh'").build();
        when(rabbit.execute(any())).thenThrow(
                new AmqpIOException(new IOException(new ShutdownSignalException(false, false, notFound, null))));

        assertThatIllegalStateException().isThrownBy(verifier::afterSingletonsInstantiated)
                .withMessageContaining("Exchange dp.example.refresh does not exist")
                .withMessageContaining("bootstrap");
    }

    @Test
    void otherFailuresAreNotMistakenForAMissingQueue() {
        when(admin.getQueueInfo(any())).thenThrow(new AmqpConnectException(new IOException("down")));

        assertThatExceptionOfType(AmqpConnectException.class).isThrownBy(verifier::afterSingletonsInstantiated);
    }

    @Test
    void otherFailuresAreNotMistakenForAMissingExchange() {
        when(rabbit.execute(any())).thenThrow(new AmqpConnectException(new IOException("down")));

        assertThatExceptionOfType(AmqpConnectException.class).isThrownBy(verifier::afterSingletonsInstantiated);
    }
}
