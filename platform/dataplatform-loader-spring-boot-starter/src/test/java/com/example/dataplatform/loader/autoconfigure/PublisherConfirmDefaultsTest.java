package com.example.dataplatform.loader.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;

import com.example.dataplatform.loader.TestProperties;
import org.junit.jupiter.api.Test;

import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.env.MockEnvironment;

class PublisherConfirmDefaultsTest {

    @Test
    void turnsOnCorrelatedConfirmsAndReturns() {
        MockEnvironment environment = new MockEnvironment();

        new PublisherConfirmDefaults().postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(PublisherConfirmDefaults.CONFIRM_TYPE)).isEqualTo("correlated");
        assertThat(environment.getProperty(PublisherConfirmDefaults.RETURNS)).isEqualTo("true");
    }

    @Test
    void explicitConfigurationWins() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty(PublisherConfirmDefaults.CONFIRM_TYPE, "simple");

        new PublisherConfirmDefaults().postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(PublisherConfirmDefaults.CONFIRM_TYPE)).isEqualTo("simple");
    }

    @Test
    void theDeadLetterPublisherNeedsConfirmsAndReturns() {
        ConnectionFactory withoutConfirms = mock(ConnectionFactory.class);

        assertThatIllegalStateException()
                .isThrownBy(() -> new DataPlatformLoaderAutoConfiguration().dataPlatformDeadLetterPublisher(
                        withoutConfirms, TestProperties.loader("system", "crm", "entity-type", "customer")))
                .withMessageContaining("publisher confirms");
    }
}
