package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class HttpJsonEntityLoaderTest {

    private static final String URL = "http://internal/api/things/{id}";

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final HttpJsonEntityLoader loader =
            new HttpJsonEntityLoader(builder.build(), URL, JsonMapper.builder().build());

    @Test
    void storesTheBodyUnchanged() {
        String body = "{ \"id\": \"7\", \"nested\": { \"whatever\": true },  \"list\": [1, 2] }";
        server.expect(requestTo("http://internal/api/things/7")).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

        assertThat(loader.fetch("7")).contains(RawJson.of(body));
    }

    @Test
    void notFoundAndGoneMeanTheEntityNoLongerExists() {
        server.expect(requestTo("http://internal/api/things/1")).andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo("http://internal/api/things/2")).andRespond(withStatus(HttpStatus.GONE));

        assertThat(loader.fetch("1")).isEmpty();
        assertThat(loader.fetch("2")).isEmpty();
    }

    @Test
    void otherErrorsAreRetryable() {
        server.expect(requestTo("http://internal/api/things/1")).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThatIllegalStateException().isThrownBy(() -> loader.fetch("1")).withMessageContaining("503");
    }

    @Test
    void bodyThatIsNotAJsonObjectIsUnprocessable() {
        server.expect(requestTo("http://internal/api/things/1")).andRespond(withSuccess("[1,2]", MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://internal/api/things/2")).andRespond(withSuccess("<html>", MediaType.TEXT_HTML));

        assertThatExceptionOfType(UnprocessableEventException.class).isThrownBy(() -> loader.fetch("1"));
        assertThatExceptionOfType(UnprocessableEventException.class).isThrownBy(() -> loader.fetch("2"));
    }

    @Test
    void sourceUrlMustContainIdPlaceholder() {
        assertThatIllegalStateException().isThrownBy(
                () -> new HttpJsonEntityLoader(builder.build(), "http://internal/api/things", null));
    }
}
