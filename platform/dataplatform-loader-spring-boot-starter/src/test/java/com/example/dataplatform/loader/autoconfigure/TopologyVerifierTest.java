package com.example.dataplatform.loader.autoconfigure;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;

import com.example.dataplatform.loader.TestProperties;
import org.junit.jupiter.api.Test;

import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;

class TopologyVerifierTest {

    private final AmqpAdmin admin = mock(AmqpAdmin.class);
    private final TopologyVerifier verifier = new TopologyVerifier(admin,
            TestProperties.loader("system", "example", "entity-type", "product"));

    @Test
    void existingQueuesPass() {
        when(admin.getQueueInfo(any())).thenAnswer(invocation -> new QueueInformation(invocation.getArgument(0), 0, 0));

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
        when(admin.getQueueInfo("dp.example.product")).thenReturn(new QueueInformation("dp.example.product", 0, 0));

        assertThatIllegalStateException().isThrownBy(verifier::afterSingletonsInstantiated)
                .withMessageContaining("Queue dp.example.product.dlq does not exist");
    }

    @Test
    void otherFailuresAreNotMistakenForAMissingQueue() {
        when(admin.getQueueInfo(any())).thenThrow(new AmqpConnectException(new IOException("down")));

        assertThatExceptionOfType(AmqpConnectException.class).isThrownBy(verifier::afterSingletonsInstantiated);
    }
}
