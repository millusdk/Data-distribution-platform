package com.example.dataplatform.service.it;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.time.Duration;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.json.jackson.Jackson3JsonpMapper;
import co.elastic.clients.transport.rest5_client.Rest5ClientTransport;
import co.elastic.clients.transport.rest5_client.low_level.Rest5Client;
import org.apache.hc.core5.http.HttpHost;
import org.testcontainers.elasticsearch.ElasticsearchContainer;

/** Elasticsearch, the version the platform runs on, started once per test JVM. */
public final class Infrastructure {

    public static final ElasticsearchContainer ELASTICSEARCH =
            new ElasticsearchContainer("docker.elastic.co/elasticsearch/elasticsearch:9.5.6")
                    .withEnv("xpack.security.enabled", "false")
                    .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m")
                    // Elasticsearch can take over a minute to start on a busy machine
                    .withStartupTimeout(Duration.ofMinutes(3));

    static {
        ELASTICSEARCH.start();
    }

    private Infrastructure() {
    }

    public static String uri() {
        return "http://" + ELASTICSEARCH.getHttpHostAddress();
    }

    /** A client of its own, for setting up indexes outside a Spring context. */
    public static ElasticsearchClient elasticsearch() {
        Rest5Client restClient = Rest5Client.builder(
                new HttpHost("http", ELASTICSEARCH.getHost(), ELASTICSEARCH.getMappedPort(9200))).build();
        return new ElasticsearchClient(new Rest5ClientTransport(restClient, new Jackson3JsonpMapper()));
    }

    /** Creates an index with the mapping and the alias, as the hosting provider's bootstrap does. */
    public static void createIndex(ElasticsearchClient client, String alias, String mappingJson) {
        String index = alias + "-000001";
        try {
            client.indices().delete(d -> d.index(index).ignoreUnavailable(true));
            client.indices().create(c -> c.index(index)
                    .aliases(alias, a -> a.isWriteIndex(true))
                    .mappings(m -> m.withJson(new StringReader(mappingJson))));
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
