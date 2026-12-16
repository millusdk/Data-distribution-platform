package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.listener.ListenerExecutionFailedException;

class DeadLetterRecovererTest {

    private final RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
    private final DeadLetterRecoverer recoverer = new DeadLetterRecoverer(rabbitTemplate, "demo");

    @Test
    void movesMessageToDeadLetterQueueOfItsQueueWithReason() {
        MessageProperties properties = new MessageProperties();
        properties.setConsumerQueue("dp.demo.item");
        Message message = new Message("{}".getBytes(), properties);
        var cause = new ListenerExecutionFailedException("Listener threw exception",
                new UnprocessableEventException("Malformed change event: entityType is required"), message);

        recoverer.recover(message, cause);

        ArgumentCaptor<Message> sent = ArgumentCaptor.forClass(Message.class);
        verify(rabbitTemplate).send(eq("dp.demo.dlx"), eq("dp.demo.item.dlq"), sent.capture());
        MessageProperties headers = sent.getValue().getMessageProperties();
        assertThat((String) headers.getHeader("x-dp-error"))
                .isEqualTo("UnprocessableEventException: Malformed change event: entityType is required");
        assertThat((String) headers.getHeader("x-dp-original-queue")).isEqualTo("dp.demo.item");
    }

    @Test
    void describesRootFailureBehindContainerWrappers() {
        var cause = new ListenerExecutionFailedException("Retry Policy Exhausted",
                new AmqpRejectAndDontRequeueException(new IllegalStateException("source down\n at [details]")));

        assertThat(DeadLetterRecoverer.describe(cause)).isEqualTo("IllegalStateException: source down");
    }

    @Test
    void messagesWithoutConsumerQueueAreLeftToTheBroker() {
        Message message = new Message(new byte[0], new MessageProperties());

        assertThatExceptionOfType(AmqpRejectAndDontRequeueException.class)
                .isThrownBy(() -> recoverer.recover(message, new RuntimeException("x")));
        verifyNoInteractions(rabbitTemplate);
    }
}
