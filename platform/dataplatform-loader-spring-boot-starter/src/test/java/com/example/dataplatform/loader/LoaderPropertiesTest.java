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
        LoaderProperties properties = new LoaderProperties("crm", "customer", "http://x/{id}", null, true, null, null, null, null, false, null);

        assertThat(properties.queueName()).isEqualTo("dp.crm.customer");
        assertThat(properties.indexName()).isEqualTo("dp-crm-customer");
    }

    @Test
    void indexCanBeOverridden() {
        assertThat(new LoaderProperties("crm", "customer", null, "customers-v2", true, null, null, null, null, false, null).indexName())
                .isEqualTo("customers-v2");
        assertThat(new LoaderProperties("crm", "customer", null, " ", true, null, null, null, null, false, null).indexName())
                .isEqualTo("dp-crm-customer");
    }

    @Test
    void systemAndEntityTypeAreRequired() {
        assertThatIllegalStateException().isThrownBy(() -> new LoaderProperties(null, "customer", null, null, true, null, null, null, null, false, null))
                .withMessageContaining("dataplatform.loader.system");
        assertThatIllegalStateException().isThrownBy(() -> new LoaderProperties("crm", " ", null, null, true, null, null, null, null, false, null))
                .withMessageContaining("dataplatform.loader.entity-type");
    }

    @Test
    void retryDefaultsToFiveRetriesOneMinuteApartGrowingLinearly() {
        LoaderProperties.Retry retry = new LoaderProperties("crm", "customer", null, null, true, null, null, null, null, false, null).retry();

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
    void httpDefaultsBoundFromNoConfiguration() {
        LoaderProperties.Http http = new org.springframework.boot.context.properties.bind.Binder(
                new org.springframework.boot.context.properties.source.MapConfigurationPropertySource(
                        java.util.Map.of("dataplatform.loader.system", "crm", "dataplatform.loader.entity-type", "customer")))
                .bind("dataplatform.loader", LoaderProperties.class).get().http();

        assertThat(http).isEqualTo(LoaderProperties.Http.defaults());
        assertThat(http.connectTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(http.readTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(http.maxResponseSize().toMegabytes()).isEqualTo(10);
    }

    @Test
    void invalidHttpSettingsAreRejected() {
        assertThatIllegalStateException().isThrownBy(() -> new LoaderProperties.Http(Duration.ZERO,
                Duration.ofSeconds(30), org.springframework.util.unit.DataSize.ofMegabytes(1)))
                .withMessageContaining("connect-timeout");
        assertThatIllegalStateException().isThrownBy(() -> new LoaderProperties.Http(Duration.ofSeconds(5),
                Duration.ofSeconds(30), org.springframework.util.unit.DataSize.ofGigabytes(3)))
                .withMessageContaining("max-response-size");
    }

    @Test
    void authDefaultsToNoneAndBindsOauth2() {
        assertThat(new LoaderProperties("crm", "customer", null, null, true, null, null, null, null, false, null).auth().type())
                .isEqualTo(LoaderProperties.Auth.Type.NONE);

        LoaderProperties.Auth auth = new org.springframework.boot.context.properties.bind.Binder(
                new org.springframework.boot.context.properties.source.MapConfigurationPropertySource(java.util.Map.of(
                        "dataplatform.loader.system", "crm", "dataplatform.loader.entity-type", "customer",
                        "dataplatform.loader.auth.type", "oauth2",
                        "dataplatform.loader.auth.oauth2.token-uri", "https://kc/realms/r/protocol/openid-connect/token",
                        "dataplatform.loader.auth.oauth2.client-id", "dp-loader",
                        "dataplatform.loader.auth.oauth2.ssl-bundle", "loader-client")))
                .bind("dataplatform.loader", LoaderProperties.class).get().auth();

        assertThat(auth.type()).isEqualTo(LoaderProperties.Auth.Type.OAUTH2);
        assertThat(auth.oauth2().clientId()).isEqualTo("dp-loader");
        assertThat(auth.oauth2().scopes()).isEmpty();
    }

    @Test
    void invalidAuthSettingsAreRejected() {
        assertThatIllegalStateException()
                .isThrownBy(() -> new LoaderProperties.Auth(LoaderProperties.Auth.Type.BASIC, null, null))
                .withMessageContaining("auth.basic.username");
        assertThatIllegalStateException().isThrownBy(() -> new LoaderProperties.Auth.Basic("loader", ""));
        assertThatIllegalStateException()
                .isThrownBy(() -> new LoaderProperties.Auth(LoaderProperties.Auth.Type.OAUTH2, null, null))
                .withMessageContaining("auth.oauth2.token-uri");
        assertThatIllegalStateException().isThrownBy(() -> new LoaderProperties.Auth.OAuth2(
                "http://kc/token", "dp-loader", "bundle", null)).withMessageContaining("https");
        assertThatIllegalStateException().isThrownBy(() -> new LoaderProperties.Auth.OAuth2(
                "https://kc/token", "dp-loader", " ", null)).withMessageContaining("ssl-bundle");
    }

    @Test
    void passwordIsNotPrinted() {
        assertThat(new LoaderProperties.Auth.Basic("loader", "s3cret").toString()).doesNotContain("s3cret");
    }

    @Test
    void invalidNamesAreRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> new LoaderProperties("crm", "Customer!", null, null, true, null, null, null, null, false, null));
    }
}
