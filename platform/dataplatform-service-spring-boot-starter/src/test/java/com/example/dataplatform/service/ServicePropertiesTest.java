package com.example.dataplatform.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;

import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class ServicePropertiesTest {

    @Test
    void defaultsMatchTheBoundDefaults() {
        ServiceProperties bound = new Binder(new MapConfigurationPropertySource(Map.of()))
                .bindOrCreate("dataplatform.service", ServiceProperties.class);

        assertThat(bound).isEqualTo(ServiceProperties.defaults());
        assertThat(bound.maxQueryCost()).isEqualTo(5000);
        assertThat(bound.maxRootFields()).isEqualTo(10);
        assertThat(bound.maxInputLength()).isEqualTo(256);
        assertThat(bound.minPrefixLength()).isEqualTo(2);
        assertThat(bound.searchTimeout()).isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void invalidLimitsAreRejected() {
        assertThatIllegalStateException()
                .isThrownBy(() -> new ServiceProperties(20, 100, 10, 0, 10, 5, 50, 256, 2, Duration.ofSeconds(5), "id", Duration.ofMinutes(1), 10_000, Duration.ofMinutes(2), null))
                .withMessageContaining("max-query-cost");
        assertThatIllegalStateException()
                .isThrownBy(() -> new ServiceProperties(200, 100, 10, 5000, 10, 5, 50, 256, 2, Duration.ofSeconds(5), "id", Duration.ofMinutes(1), 10_000, Duration.ofMinutes(2), null))
                .withMessageContaining("default-page-size");
        assertThatIllegalStateException()
                .isThrownBy(() -> new ServiceProperties(20, 100, 10, 5000, 10, 5, 50, 256, 2, Duration.ZERO, "id", Duration.ofMinutes(1), 10_000, Duration.ofMinutes(2), null))
                .withMessageContaining("search-timeout");
    }
}
