package com.example.dataplatform.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Every index gets the mapping of the loader's hidden fields, whatever its definition says. */
class IndexMetadataMappingTest {

    @Test
    void addedNextToTheDefinitionsFields() {
        JsonNode definition = apply("""
                {"settings": {"number_of_shards": 1},
                 "mappings": {"dynamic": "strict", "properties": {"id": {"type": "keyword"}}}}
                """);

        assertThat(definition.path("settings").path("number_of_shards").asInt()).isEqualTo(1);
        assertThat(definition.path("mappings").path("dynamic").asString()).isEqualTo("strict");
        assertThat(definition.path("mappings").path("properties").path("id").path("type").asString())
                .isEqualTo("keyword");
        assertThat(definition.path("mappings").path("properties").path("_dp").toString())
                .isEqualTo("{\"properties\":{\"refreshedAt\":{\"type\":\"date\"}}}");
    }

    @Test
    void addedToADefinitionWithoutMappings() {
        JsonNode definition = apply("{}");

        assertThat(definition.path("mappings").path("properties").path("_dp").path("properties")
                .path("refreshedAt").path("type").asString()).isEqualTo("date");
    }

    @Test
    void aDefinitionThatIsNoJsonObjectIsRefused() {
        assertThatIllegalStateException().isThrownBy(() -> apply("[]")).withMessageContaining("not a JSON object");
    }

    private static JsonNode apply(String json) {
        InputStream result = IndexInitializer.withMetadataMapping(
                new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), "test.json");
        return JsonMapper.shared().readTree(result);
    }
}
