package com.example.dataplatform.loader.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.time.Duration;

import com.example.dataplatform.loader.LoaderProperties;
import org.junit.jupiter.api.Test;

import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;

class PublisherConfirmsConfigurationTest {

    private final BeanPostProcessor confirms = DataPlatformLoaderAutoConfiguration.dataPlatformPublisherConfirms();

    @Test
    void turnsOnCorrelatedConfirmsAndReturns() {
        CachingConnectionFactory connectionFactory = new CachingConnectionFactory("localhost");

        confirms.postProcessBeforeInitialization(connectionFactory, "rabbitConnectionFactory");

        assertThat(connectionFactory.isPublisherConfirms()).isTrue();
        assertThat(connectionFactory.isSimplePublisherConfirms()).isFalse();
        assertThat(connectionFactory.isPublisherReturns()).isTrue();
    }

    @Test
    void refusesSimpleConfirms() {
        CachingConnectionFactory connectionFactory = new CachingConnectionFactory("localhost");
        connectionFactory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.SIMPLE);

        assertThatIllegalStateException()
                .isThrownBy(() -> confirms.postProcessBeforeInitialization(connectionFactory, "rabbitConnectionFactory"))
                .withMessageContaining("publisher-confirm-type is simple");
    }

    @Test
    void waitsTenSecondsForAConfirmByDefault() {
        assertThat(LoaderProperties.Retry.defaults().deadLetterConfirmTimeout()).isEqualTo(Duration.ofSeconds(10));
    }
}
