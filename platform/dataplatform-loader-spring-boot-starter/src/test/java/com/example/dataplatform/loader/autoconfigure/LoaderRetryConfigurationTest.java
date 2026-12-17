package com.example.dataplatform.loader.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.util.Map;

import com.example.dataplatform.loader.ChangeEventMessageListener;
import com.example.dataplatform.loader.LoaderProperties;
import org.junit.jupiter.api.Test;

import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.mock.env.MockEnvironment;

class LoaderRetryConfigurationTest {

    private final DataPlatformLoaderAutoConfiguration configuration = new DataPlatformLoaderAutoConfiguration();

    @Test
    void retryPropertiesBindWithDefaults() {
        LoaderProperties properties = bind(Map.of(
                "dataplatform.loader.system", "crm",
                "dataplatform.loader.entity-type", "customer"));

        assertThat(properties.retry().maxRetries()).isEqualTo(5);
        assertThat(properties.retry().baseDelay()).isEqualTo(Duration.ofMinutes(1));
        assertThat(properties.retry().maxDelay()).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void retryPropertiesBind() {
        LoaderProperties properties = bind(Map.of(
                "dataplatform.loader.system", "crm",
                "dataplatform.loader.entity-type", "customer",
                "dataplatform.loader.retry.max-retries", "3",
                "dataplatform.loader.retry.base-delay", "10s",
                "dataplatform.loader.retry.max-delay", "20s"));

        assertThat(properties.retry()).isEqualTo(
                new LoaderProperties.Retry(3, Duration.ofSeconds(10), Duration.ofSeconds(20), Duration.ofSeconds(10)));
    }

    @Test
    void springListenerRetryIsRefused() {
        LoaderProperties properties = bind(Map.of(
                "dataplatform.loader.system", "crm",
                "dataplatform.loader.entity-type", "customer"));
        MockEnvironment environment = new MockEnvironment()
                .withProperty("spring.rabbitmq.listener.simple.retry.enabled", "true");

        assertThatIllegalStateException()
                .isThrownBy(() -> configuration.dataPlatformListenerConfigurer(properties,
                        mock(ChangeEventMessageListener.class), environment))
                .withMessageContaining("dataplatform.loader.retry");
    }

    private static LoaderProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate("dataplatform.loader", LoaderProperties.class);
    }
}
