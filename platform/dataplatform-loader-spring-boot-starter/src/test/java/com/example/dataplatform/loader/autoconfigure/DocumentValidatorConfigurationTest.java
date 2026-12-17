package com.example.dataplatform.loader.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import com.example.dataplatform.loader.DocumentValidator;
import com.example.dataplatform.loader.JsonSchemaDocumentValidator;
import com.example.dataplatform.loader.LoaderProperties;
import com.example.dataplatform.loader.TestProperties;
import com.example.dataplatform.loader.UnprocessableEventException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;

class DocumentValidatorConfigurationTest {

    private final DataPlatformLoaderAutoConfiguration configuration = new DataPlatformLoaderAutoConfiguration();
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Test
    void withoutSchemaEveryDocumentIsAccepted() throws Exception {
        assertThat(configuration.dataPlatformDocumentValidator(properties(null), new DefaultResourceLoader(),
                jsonMapper)).isSameAs(DocumentValidator.NONE);
    }

    @Test
    void schemaIsLoadedFromItsLocation() throws Exception {
        ResourceLoader resources = resources(Map.of("memory:item.schema.json",
                "{\"type\":\"object\",\"required\":[\"name\"]}"));

        DocumentValidator validator = configuration.dataPlatformDocumentValidator(
                properties("memory:item.schema.json"), resources, jsonMapper);

        assertThat(validator).isInstanceOf(JsonSchemaDocumentValidator.class);
        assertThatExceptionOfType(UnprocessableEventException.class)
                .isThrownBy(() -> validator.validate("1", jsonMapper.createObjectNode()))
                .withMessageContaining("memory:item.schema.json");
    }

    @Test
    void missingSchemaStopsTheStartup() {
        assertThatIllegalStateException().isThrownBy(() -> configuration.dataPlatformDocumentValidator(
                properties("classpath:schemas/nope.schema.json"), new DefaultResourceLoader(), jsonMapper))
                .withMessageContaining("classpath:schemas/nope.schema.json does not exist");
    }

    private static LoaderProperties properties(String schema) {
        return TestProperties.loader("system", "demo", "entity-type", "item", "schema", schema);
    }

    private static ResourceLoader resources(Map<String, String> files) {
        return new DefaultResourceLoader() {
            @Override
            public Resource getResource(String location) {
                String content = files.get(location);
                return content != null ? new ByteArrayResource(content.getBytes(StandardCharsets.UTF_8))
                        : super.getResource(location);
            }
        };
    }
}
