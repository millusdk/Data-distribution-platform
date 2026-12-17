package com.example.dataplatform.loader.autoconfigure;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;

import com.example.dataplatform.loader.LoaderProperties;
import com.rabbitmq.client.ShutdownSignalException;
import com.rabbitmq.client.impl.AMQImpl;
import org.junit.jupiter.api.Test;

import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.AmqpIOException;
import org.springframework.amqp.rabbit.core.ChannelCallback;
import org.springframework.amqp.rabbit.core.RabbitOperations;

class TopologyVerifierTest {

    private final RabbitOperations rabbit = mock(RabbitOperations.class);
    private final TopologyVerifier verifier = new TopologyVerifier(rabbit,
            new LoaderProperties("example", "product", null, null, false, null, null, null, null, false, null));

    @Test
    void existingQueuesPass() {
        assertThatCode(verifier::afterSingletonsInstantiated).doesNotThrowAnyException();
        verify(rabbit, times(4)).execute(any(ChannelCallback.class));
    }

    @Test
    void missingQueueStopsTheStartupWithAHint() {
        ShutdownSignalException notFound = new ShutdownSignalException(false, false,
                new AMQImpl.Channel.Close(404, "NOT_FOUND - no queue 'dp.example.product' in vhost '/'", 50, 10),
                null);
        when(rabbit.execute(any(ChannelCallback.class))).thenThrow(new AmqpIOException(new IOException(notFound)));

        assertThatIllegalStateException().isThrownBy(verifier::afterSingletonsInstantiated)
                .withMessageContaining("Queue dp.example.product does not exist")
                .withMessageContaining("bootstrap")
                .withMessageContaining("declare-topology=true");
    }

    @Test
    void queueWithOtherArgumentsStopsTheStartup() {
        ShutdownSignalException inequivalent = new ShutdownSignalException(false, false,
                new AMQImpl.Channel.Close(406, "PRECONDITION_FAILED - inequivalent arg 'x-delayed-retry-min' for queue "
                        + "'dp.example.product' in vhost '/': received the value '60000' of type 'long' but current is "
                        + "the value '1000' of type 'long'", 50, 10),
                null);
        when(rabbit.execute(any(ChannelCallback.class)))
                .thenReturn(null)
                .thenThrow(new AmqpIOException(new IOException(inequivalent)));

        assertThatIllegalStateException().isThrownBy(verifier::afterSingletonsInstantiated)
                .withMessageContaining("Queue dp.example.product was created with other arguments")
                .withMessageContaining("inequivalent arg 'x-delayed-retry-min'")
                .withMessageContaining("x-delayed-retry-min=60000");
    }

    @Test
    void otherFailuresAreNotMistakenForAMissingQueue() {
        when(rabbit.execute(any(ChannelCallback.class))).thenThrow(new AmqpConnectException(new IOException("down")));

        assertThatExceptionOfType(AmqpConnectException.class).isThrownBy(verifier::afterSingletonsInstantiated);
    }
}
