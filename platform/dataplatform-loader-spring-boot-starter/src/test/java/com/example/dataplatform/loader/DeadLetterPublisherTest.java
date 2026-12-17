package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Duration;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.listener.ListenerExecutionFailedException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

class DeadLetterPublisherTest {

    private final RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
    private final DeadLetterPublisher publisher = new DeadLetterPublisher(rabbitTemplate, Duration.ofMillis(200));

    /** What RabbitMQ answers to the next publish. */
    private void brokerAnswers(Consumer<CorrelationData> answer) {
        doAnswer(invocation -> {
            answer.accept(invocation.getArgument(3));
            return null;
        }).when(rabbitTemplate).send(any(String.class), any(String.class), any(Message.class), any(CorrelationData.class));
    }

    @Test
    void movesMessageStraightToTheDeadLetterQueueOfItsQueueWithReason() {
        brokerAnswers(correlation -> correlation.getFuture().complete(new CorrelationData.Confirm(true, null)));
        Message message = consumed();

        publisher.publish(message, new UnprocessableEventException("Malformed change event: entityType is required"), 1);

        ArgumentCaptor<Message> sent = ArgumentCaptor.forClass(Message.class);
        // Through the default exchange: only the DLQ must exist, not the dead-letter exchange's binding
        verify(rabbitTemplate).send(eq(""), eq("dp.demo.item.dlq"), sent.capture(), any(CorrelationData.class));
        MessageProperties headers = sent.getValue().getMessageProperties();
        assertThat((String) headers.getHeader("x-dp-error"))
                .isEqualTo("UnprocessableEventException: Malformed change event: entityType is required");
        assertThat((String) headers.getHeader("x-dp-original-queue")).isEqualTo("dp.demo.item");
        assertThat((Long) headers.getHeader("x-dp-attempts")).isEqualTo(1L);
        assertThat((String) headers.getHeader("x-dp-failed-at")).isNotBlank();
    }

    @Test
    void aReturnedDeadLetterFails() {
        brokerAnswers(correlation -> {
            correlation.setReturned(new ReturnedMessage(new Message(new byte[0]), 312, "NO_ROUTE", "",
                    "dp.demo.item.dlq"));
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
        });

        assertThatIllegalStateException().isThrownBy(() -> publisher.publish(consumed(), new RuntimeException("x"), 1))
                .withMessageContaining("could not route dead letter")
                .withMessageContaining("312 NO_ROUTE")
                .withMessageContaining("does the queue exist?");
    }

    @Test
    void aRefusedDeadLetterFails() {
        brokerAnswers(correlation -> correlation.getFuture()
                .complete(new CorrelationData.Confirm(false, "queue reached its length limit")));

        assertThatIllegalStateException().isThrownBy(() -> publisher.publish(consumed(), new RuntimeException("x"), 1))
                .withMessageContaining("refused dead letter")
                .withMessageContaining("queue reached its length limit");
    }

    @Test
    void anUnconfirmedDeadLetterFailsAfterTheTimeout() {
        brokerAnswers(correlation -> {
        });

        assertThatIllegalStateException().isThrownBy(() -> publisher.publish(consumed(), new RuntimeException("x"), 1))
                .withMessageContaining("did not confirm dead letter")
                .withMessageContaining("PT0.2S");
    }

    @Test
    void describesRootFailureBehindContainerWrappers() {
        var cause = new ListenerExecutionFailedException("Listener threw exception",
                new AmqpRejectAndDontRequeueException(new IllegalStateException("source down\n at [details]")));

        assertThat(DeadLetterPublisher.describe(cause)).isEqualTo("IllegalStateException: source down");
    }

    private static Message consumed() {
        MessageProperties properties = new MessageProperties();
        properties.setConsumerQueue("dp.demo.item");
        return new Message("{}".getBytes(), properties);
    }

    @Test
    void messagesWithoutConsumerQueueAreRefused() {
        Message message = new Message(new byte[0], new MessageProperties());

        assertThatIllegalStateException().isThrownBy(() -> publisher.publish(message, new RuntimeException("x"), 1));
        verifyNoInteractions(rabbitTemplate);
    }
}
