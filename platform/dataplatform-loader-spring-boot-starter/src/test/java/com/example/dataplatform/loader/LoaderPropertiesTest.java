package com.example.dataplatform.loader;

import static com.example.dataplatform.loader.TestProperties.loader;
import static com.example.dataplatform.loader.TestProperties.rejection;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class LoaderPropertiesTest {

    @Test
    void namesFollowTheConvention() {
        LoaderProperties properties = loader("system", "crm", "entity-type", "customer");

        assertThat(properties.queueName()).isEqualTo("dp.crm.customer");
        assertThat(properties.indexName()).isEqualTo("dp-crm-customer");
    }

    @Test
    void indexCanBeOverridden() {
        assertThat(loader("system", "crm", "entity-type", "customer", "index", "customers-v2").indexName())
                .isEqualTo("customers-v2");
        assertThat(loader("system", "crm", "entity-type", "customer", "index", " ").indexName())
                .isEqualTo("dp-crm-customer");
    }

    @Test
    void systemAndEntityTypeAreRequired() {
        assertThat(rejection("entity-type", "customer")).contains("system");
        assertThat(rejection("system", "crm", "entity-type", " ")).contains("entityType");
    }

    @Test
    void retryDefaultsToFiveRetriesOneMinuteApartGrowingLinearly() {
        LoaderProperties.Retry retry = loader("system", "crm", "entity-type", "customer").retry();

        assertThat(retry.maxRetries()).isEqualTo(5);
        assertThat(retry.baseDelay()).isEqualTo(Duration.ofMinutes(1));
        assertThat(retry.maxDelay()).isEqualTo(Duration.ofMinutes(5));
        assertThat(retry.deadLetterConfirmTimeout()).isEqualTo(Duration.ofSeconds(10));
        assertThat(IntStream.rangeClosed(1, 6).mapToObj(retry::delayBefore).map(Duration::toMinutes))
                .containsExactly(1L, 2L, 3L, 4L, 5L, 5L);
    }

    @Test
    void retryDelayIsCappedByMaxDelay() {
        LoaderProperties.Retry retry = loader("system", "crm", "entity-type", "customer",
                "retry.base-delay", "10s", "retry.max-delay", "25s").retry();

        assertThat(IntStream.rangeClosed(1, 5).mapToObj(retry::delayBefore).map(Duration::toSeconds))
                .containsExactly(10L, 20L, 25L, 25L, 25L);
    }

    @Test
    void invalidRetrySettingsAreRejected() {
        assertThat(rejection("system", "crm", "entity-type", "customer", "retry.max-retries", "0"))
                .contains("maxRetries");
        assertThat(rejection("system", "crm", "entity-type", "customer", "retry.base-delay", "0s"))
                .contains("baseDelay");
        assertThat(rejection("system", "crm", "entity-type", "customer", "retry.max-delay", "30s"))
                .contains("max-delay");
    }

    @Test
    void httpDefaults() {
        LoaderProperties.Http http = loader("system", "crm", "entity-type", "customer").http();

        assertThat(http.connectTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(http.readTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(http.maxResponseSize().toMegabytes()).isEqualTo(10);
    }

    @Test
    void invalidHttpSettingsAreRejected() {
        assertThat(rejection("system", "crm", "entity-type", "customer", "http.connect-timeout", "0s"))
                .contains("connectTimeout");
        assertThat(rejection("system", "crm", "entity-type", "customer", "http.max-response-size", "3GB"))
                .contains("max-response-size");
    }

    @Test
    void refreshDefaultsAndInvalidSettings() {
        LoaderProperties.Refresh refresh = loader("system", "crm", "entity-type", "customer").refresh();

        assertThat(refresh.enabled()).isTrue();
        assertThat(refresh.interval()).isEqualTo(Duration.ofMinutes(1));
        assertThat(refresh.batchSize()).isEqualTo(100);
        assertThat(refresh.minAge()).isEqualTo(Duration.ofDays(1));
        assertThat(rejection("system", "crm", "entity-type", "customer", "refresh.interval", "0s"))
                .contains("interval");
        assertThat(rejection("system", "crm", "entity-type", "customer", "refresh.batch-size", "0"))
                .contains("batchSize");
        assertThat(rejection("system", "crm", "entity-type", "customer", "refresh.min-age", "-1d"))
                .contains("minAge");
    }

    @Test
    void authDefaultsToNoneAndBindsOauth2() {
        assertThat(loader("system", "crm", "entity-type", "customer").auth().type())
                .isEqualTo(LoaderProperties.Auth.Type.NONE);

        LoaderProperties.Auth auth = loader("system", "crm", "entity-type", "customer",
                "auth.type", "oauth2",
                "auth.oauth2.token-uri", "https://kc/realms/r/protocol/openid-connect/token",
                "auth.oauth2.client-id", "dp-loader",
                "auth.oauth2.ssl-bundle", "loader-client").auth();

        assertThat(auth.type()).isEqualTo(LoaderProperties.Auth.Type.OAUTH2);
        assertThat(auth.oauth2().clientId()).isEqualTo("dp-loader");
        assertThat(auth.oauth2().scopes()).isEmpty();
    }

    @Test
    void invalidAuthSettingsAreRejected() {
        assertThat(rejection("system", "crm", "entity-type", "customer", "auth.type", "basic"))
                .contains("auth.basic.username");
        assertThat(rejection("system", "crm", "entity-type", "customer", "auth.type", "basic",
                "auth.basic.username", "loader", "auth.basic.password", ""))
                .contains("password");
        assertThat(rejection("system", "crm", "entity-type", "customer", "auth.type", "oauth2"))
                .contains("auth.oauth2.token-uri");
        assertThat(rejection("system", "crm", "entity-type", "customer", "auth.type", "oauth2",
                "auth.oauth2.token-uri", "http://kc/token", "auth.oauth2.client-id", "dp-loader",
                "auth.oauth2.ssl-bundle", "bundle"))
                .contains("must be an https URL");
        assertThat(rejection("system", "crm", "entity-type", "customer", "auth.type", "oauth2",
                "auth.oauth2.token-uri", "https://kc/token", "auth.oauth2.client-id", "dp-loader",
                "auth.oauth2.ssl-bundle", " "))
                .contains("sslBundle");
    }

    @Test
    void passwordIsNotPrinted() {
        assertThat(new LoaderProperties.Auth.Basic("loader", "s3cret").toString()).doesNotContain("s3cret");
    }

    @Test
    void invalidNamesAreRejected() {
        assertThat(rejection("system", "crm", "entity-type", "Customer!")).contains("Customer!");
        // Not lower-cased: events would still name the entity type as written
        assertThat(rejection("system", "crm", "entity-type", "Customer")).contains("Customer");
    }
}
