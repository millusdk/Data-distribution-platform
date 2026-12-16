package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class JsonSchemaDocumentValidatorTest {

    private static final String SCHEMA = """
            {
              "type": "object",
              "required": ["id", "name"],
              "additionalProperties": false,
              "properties": {
                "id": { "type": "string" },
                "name": { "type": "string", "minLength": 1 },
                "price": { "type": ["number", "null"], "minimum": 0 },
                "updatedAt": { "type": "string", "format": "date-time" },
                "a": {}, "b": {}, "c": {}
              }
            }
            """;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final JsonSchemaDocumentValidator validator = validator(SCHEMA);

    @Test
    void matchingDocumentIsAccepted() {
        assertThatCode(() -> validate("{\"id\":\"1\",\"name\":\"Lamp\",\"price\":null,"
                + "\"updatedAt\":\"2026-12-16T10:15:30Z\"}")).doesNotThrowAnyException();
    }

    @Test
    void missingRequiredFieldIsUnprocessable() {
        assertThatExceptionOfType(UnprocessableEventException.class).isThrownBy(() -> validate("{\"id\":\"7\"}"))
                .withMessageContaining("Document 7 doesn't match product.schema.json")
                .withMessageContaining("name");
    }

    @Test
    void nullOrEmptyRequiredFieldIsUnprocessable() {
        assertThatExceptionOfType(UnprocessableEventException.class)
                .isThrownBy(() -> validate("{\"id\":\"7\",\"name\":null}"));
        assertThatExceptionOfType(UnprocessableEventException.class)
                .isThrownBy(() -> validate("{\"id\":\"7\",\"name\":\"\"}"));
    }

    @Test
    void typesRangesAndUnknownFieldsAreChecked() {
        assertThatExceptionOfType(UnprocessableEventException.class)
                .isThrownBy(() -> validate("{\"id\":\"7\",\"name\":\"Lamp\",\"price\":\"cheap\"}"))
                .withMessageContaining("price");
        assertThatExceptionOfType(UnprocessableEventException.class)
                .isThrownBy(() -> validate("{\"id\":\"7\",\"name\":\"Lamp\",\"price\":-1}"))
                .withMessageContaining("price");
        assertThatExceptionOfType(UnprocessableEventException.class)
                .isThrownBy(() -> validate("{\"id\":\"7\",\"name\":\"Lamp\",\"colour\":\"red\"}"))
                .withMessageContaining("colour");
    }

    @Test
    void formatsAreAsserted() {
        assertThatExceptionOfType(UnprocessableEventException.class)
                .isThrownBy(() -> validate("{\"id\":\"7\",\"name\":\"Lamp\",\"updatedAt\":\"yesterday\"}"))
                .withMessageContaining("updatedAt");
    }

    @Test
    void longErrorListsAreShortened() {
        assertThatExceptionOfType(UnprocessableEventException.class)
                .isThrownBy(() -> validate("{\"x1\":1,\"x2\":2,\"x3\":3,\"x4\":4,\"x5\":5,\"x6\":6}"))
                .withMessageContaining("more)");
    }

    @Test
    void documentsOfCustomLoadersAreConvertedToJsonFirst() {
        record Item(String id, String name) {
        }
        assertThatCode(() -> validator.validate("1", new Item("1", "Lamp"))).doesNotThrowAnyException();
        assertThatExceptionOfType(UnprocessableEventException.class)
                .isThrownBy(() -> validator.validate("1", new Item("1", null)));
    }

    @Test
    void invalidSchemaStopsTheStartup() {
        assertThatIllegalStateException().isThrownBy(() -> validator("{ not json"))
                .withMessageContaining("product.schema.json is not a valid JSON Schema");
        assertThatIllegalStateException().isThrownBy(() -> validator("{\"type\": 12}"))
                .withMessageContaining("product.schema.json");
    }

    private void validate(String json) {
        String id = jsonMapper.readTree(json).path("id").asString("7");
        validator.validate(id, RawJson.of(json));
    }

    private JsonSchemaDocumentValidator validator(String schema) {
        return new JsonSchemaDocumentValidator(schema.getBytes(StandardCharsets.UTF_8), "product.schema.json",
                jsonMapper);
    }
}
