package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.listener.ListenerExecutionFailedException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

class DeadLetterPublisherTest {

    private final RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
    private final DeadLetterPublisher publisher = new DeadLetterPublisher(rabbitTemplate, "demo");

    @Test
    void movesMessageToDeadLetterQueueOfItsQueueWithReason() {
        MessageProperties properties = new MessageProperties();
        properties.setConsumerQueue("dp.demo.item");
        Message message = new Message("{}".getBytes(), properties);

        publisher.publish(message, new UnprocessableEventException("Malformed change event: entityType is required"), 1);

        ArgumentCaptor<Message> sent = ArgumentCaptor.forClass(Message.class);
        verify(rabbitTemplate).send(eq("dp.demo.dlx"), eq("dp.demo.item.dlq"), sent.capture());
        MessageProperties headers = sent.getValue().getMessageProperties();
        assertThat((String) headers.getHeader("x-dp-error"))
                .isEqualTo("UnprocessableEventException: Malformed change event: entityType is required");
        assertThat((String) headers.getHeader("x-dp-original-queue")).isEqualTo("dp.demo.item");
        assertThat((Long) headers.getHeader("x-dp-attempts")).isEqualTo(1L);
        assertThat((String) headers.getHeader("x-dp-failed-at")).isNotBlank();
    }

    @Test
    void describesRootFailureBehindContainerWrappers() {
        var cause = new ListenerExecutionFailedException("Listener threw exception",
                new AmqpRejectAndDontRequeueException(new IllegalStateException("source down\n at [details]")));

        assertThat(DeadLetterPublisher.describe(cause)).isEqualTo("IllegalStateException: source down");
    }

    @Test
    void messagesWithoutConsumerQueueAreRefused() {
        Message message = new Message(new byte[0], new MessageProperties());

        assertThatIllegalStateException().isThrownBy(() -> publisher.publish(message, new RuntimeException("x"), 1));
        verifyNoInteractions(rabbitTemplate);
    }
}
