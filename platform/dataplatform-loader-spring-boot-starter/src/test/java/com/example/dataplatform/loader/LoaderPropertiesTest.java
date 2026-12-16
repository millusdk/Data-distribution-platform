package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.time.Duration;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class LoaderPropertiesTest {

    @Test
    void namesFollowTheConvention() {
        LoaderProperties properties = new LoaderProperties("crm", "customer", "http://x/{id}", null, true, null);

        assertThat(properties.queueName()).isEqualTo("dp.crm.customer");
        assertThat(properties.indexName()).isEqualTo("dp-crm-customer");
    }

    @Test
    void indexCanBeOverridden() {
        assertThat(new LoaderProperties("crm", "customer", null, "customers-v2", true, null).indexName())
                .isEqualTo("customers-v2");
        assertThat(new LoaderProperties("crm", "customer", null, " ", true, null).indexName())
                .isEqualTo("dp-crm-customer");
    }

    @Test
    void systemAndEntityTypeAreRequired() {
        assertThatIllegalStateException().isThrownBy(() -> new LoaderProperties(null, "customer", null, null, true, null))
                .withMessageContaining("dataplatform.loader.system");
        assertThatIllegalStateException().isThrownBy(() -> new LoaderProperties("crm", " ", null, null, true, null))
                .withMessageContaining("dataplatform.loader.entity-type");
    }

    @Test
    void retryDefaultsToFiveRetriesOneMinuteApartGrowingLinearly() {
        LoaderProperties.Retry retry = new LoaderProperties("crm", "customer", null, null, true, null).retry();

        assertThat(retry.maxRetries()).isEqualTo(5);
        assertThat(retry.baseDelay()).isEqualTo(Duration.ofMinutes(1));
        assertThat(retry.maxDelay()).isEqualTo(Duration.ofMinutes(5));
        assertThat(IntStream.rangeClosed(1, 6).mapToObj(retry::delayBefore).map(Duration::toMinutes))
                .containsExactly(1L, 2L, 3L, 4L, 5L, 5L);
    }

    @Test
    void retryDelayIsCappedByMaxDelay() {
        LoaderProperties.Retry retry = new LoaderProperties.Retry(5, Duration.ofSeconds(10), Duration.ofSeconds(25));

        assertThat(IntStream.rangeClosed(1, 5).mapToObj(retry::delayBefore).map(Duration::toSeconds))
                .containsExactly(10L, 20L, 25L, 25L, 25L);
    }

    @Test
    void invalidRetrySettingsAreRejected() {
        assertThatIllegalStateException().isThrownBy(() -> new LoaderProperties.Retry(0, Duration.ofMinutes(1), null))
                .withMessageContaining("max-retries");
        assertThatIllegalStateException().isThrownBy(() -> new LoaderProperties.Retry(5, Duration.ZERO, null))
                .withMessageContaining("base-delay");
        assertThatIllegalStateException()
                .isThrownBy(() -> new LoaderProperties.Retry(5, Duration.ofMinutes(1), Duration.ofSeconds(30)))
                .withMessageContaining("max-delay");
    }

    @Test
    void invalidNamesAreRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> new LoaderProperties("crm", "Customer!", null, null, true, null));
    }
}
