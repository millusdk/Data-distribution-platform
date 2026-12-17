package com.example.dataplatform.loader.autoconfigure;

import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import com.example.dataplatform.loader.EntityLoader;
import com.example.dataplatform.loader.HttpJsonEntityLoader;
import com.example.dataplatform.loader.LoaderProperties;
import com.example.dataplatform.loader.TestProperties;
import org.junit.jupiter.api.Test;

import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.mock.env.MockEnvironment;

/** What a loader refuses to start with; every rule of {@link LoaderSetupCheck}. */
class LoaderSetupCheckTest {

    private final MockEnvironment environment = new MockEnvironment();
    private final ConnectionFactory connectionFactory = mock(ConnectionFactory.class);
    private final EntityLoader<?> httpLoader = mock(HttpJsonEntityLoader.class);
    private final EntityLoader<?> customLoader = id -> Optional.empty();

    LoaderSetupCheckTest() {
        when(connectionFactory.isPublisherConfirms()).thenReturn(true);
        when(connectionFactory.isPublisherReturns()).thenReturn(true);
    }

    @Test
    void theStarterDefaultsPass() {
        assertThatNoException().isThrownBy(() -> check(withSourceUrl(), httpLoader));
        assertThatNoException().isThrownBy(() -> check(withoutSourceUrl(), customLoader));
    }

    @Test
    void springListenerRetryIsRefused() {
        environment.setProperty(LoaderSetupCheck.LISTENER_RETRY_PROPERTY, "true");

        assertThatIllegalStateException().isThrownBy(() -> check(withSourceUrl(), httpLoader))
                .withMessageContaining("Remove '" + LoaderSetupCheck.LISTENER_RETRY_PROPERTY + "'")
                .withMessageContaining("dataplatform.loader.retry");
    }

    @Test
    void springListenerObservationIsRefused() {
        environment.setProperty(LoaderSetupCheck.LISTENER_OBSERVATION_PROPERTY, "true");

        assertThatIllegalStateException().isThrownBy(() -> check(withSourceUrl(), httpLoader))
                .withMessageContaining("Remove '" + LoaderSetupCheck.LISTENER_OBSERVATION_PROPERTY + "'");
    }

    @Test
    void theConnectionNeedsPublisherConfirmsAndReturns() {
        when(connectionFactory.isPublisherReturns()).thenReturn(false);

        assertThatIllegalStateException().isThrownBy(() -> check(withSourceUrl(), httpLoader))
                .withMessageContaining("publisher confirms and publisher returns");
    }

    @Test
    void aCustomLoaderNextToASourceUrlIsRefused() {
        assertThatIllegalStateException().isThrownBy(() -> check(withSourceUrl(), customLoader))
                .withMessageContaining("not both");
    }

    @Test
    void everyProblemIsReportedAtOnce() {
        environment.setProperty(LoaderSetupCheck.LISTENER_RETRY_PROPERTY, "true");
        when(connectionFactory.isPublisherConfirms()).thenReturn(false);

        assertThatIllegalStateException().isThrownBy(() -> check(withSourceUrl(), customLoader))
                .withMessageStartingWith("This loader can't start:")
                .withMessageContaining(LoaderSetupCheck.LISTENER_RETRY_PROPERTY)
                .withMessageContaining("publisher confirms")
                .withMessageContaining("not both");
    }

    private void check(LoaderProperties properties, EntityLoader<?> loader) {
        new LoaderSetupCheck(properties, environment, connectionFactory, loader).afterPropertiesSet();
    }

    private static LoaderProperties withSourceUrl() {
        return TestProperties.loader("system", "crm", "entity-type", "customer", "source-url", "http://crm/{id}");
    }

    private static LoaderProperties withoutSourceUrl() {
        return TestProperties.loader("system", "crm", "entity-type", "customer");
    }
}
