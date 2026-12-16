package com.example.dataplatform.loader;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.VersionType;
import co.elastic.clients.elasticsearch.indices.CreateIndexRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;

/**
 * {@link DocumentStore} backed by Elasticsearch.
 * <p>
 * Each entity type is stored in its own index, addressed through an alias
 * ({@code dp-<system>-<entityType>}) that points to a physical index
 * ({@code dp-<system>-<entityType>-000001}). Services always read through the alias, so an
 * index can later be rebuilt with a new mapping and swapped in without downtime.
 */
public class ElasticsearchDocumentStore implements DocumentStore {

    private static final Logger log = LoggerFactory.getLogger(ElasticsearchDocumentStore.class);

    private final ElasticsearchClient client;
    private final EntityLoaderRegistry registry;
    private final ResourceLoader resourceLoader;
    private final Set<String> knownIndexes = ConcurrentHashMap.newKeySet();

    public ElasticsearchDocumentStore(ElasticsearchClient client, EntityLoaderRegistry registry,
            ResourceLoader resourceLoader) {
        this.client = client;
        this.registry = registry;
        this.resourceLoader = resourceLoader;
    }

    @Override
    public void ensureIndex(String entityType) {
        String alias = registry.indexName(entityType);
        if (knownIndexes.contains(alias)) {
            return;
        }
        try {
            if (!client.indices().exists(e -> e.index(alias)).value()) {
                createIndex(alias, registry.mappingLocation(entityType));
            }
            knownIndexes.add(alias);
        }
        catch (IOException ex) {
            throw new UncheckedIOException("Could not check or create index " + alias, ex);
        }
    }

    private void createIndex(String alias, String mappingLocation) throws IOException {
        String physicalIndex = alias + "-000001";
        Resource mapping = resourceLoader.getResource(mappingLocation);
        CreateIndexRequest.Builder request = new CreateIndexRequest.Builder();
        if (mapping.exists()) {
            try (InputStream json = mapping.getInputStream()) {
                request.withJson(json);
            }
        }
        else {
            log.warn("No index definition found at {}; index {} uses dynamic mapping", mappingLocation, alias);
        }
        request.index(physicalIndex).aliases(alias, a -> a.isWriteIndex(true));
        try {
            client.indices().create(request.build());
            log.info("Created index {} with alias {}", physicalIndex, alias);
        }
        catch (ElasticsearchException ex) {
            // Another loader instance may have created it concurrently
            if (!"resource_already_exists_exception".equals(ex.error().type())) {
                throw ex;
            }
        }
    }

    @Override
    public boolean upsert(String index, String id, Object document, OptionalLong version) {
        try {
            client.index(i -> {
                i.index(index).id(id).document(document);
                if (version.isPresent()) {
                    i.version(version.getAsLong()).versionType(VersionType.ExternalGte);
                }
                return i;
            });
            return true;
        }
        catch (ElasticsearchException ex) {
            if (ex.status() == 409) {
                // The index already holds a newer version: this event is stale, nothing to do
                log.debug("Skipped stale write of {}/{} (version {})", index, id, version);
                return false;
            }
            throw ex;
        }
        catch (IOException ex) {
            throw new UncheckedIOException("Could not write document " + index + "/" + id, ex);
        }
    }

    @Override
    public void delete(String index, String id) {
        try {
            client.delete(d -> d.index(index).id(id));
        }
        catch (ElasticsearchException ex) {
            if (ex.status() != 404) {
                throw ex;
            }
        }
        catch (IOException ex) {
            throw new UncheckedIOException("Could not delete document " + index + "/" + id, ex);
        }
    }
}
