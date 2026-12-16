package com.example.dataplatform.loader;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistryConfig;
import com.networknt.schema.SpecificationVersion;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Validates documents against a JSON Schema, see {@code dataplatform.loader.schema}.
 * <p>
 * Schemas without {@code $schema} are read as draft 2020-12. {@code format} keywords such as
 * {@code date-time} are checked, not only annotated. The schema must be self-contained:
 * references to other files or URLs are not fetched. Documents of a custom
 * {@link EntityLoader} are converted to JSON first.
 */
public class JsonSchemaDocumentValidator implements DocumentValidator {

    /** How many problems the error message lists; the rest are counted. */
    static final int MAX_LISTED_ERRORS = 5;

    private final Schema schema;
    private final String schemaName;
    private final JsonMapper jsonMapper;

    /**
     * @param schemaJson the schema document
     * @param schemaName where the schema comes from, for messages
     * @throws IllegalStateException if the schema can't be read
     */
    public JsonSchemaDocumentValidator(byte[] schemaJson, String schemaName, JsonMapper jsonMapper) {
        this.schemaName = schemaName;
        this.jsonMapper = jsonMapper;
        List<Error> schemaErrors;
        try {
            JsonNode schemaNode = jsonMapper.readTree(schemaJson);
            SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12,
                    builder -> builder.schemaRegistryConfig(SchemaRegistryConfig.builder()
                            .formatAssertionsEnabled(true)
                            .locale(Locale.ENGLISH)
                            .build()));
            // A mistake in the schema (e.g. "type": 12) could otherwise make it accept every
            // document, so the schema is checked against its meta-schema first. The library
            // ships the meta-schemas; nothing is fetched.
            SpecificationVersion version = SpecificationVersion.fromSchemaNode(schemaNode)
                    .orElse(SpecificationVersion.DRAFT_2020_12);
            schemaErrors = registry.getSchema(SchemaLocation.of(version.getDialectId())).validate(schemaNode);
            this.schema = registry.getSchema(schemaNode);
            this.schema.initializeValidators();
        }
        catch (RuntimeException ex) { // includes Jackson 3's unchecked JacksonException
            throw new IllegalStateException("Property 'dataplatform.loader.schema': " + schemaName
                    + " is not a valid JSON Schema: " + ex.getMessage(), ex);
        }
        if (!schemaErrors.isEmpty()) {
            throw new IllegalStateException("Property 'dataplatform.loader.schema': " + schemaName
                    + " is not a valid JSON Schema: " + describe(schemaErrors));
        }
    }

    @Override
    public void validate(String entityId, Object document) {
        JsonNode node = document instanceof RawJson raw ? jsonMapper.readTree(raw.bytes())
                : jsonMapper.valueToTree(document);
        List<Error> errors = schema.validate(node);
        if (!errors.isEmpty()) {
            throw new UnprocessableEventException("Document " + entityId + " doesn't match " + schemaName + ": "
                    + describe(errors));
        }
    }

    static String describe(List<Error> errors) {
        String listed = errors.stream().limit(MAX_LISTED_ERRORS).map(Error::toString)
                .collect(Collectors.joining("; "));
        int more = errors.size() - MAX_LISTED_ERRORS;
        return more > 0 ? listed + " (and " + more + " more)" : listed;
    }
}
