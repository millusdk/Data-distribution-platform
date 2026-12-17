package com.example.dataplatform.loader.autoconfigure;

import java.util.Locale;

import com.example.dataplatform.loader.EntityLoader;
import com.example.dataplatform.loader.HttpJsonEntityLoader;
import com.example.dataplatform.loader.LoaderProperties;
import com.example.dataplatform.loader.SourceAuthentication;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/**
 * The configuration-only loader: an {@link HttpJsonEntityLoader} for
 * {@code dataplatform.loader.source-url}, with the timeouts of {@code dataplatform.loader.http.*}
 * and the authentication of {@code dataplatform.loader.auth.*}. Used when the application has
 * no {@link EntityLoader} bean of its own.
 */
@Configuration(proxyBeanMethods = false)
class HttpSourceConfiguration {

    private static final Logger log = LoggerFactory.getLogger(HttpSourceConfiguration.class);

    @Bean
    @ConditionalOnMissingBean(EntityLoader.class)
    HttpJsonEntityLoader dataPlatformHttpEntityLoader(LoaderProperties properties,
            ObjectProvider<RestClient.Builder> restClientBuilder,
            ObjectProvider<ClientHttpRequestFactoryBuilder<?>> requestFactoryBuilder,
            ObjectProvider<HttpClientSettings> httpClientSettings, ObjectProvider<SslBundles> sslBundles,
            JsonMapper jsonMapper) {
        if (properties.sourceUrl() == null) {
            throw new IllegalStateException("Property 'dataplatform.loader.source-url' must be set (or provide an "
                    + "EntityLoader bean) for entity type '" + properties.entityType() + "'");
        }
        return httpLoader(properties, restClientBuilder.getIfAvailable(RestClient::builder),
                requestFactoryBuilder.getIfAvailable(ClientHttpRequestFactoryBuilder::detect),
                httpClientSettings.getIfAvailable(HttpClientSettings::defaults), sslBundles.getIfAvailable(),
                jsonMapper);
    }

    /**
     * Builds the loader. Its request factory starts from the application's HTTP client settings
     * ({@code spring.http.clients.*}, e.g. an SSL bundle) with the loader's own timeouts, so a
     * source that doesn't answer can't hold a consumer thread for minutes.
     */
    static HttpJsonEntityLoader httpLoader(LoaderProperties properties, RestClient.Builder builder,
            ClientHttpRequestFactoryBuilder<?> requestFactoryBuilder, HttpClientSettings settings,
            SslBundles sslBundles, JsonMapper jsonMapper) {
        LoaderProperties.Http http = properties.http();
        HttpClientSettings loaderSettings = settings.withTimeouts(http.connectTimeout(), http.readTimeout());
        builder.requestFactory(requestFactoryBuilder.build(loaderSettings));
        LoaderProperties.Auth auth = properties.auth();
        switch (auth.type()) {
            case NONE -> { }
            case BASIC -> builder.requestInterceptor(SourceAuthentication.basic(auth.basic()));
            case OAUTH2 -> {
                if (sslBundles == null) {
                    throw new IllegalStateException("dataplatform.loader.auth.type=oauth2 needs SSL bundles "
                            + "(spring.ssl.bundle.*) for the client certificate");
                }
                // The client certificate is presented only to the token endpoint
                HttpClientSettings tokenSettings = HttpClientSettings.ofSslBundle(
                        sslBundles.getBundle(auth.oauth2().sslBundle()))
                        .withTimeouts(http.connectTimeout(), http.readTimeout());
                builder.requestInterceptor(SourceAuthentication.oauth2(auth.oauth2(),
                        requestFactoryBuilder.build(tokenSettings)));
            }
        }
        if (auth.type() != LoaderProperties.Auth.Type.NONE && properties.sourceUrl().startsWith("http://")) {
            log.warn("Sending {} credentials to {} without TLS", auth.type().name().toLowerCase(Locale.ROOT),
                    properties.sourceUrl());
        }
        log.info("Fetching from {} (authentication {}, connect timeout {}, read timeout {}, at most {})",
                properties.sourceUrl(), auth.type().name().toLowerCase(Locale.ROOT), http.connectTimeout(),
                http.readTimeout(), http.maxResponseSize());
        return new HttpJsonEntityLoader(builder.build(), properties.sourceUrl(), jsonMapper,
                (int) http.maxResponseSize().toBytes());
    }
}
