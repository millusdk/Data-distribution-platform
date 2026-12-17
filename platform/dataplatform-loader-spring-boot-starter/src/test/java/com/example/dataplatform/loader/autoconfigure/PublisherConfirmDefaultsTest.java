package com.example.dataplatform.loader.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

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
}
