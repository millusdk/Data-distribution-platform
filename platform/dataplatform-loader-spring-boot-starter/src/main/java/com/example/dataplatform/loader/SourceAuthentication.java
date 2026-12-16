package com.example.dataplatform.loader;

import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.support.BasicAuthenticationInterceptor;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.InMemoryOAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.endpoint.DefaultOAuth2TokenRequestParametersConverter;
import org.springframework.security.oauth2.client.endpoint.RestClientClientCredentialsTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.web.client.RestClient;

/**
 * Request interceptors that authenticate the loader to the source system, see
 * {@link LoaderProperties.Auth}.
 */
public final class SourceAuthentication {

    private static final Logger log = LoggerFactory.getLogger(SourceAuthentication.class);

    private SourceAuthentication() {
    }

    /** Sends the user name and password with every request (HTTP basic authentication). */
    public static ClientHttpRequestInterceptor basic(LoaderProperties.Auth.Basic basic) {
        return new BasicAuthenticationInterceptor(basic.username(), basic.password());
    }

    /**
     * Sends an access token from the client credentials grant as bearer token. The token
     * endpoint is called through {@code tokenRequestFactory}, which must present the client
     * certificate (mutual TLS); the client authenticates with it instead of a secret.
     */
    public static ClientHttpRequestInterceptor oauth2(LoaderProperties.Auth.OAuth2 oauth2,
            ClientHttpRequestFactory tokenRequestFactory) {
        ClientRegistration registration = ClientRegistration.withRegistrationId(BearerTokenInterceptor.REGISTRATION)
                .clientId(oauth2.clientId())
                .clientAuthenticationMethod(ClientAuthenticationMethod.TLS_CLIENT_AUTH)
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .tokenUri(oauth2.tokenUri())
                .scope(oauth2.scopes())
                .build();
        RestClient tokenClient = tokenClient(tokenRequestFactory);
        RestClientClientCredentialsTokenResponseClient tokenResponseClient =
                new RestClientClientCredentialsTokenResponseClient();
        tokenResponseClient.setRestClient(tokenClient);
        // With tls_client_auth the request carries grant_type, client_id and scope, and no
        // secret, which is what the default converter sends for any method but
        // client_secret_basic. Spring Security only accepts tls_client_auth when the converter is
        // set explicitly, so the default one is.
        tokenResponseClient.setParametersConverter(new DefaultOAuth2TokenRequestParametersConverter<>());

        var registrations = new InMemoryClientRegistrationRepository(registration);
        var tokens = new InMemoryOAuth2AuthorizedClientService(registrations);
        var manager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, tokens);
        manager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder()
                .clientCredentials(c -> c.accessTokenResponseClient(tokenResponseClient))
                .build());
        return new BearerTokenInterceptor(oauth2.clientId(), manager, tokens);
    }

    /**
     * The client for the token endpoint: Spring Security's default one (see
     * {@code AbstractRestClientOAuth2AccessTokenResponseClient}), on a request factory that
     * presents the client certificate. Spring Security 7.2 still registers its error handler
     * with the deprecated {@code defaultStatusHandler(ResponseErrorHandler)}; this follows it.
     */
    @SuppressWarnings("removal")
    private static RestClient tokenClient(ClientHttpRequestFactory tokenRequestFactory) {
        return RestClient.builder()
                .requestFactory(tokenRequestFactory)
                .configureMessageConverters(converters -> converters
                        .addCustomConverter(new FormHttpMessageConverter())
                        .addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter()))
                .defaultStatusHandler(new OAuth2ErrorResponseErrorHandler())
                .build();
    }

    /**
     * Adds the bearer token. The manager reuses a token until shortly before it expires (one
     * minute by default) and asks for a new one after that. When the source rejects a token, it
     * is dropped, so the next attempt (the event is retried) gets a new one.
     */
    static final class BearerTokenInterceptor implements ClientHttpRequestInterceptor {

        static final String REGISTRATION = "dataplatform-loader";

        private final String principal;
        private final OAuth2AuthorizedClientManager manager;
        private final OAuth2AuthorizedClientService tokens;
        private final OAuth2AuthorizeRequest authorizeRequest;

        BearerTokenInterceptor(String principal, OAuth2AuthorizedClientManager manager,
                OAuth2AuthorizedClientService tokens) {
            this.principal = principal;
            this.manager = manager;
            this.tokens = tokens;
            this.authorizeRequest = OAuth2AuthorizeRequest.withClientRegistrationId(REGISTRATION)
                    .principal(principal)
                    .build();
        }

        @Override
        public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
                throws IOException {
            OAuth2AuthorizedClient client = manager.authorize(authorizeRequest);
            if (client == null) {
                throw new IllegalStateException("No access token for client " + principal);
            }
            request.getHeaders().setBearerAuth(client.getAccessToken().getTokenValue());
            ClientHttpResponse response = execution.execute(request, body);
            if (response.getStatusCode().isSameCodeAs(HttpStatus.UNAUTHORIZED)) {
                log.warn("{} rejected the access token of client {}; the next attempt gets a new one",
                        request.getURI(), principal);
                tokens.removeAuthorizedClient(REGISTRATION, principal);
            }
            return response;
        }
    }
}
