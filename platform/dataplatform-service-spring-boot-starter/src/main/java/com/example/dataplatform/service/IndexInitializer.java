package com.example.dataplatform.service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Map;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.mapping.TypeMapping;
import co.elastic.clients.elasticsearch.indices.CreateIndexRequest;
import com.example.dataplatform.events.DocumentMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;

/**
 * Creates the indexes a service reads from, with the mapping the service needs for its
 * queries. The service owns its indexes because it is the part of the platform that depends
 * on their structure; the loaders only write the JSON they get from the internal systems.
 * <p>
 * For each configured alias, on startup:
 * <ul>
 * <li>if the alias does not exist, the physical index {@code <alias>-000001} is created with
 * the definition (settings and mappings) and the alias pointing to it;</li>
 * <li>if it exists, the mapping is updated. Elasticsearch only accepts additive changes (new
 * fields); anything else fails the startup and needs a reindex into a new index.</li>
 * </ul>
 * Both add the platform's own fields ({@link DocumentMetadata}) to the mapping, so the
 * loader can store them even under a {@code strict} mapping. A definition doesn't declare
 * them.
 */
public class IndexInitializer implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(IndexInitializer.class);

    private final ElasticsearchClient client;
    private final ResourceLoader resourceLoader;
    private final Map<String, String> indexes;

    /**
     * @param indexes index alias to the location of its definition, e.g.
     *                {@code dp-example-product -> classpath:elasticsearch/product.json}
     */
    public IndexInitializer(ElasticsearchClient client, ResourceLoader resourceLoader, Map<String, String> indexes) {
        this.client = client;
        this.resourceLoader = resourceLoader;
        this.indexes = indexes;
    }

    @Override
    public void afterPropertiesSet() {
        indexes.forEach(this::initialize);
    }

    void initialize(String alias, String definitionLocation) {
        CreateIndexRequest definition = readDefinition(alias, definitionLocation);
        try {
            if (client.indices().existsAlias(a -> a.name(alias)).value()) {
                updateMapping(alias, definition.mappings());
            }
            else {
                create(alias, definition);
            }
        }
        catch (IOException ex) {
            throw new UncheckedIOException("Could not initialize index " + alias, ex);
        }
    }

    private CreateIndexRequest readDefinition(String alias, String location) {
        Resource resource = resourceLoader.getResource(location);
        if (!resource.exists()) {
            throw new IllegalStateException("Index definition of " + alias + " not found at " + location);
        }
        try (InputStream json = resource.getInputStream()) {
            return new CreateIndexRequest.Builder()
                    .withJson(withMetadataMapping(json, location))
                    .index(alias + "-000001")
                    .aliases(alias, a -> a.isWriteIndex(true))
                    .build();
        }
        catch (IOException ex) {
            throw new UncheckedIOException("Could not read index definition " + location, ex);
        }
    }

    /**
     * Adds the mapping of {@link DocumentMetadata#FIELD} to the definition. The loader writes
     * that object into every document; services never read it.
     */
    static InputStream withMetadataMapping(InputStream json, String location) {
        try {
            ObjectNode definition = (ObjectNode) JsonMapper.shared().readTree(json);
            ObjectNode properties = definition.withObjectProperty("mappings").withObjectProperty("properties");
            properties.putObject(DocumentMetadata.FIELD)
                    .putObject("properties")
                    .putObject(DocumentMetadata.REFRESHED_AT).put("type", "date");
            return new ByteArrayInputStream(JsonMapper.shared().writeValueAsBytes(definition));
        }
        catch (JacksonException | ClassCastException ex) {
            throw new IllegalStateException("Index definition " + location + " is not a JSON object", ex);
        }
    }

    private void create(String alias, CreateIndexRequest request) throws IOException {
        try {
            client.indices().create(request);
            log.info("Created index {} with alias {}", request.index(), alias);
        }
        catch (ElasticsearchException ex) {
            // Another instance of the service may have created it at the same time
            if (!"resource_already_exists_exception".equals(ex.error().type())) {
                throw ex;
            }
        }
    }

    private void updateMapping(String alias, TypeMapping mapping) throws IOException {
        if (mapping == null) {
            return;
        }
        client.indices().putMapping(m -> {
            m.index(alias).properties(mapping.properties());
            if (mapping.dynamic() != null) {
                m.dynamic(mapping.dynamic());
            }
            return m;
        });
        log.info("Index {} is up to date with its mapping", alias);
    }
}
