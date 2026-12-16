package com.example.dataplatform.loader;

import java.util.Optional;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

/**
 * Loads an entity with an HTTP GET and stores the response body as is. The loader does not
 * know or care about the structure of the data; it only checks that the body is a JSON
 * object, which is what Elasticsearch stores.
 * <ul>
 * <li>{@code 200}: the body is the current state of the entity and is stored.</li>
 * <li>{@code 404} or {@code 410}: the entity no longer exists and is removed.</li>
 * <li>Any other status or I/O error: the event is retried and finally dead-lettered.</li>
 * </ul>
 */
public class HttpJsonEntityLoader implements EntityLoader<RawJson> {

    private final RestClient client;
    private final String sourceUrl;
    private final JsonMapper jsonMapper;

    /**
     * @param sourceUrl URL template of the entity, with {@code {id}} as placeholder for the
     *                  entity id, e.g. {@code http://internal:8081/api/products/{id}}
     */
    public HttpJsonEntityLoader(RestClient client, String sourceUrl, JsonMapper jsonMapper) {
        if (sourceUrl == null || !sourceUrl.contains("{id}")) {
            throw new IllegalStateException(
                    "Property 'dataplatform.loader.source-url' must contain the placeholder {id}, but is: " + sourceUrl);
        }
        this.client = client;
        this.sourceUrl = sourceUrl;
        this.jsonMapper = jsonMapper;
    }

    @Override
    public Optional<RawJson> fetch(String entityId) {
        ResponseEntity<byte[]> response = client.get()
                .uri(sourceUrl, entityId)
                .accept(MediaType.APPLICATION_JSON)
                .exchange((request, res) -> ResponseEntity.status(res.getStatusCode())
                        .body(res.getStatusCode().is2xxSuccessful() ? res.getBody().readAllBytes() : null));

        if (response.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)
                || response.getStatusCode().isSameCodeAs(HttpStatus.GONE)) {
            return Optional.empty();
        }
        if (!response.getStatusCode().isSameCodeAs(HttpStatus.OK)) {
            throw new IllegalStateException("GET " + describe(entityId) + " returned " + response.getStatusCode());
        }
        byte[] body = response.getBody();
        if (body == null || body.length == 0) {
            throw new UnprocessableEventException("GET " + describe(entityId) + " returned an empty body");
        }
        requireJsonObject(entityId, body);
        return Optional.of(RawJson.of(body));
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
}
