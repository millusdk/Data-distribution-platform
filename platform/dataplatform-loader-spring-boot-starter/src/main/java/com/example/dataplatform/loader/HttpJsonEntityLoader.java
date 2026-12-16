package com.example.dataplatform.loader;

import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/**
 * Loads an entity with an HTTP GET and stores the response body as is. The loader does not
 * know or care about the structure of the data; it only checks that the body is a JSON
 * object, which is what Elasticsearch stores.
 * <ul>
 * <li>{@code 200}: the body is the current state of the entity and is stored.</li>
 * <li>{@code 404} or {@code 410}: the entity no longer exists and is removed.</li>
 * <li>A body larger than the maximum response size, empty, or not a JSON object: the event is
 * dead-lettered at once.</li>
 * <li>Any other status, a timeout or another I/O error: the event is retried and finally
 * dead-lettered.</li>
 * </ul>
 * Timeouts are properties of the {@link RestClient}'s request factory; the auto-configuration
 * sets them from {@code dataplatform.loader.http.*}.
 */
public class HttpJsonEntityLoader implements EntityLoader<RawJson> {

    private final RestClient client;
    private final String sourceUrl;
    private final JsonMapper jsonMapper;
    private final int maxResponseSize;

    /** With the default maximum response size, see {@link LoaderProperties.Http}. */
    public HttpJsonEntityLoader(RestClient client, String sourceUrl, JsonMapper jsonMapper) {
        this(client, sourceUrl, jsonMapper, (int) LoaderProperties.Http.defaults().maxResponseSize().toBytes());
    }

    /**
     * @param sourceUrl       URL template of the entity, with {@code {id}} as placeholder for
     *                        the entity id, e.g. {@code http://internal:8081/api/products/{id}}
     * @param maxResponseSize largest response body in bytes that is accepted
     */
    public HttpJsonEntityLoader(RestClient client, String sourceUrl, JsonMapper jsonMapper, int maxResponseSize) {
        if (sourceUrl == null || !sourceUrl.contains("{id}")) {
            throw new IllegalStateException(
                    "Property 'dataplatform.loader.source-url' must contain the placeholder {id}, but is: " + sourceUrl);
        }
        if (maxResponseSize < 1) {
            throw new IllegalArgumentException("maxResponseSize must be positive, but is " + maxResponseSize);
        }
        this.client = client;
        this.sourceUrl = sourceUrl;
        this.jsonMapper = jsonMapper;
        this.maxResponseSize = maxResponseSize;
    }

    @Override
    public Optional<RawJson> fetch(String entityId) {
        Response response = client.get()
                .uri(sourceUrl, entityId)
                .accept(MediaType.APPLICATION_JSON)
                .exchange((request, res) -> res.getStatusCode().isSameCodeAs(HttpStatus.OK)
                        ? readBody(res.getStatusCode(), res.getHeaders().getContentLength(), res.getBody())
                        : new Response(res.getStatusCode(), null, false));

        if (response.status().isSameCodeAs(HttpStatus.NOT_FOUND) || response.status().isSameCodeAs(HttpStatus.GONE)) {
            return Optional.empty();
        }
        if (!response.status().isSameCodeAs(HttpStatus.OK)) {
            throw new IllegalStateException("GET " + describe(entityId) + " returned " + response.status());
        }
        if (response.tooLarge()) {
            throw new UnprocessableEventException("GET " + describe(entityId) + " returned more than "
                    + maxResponseSize + " bytes (dataplatform.loader.http.max-response-size)");
        }
        byte[] body = response.body();
        if (body == null || body.length == 0) {
            throw new UnprocessableEventException("GET " + describe(entityId) + " returned an empty body");
        }
        requireJsonObject(entityId, body);
        return Optional.of(RawJson.of(body));
    }

    /**
     * Reads at most one byte more than allowed, so an oversized body is detected without
     * holding all of it in memory. A declared length that is too large isn't read at all.
     */
    private Response readBody(HttpStatusCode status, long contentLength, InputStream body) throws IOException {
        if (contentLength > maxResponseSize) {
            return new Response(status, null, true);
        }
        byte[] bytes = body.readNBytes(maxResponseSize + 1);
        return bytes.length > maxResponseSize ? new Response(status, null, true) : new Response(status, bytes, false);
    }

    private void requireJsonObject(String entityId, byte[] body) {
        JsonNode node;
        try {
            node = jsonMapper.readTree(body);
        }
        catch (JacksonException ex) {
            throw new UnprocessableEventException("GET " + describe(entityId) + " did not return valid JSON", ex);
        }
        if (node == null || !node.isObject()) {
            throw new UnprocessableEventException("GET " + describe(entityId) + " did not return a JSON object");
        }
    }

    private String describe(String entityId) {
        return sourceUrl.replace("{id}", entityId);
    }

    private record Response(HttpStatusCode status, byte[] body, boolean tooLarge) {
    }
}
