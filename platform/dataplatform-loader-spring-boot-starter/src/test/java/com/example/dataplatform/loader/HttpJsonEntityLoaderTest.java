package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class HttpJsonEntityLoaderTest {

    private static final String URL = "http://internal/api/things/{id}";
    private static final int MAX_RESPONSE_SIZE = 10 * 1024 * 1024;

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final HttpJsonEntityLoader loader =
            new HttpJsonEntityLoader(builder.build(), URL, JsonMapper.builder().build(), MAX_RESPONSE_SIZE);

    @Test
    void returnsTheBodyAsJson() {
        String body = "{ \"id\": \"7\", \"nested\": { \"whatever\": true },  \"list\": [1, 2] }";
        server.expect(requestTo("http://internal/api/things/7")).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

        assertThat(loader.fetch("7")).contains(json(body));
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
    void bodyLargerThanTheMaximumIsUnprocessable() {
        RestClient.Builder small = RestClient.builder();
        MockRestServiceServer smallServer = MockRestServiceServer.bindTo(small).build();
        HttpJsonEntityLoader limited = new HttpJsonEntityLoader(small.build(), URL, JsonMapper.builder().build(), 22);
        smallServer.expect(requestTo("http://internal/api/things/1"))
                .andRespond(withSuccess("{\"id\": \"1\", \"x\": \"123\"}", MediaType.APPLICATION_JSON));
        smallServer.expect(requestTo("http://internal/api/things/2"))
                .andRespond(withSuccess("{\"id\": \"2\", \"x\": \"12\"}", MediaType.APPLICATION_JSON));

        assertThatExceptionOfType(UnprocessableEventException.class).isThrownBy(() -> limited.fetch("1"))
                .withMessageContaining("more than 22 bytes");
        assertThat(limited.fetch("2")).contains(json("{\"id\": \"2\", \"x\": \"12\"}"));
    }

    @Test
    void sourceUrlMustContainIdPlaceholder() {
        assertThatIllegalStateException().isThrownBy(
                () -> new HttpJsonEntityLoader(builder.build(), "http://internal/api/things", null, MAX_RESPONSE_SIZE));
    }

    private static ObjectNode json(String json) {
        return (ObjectNode) JsonMapper.shared().readTree(json);
    }
}
