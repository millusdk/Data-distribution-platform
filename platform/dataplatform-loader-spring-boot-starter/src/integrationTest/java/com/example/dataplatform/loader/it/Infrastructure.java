package com.example.dataplatform.loader.it;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.transport.rest5_client.Rest5ClientTransport;
import co.elastic.clients.transport.rest5_client.low_level.Rest5Client;
import co.elastic.clients.json.jackson.Jackson3JsonpMapper;
import org.apache.hc.core5.http.HttpHost;
import org.testcontainers.elasticsearch.ElasticsearchContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;

import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * RabbitMQ and Elasticsearch, the versions the platform runs on, started once per test JVM and
 * shared by all test classes. Each test class uses its own system name, so their queues and
 * indexes don't meet.
 */
public final class Infrastructure {

    public static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:4.3-management");

    public static final ElasticsearchContainer ELASTICSEARCH =
            new ElasticsearchContainer("docker.elastic.co/elasticsearch/elasticsearch:9.5.6")
                    .withEnv("xpack.security.enabled", "false")
                    .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m")
                    // Elasticsearch can take over a minute to start on a busy machine
                    .withStartupTimeout(Duration.ofMinutes(3));

    static {
        RABBIT.start();
        ELASTICSEARCH.start();
    }

    private Infrastructure() {
    }

    /** Points Spring Boot at the containers. */
    public static void register(DynamicPropertyRegistry registry) {
        registry.add("spring.rabbitmq.host", RABBIT::getHost);
        registry.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        registry.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
        registry.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
        registry.add("spring.elasticsearch.uris", () -> "http://" + ELASTICSEARCH.getHttpHostAddress());
    }

    /**
     * Imports RabbitMQ definitions (exchanges, queues, bindings) from the test classpath, as the
     * broker's bootstrap does with topology.json. Loaders don't create their queues.
     */
    public static void importTopology(String resource) {
        try (InputStream in = Infrastructure.class.getResourceAsStream("/" + resource)) {
            String credentials = Base64.getEncoder().encodeToString(
                    (RABBIT.getAdminUsername() + ":" + RABBIT.getAdminPassword()).getBytes(StandardCharsets.UTF_8));
            HttpRequest request = HttpRequest.newBuilder(URI.create(RABBIT.getHttpUrl() + "/api/definitions"))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Basic " + credentials)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(in.readAllBytes()))
                    .build();
            try (HttpClient http = HttpClient.newHttpClient()) {
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() / 100 != 2) {
                    throw new IllegalStateException("Importing " + resource + " failed: " + response.statusCode()
                            + " " + response.body());
                }
            }
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    /** A client of its own, for setting up and checking indexes outside a Spring context. */
    public static ElasticsearchClient elasticsearch() {
        Rest5Client restClient = Rest5Client.builder(
                new HttpHost("http", ELASTICSEARCH.getHost(), ELASTICSEARCH.getMappedPort(9200))).build();
        return new ElasticsearchClient(new Rest5ClientTransport(restClient, new Jackson3JsonpMapper()));
    }

    /**
     * Applies the lifecycle policy and index template of the loader event logs from
     * {@code infra/elasticsearch}, as the hosting provider's bootstrap does, so the tests use
     * the real definitions.
     */
    public static void applyLoaderEventsTemplate(ElasticsearchClient client) {
        Path infra = Path.of("../../infra/elasticsearch");
        try (Reader policy = Files.newBufferedReader(infra.resolve("lifecycle-policies/dp-loader-events.json"));
                Reader template = Files.newBufferedReader(infra.resolve("index-templates/dp-loader-events.json"))) {
            client.ilm().putLifecycle(p -> p.name("dp-loader-events").withJson(policy));
            client.indices().putIndexTemplate(p -> p.name("dp-loader-events").withJson(template));
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /**
     * Creates an index with the given mapping (JSON) and the alias the platform writes through,
     * as the hosting provider's bootstrap does. Replaces an index left by an earlier run.
     */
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
