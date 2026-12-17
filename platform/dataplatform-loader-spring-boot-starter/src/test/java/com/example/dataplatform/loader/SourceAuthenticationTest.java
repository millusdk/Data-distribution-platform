package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatException;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class SourceAuthenticationTest {

    private static final String URL = "https://internal/api/things/{id}";
    private static final int MAX_RESPONSE_SIZE = 10 * 1024 * 1024;
    private static final String TOKEN_URI = "https://keycloak/realms/internal/protocol/openid-connect/token";
    private static final String BODY = "{\"id\": \"1\"}";

    private final RestClient.Builder builder = RestClient.builder();

    @Test
    void basicSendsTheCredentialsWithEveryRequest() {
        builder.requestInterceptor(SourceAuthentication.basic(new LoaderProperties.Auth.Basic("loader", "s3cret")));
        MockRestServiceServer source = MockRestServiceServer.bindTo(builder).build();
        source.expect(requestTo("https://internal/api/things/1"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Basic bG9hZGVyOnMzY3JldA=="))
                .andRespond(withSuccess(BODY, MediaType.APPLICATION_JSON));

        assertThat(loader().fetch("1")).isPresent();
        source.verify();
    }

    @Test
    void oauth2AsksForATokenWithTheClientIdOnlyAndSendsItAsBearerToken() {
        TokenEndpoint keycloak = new TokenEndpoint(300);
        MockRestServiceServer source = oauth2Source(keycloak, List.of("source:read"));
        source.expect(requestTo("https://internal/api/things/1"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer token-1"))
                .andRespond(withSuccess(BODY, MediaType.APPLICATION_JSON));

        assertThat(loader().fetch("1")).isPresent();

        MockClientHttpRequest tokenRequest = keycloak.requests.getFirst();
        assertThat(tokenRequest.getMethod()).isEqualTo(HttpMethod.POST);
        assertThat(tokenRequest.getURI()).hasToString(TOKEN_URI);
        // tls_client_auth: the client certificate authenticates the client, not a secret
        assertThat(tokenRequest.getHeaders().containsHeader(HttpHeaders.AUTHORIZATION)).isFalse();
        assertThat(tokenRequest.getBodyAsString())
                .contains("grant_type=client_credentials", "client_id=dp-loader", "scope=source%3Aread")
                .doesNotContain("client_secret");
    }

    @Test
    void tokenIsReusedUntilShortlyBeforeItExpires() {
        TokenEndpoint keycloak = new TokenEndpoint(300);
        MockRestServiceServer source = oauth2Source(keycloak, List.of());
        source.expect(ExpectedCount.times(3), requestTo("https://internal/api/things/1"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer token-1"))
                .andRespond(withSuccess(BODY, MediaType.APPLICATION_JSON));

        HttpJsonEntityLoader loader = loader();
        for (int i = 0; i < 3; i++) {
            loader.fetch("1");
        }

        assertThat(keycloak.requests).hasSize(1);
    }

    @Test
    void tokenThatExpiresWithinTheClockSkewIsRenewed() {
        TokenEndpoint keycloak = new TokenEndpoint(30); // less than the 60 s clock skew
        MockRestServiceServer source = oauth2Source(keycloak, List.of());
        source.expect(requestTo("https://internal/api/things/1"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer token-1"))
                .andRespond(withSuccess(BODY, MediaType.APPLICATION_JSON));
        source.expect(requestTo("https://internal/api/things/1"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer token-2"))
                .andRespond(withSuccess(BODY, MediaType.APPLICATION_JSON));

        HttpJsonEntityLoader loader = loader();
        loader.fetch("1");
        loader.fetch("1");

        assertThat(keycloak.requests).hasSize(2);
    }

    @Test
    void rejectedTokenIsDroppedSoTheRetryGetsANewOne() {
        TokenEndpoint keycloak = new TokenEndpoint(300);
        MockRestServiceServer source = oauth2Source(keycloak, List.of());
        source.expect(requestTo("https://internal/api/things/1"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer token-1"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        source.expect(requestTo("https://internal/api/things/1"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer token-2"))
                .andRespond(withSuccess(BODY, MediaType.APPLICATION_JSON));

        HttpJsonEntityLoader loader = loader();
        assertThatException().isThrownBy(() -> loader.fetch("1"))
                .isNotInstanceOf(UnprocessableEventException.class)
                .withMessageContaining("401");
        assertThat(loader.fetch("1")).isPresent();
    }

    @Test
    void failingTokenEndpointIsATransientError() {
        TokenEndpoint keycloak = new TokenEndpoint(300);
        keycloak.fail = true;
        oauth2Source(keycloak, List.of());

        assertThatException().isThrownBy(() -> loader().fetch("1"))
                .isNotInstanceOf(UnprocessableEventException.class)
                .withMessageContaining("invalid_client");
    }

    private MockRestServiceServer oauth2Source(TokenEndpoint keycloak, List<String> scopes) {
        builder.requestInterceptor(SourceAuthentication.oauth2(
                new LoaderProperties.Auth.OAuth2(TOKEN_URI, "dp-loader", "unused-here", scopes), keycloak));
        return MockRestServiceServer.bindTo(builder).build();
    }

    private HttpJsonEntityLoader loader() {
        return new HttpJsonEntityLoader(builder.build(), URL, JsonMapper.builder().build(), MAX_RESPONSE_SIZE);
    }

    /** A token endpoint that hands out token-1, token-2, ... and records the requests. */
    private static final class TokenEndpoint implements ClientHttpRequestFactory {

        final List<MockClientHttpRequest> requests = new CopyOnWriteArrayList<>();
        private final AtomicInteger issued = new AtomicInteger();
        private final int expiresIn;
        boolean fail;

        TokenEndpoint(int expiresIn) {
            this.expiresIn = expiresIn;
        }

        @Override
        public MockClientHttpRequest createRequest(java.net.URI uri, HttpMethod method) {
            MockClientHttpRequest request = new MockClientHttpRequest(method, uri);
            String body = fail
                    ? "{\"error\":\"invalid_client\",\"error_description\":\"Client certificate missing\"}"
                    : "{\"access_token\":\"token-" + issued.incrementAndGet() + "\",\"token_type\":\"Bearer\","
                            + "\"expires_in\":" + expiresIn + "}";
            MockClientHttpResponse response = new MockClientHttpResponse(body.getBytes(StandardCharsets.UTF_8),
                    fail ? HttpStatus.UNAUTHORIZED : HttpStatus.OK);
            response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
            request.setResponse(response);
            requests.add(request);
            return request;
        }
    }
}
