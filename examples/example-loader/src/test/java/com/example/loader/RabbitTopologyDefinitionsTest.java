package com.example.loader;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

import com.example.dataplatform.contract.Topology;
import com.example.dataplatform.loader.LoaderProperties;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.io.ClassPathResource;

/**
 * The broker bootstrap (infra/rabbitmq/definitions/topology.json) must create exactly the
 * topology this loader's configuration expects. RabbitMQ only applies queue arguments when a
 * queue is created, so a mismatch would otherwise go unnoticed until retries behave differently.
 */
class RabbitTopologyDefinitionsTest {

    private static final File TOPOLOGY = new File("../../infra/rabbitmq/definitions/topology.json");

    @Test
    void bootstrapMatchesTheLoaderConfiguration() throws Exception {
        LoaderProperties properties = loaderProperties();
        JsonNode topology = JsonMapper.builder().build().readTree(TOPOLOGY);
        String system = properties.system();
        String dlq = Topology.deadLetterQueue(system, properties.entityType());

        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("x-queue-type", "quorum");
        expected.put("x-delivery-limit", (long) properties.retry().maxRetries());
        expected.put("x-delayed-retry-type", "failed");
        expected.put("x-delayed-retry-min", properties.retry().baseDelay().toMillis());
        expected.put("x-delayed-retry-max", properties.retry().maxDelay().toMillis());
        expected.put("x-dead-letter-exchange", Topology.deadLetterExchange(system));
        expected.put("x-dead-letter-routing-key", dlq);
        assertThat(arguments(find(topology, "queues", properties.queueName()))).isEqualTo(expected);
        assertThat(arguments(find(topology, "queues", dlq))).isEqualTo(Map.of("x-queue-type", "quorum"));

        assertThat(find(topology, "exchanges", Topology.exchange(system)).path("type").asString()).isEqualTo("topic");
        assertThat(find(topology, "exchanges", Topology.deadLetterExchange(system)).path("type").asString())
                .isEqualTo("direct");
        assertThat(find(topology, "exchanges", properties.refreshExchangeName()).path("type").asString())
                .isEqualTo("direct");
        assertThat(binding(topology, Topology.exchange(system), properties.queueName()))
                .isEqualTo(Topology.routingKey(properties.entityType()));
        assertThat(binding(topology, properties.refreshExchangeName(), properties.queueName()))
                .isEqualTo(Topology.routingKey(properties.entityType()));
        assertThat(binding(topology, Topology.deadLetterExchange(system), dlq)).isEqualTo(dlq);
    }

    private static LoaderProperties loaderProperties() throws Exception {
        MutablePropertySources sources = new MutablePropertySources();
        new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"))
                .forEach(sources::addLast);
        return new Binder(ConfigurationPropertySources.from(sources))
                .bind("dataplatform.loader", LoaderProperties.class).get();
    }

    private static JsonNode find(JsonNode topology, String kind, String name) {
        for (JsonNode node : topology.path(kind)) {
            if (name.equals(node.path("name").asString())) {
                return node;
            }
        }
        throw new AssertionError(TOPOLOGY + " has no " + kind + " entry named " + name);
    }

    private static Map<String, Object> arguments(JsonNode node) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        node.path("arguments").properties().forEach(entry -> arguments.put(entry.getKey(),
                entry.getValue().isNumber() ? (Object) entry.getValue().asLong() : entry.getValue().asString()));
        return arguments;
    }

    private static String binding(JsonNode topology, String source, String destination) {
        for (JsonNode node : topology.path("bindings")) {
            if (source.equals(node.path("source").asString()) && destination.equals(node.path("destination").asString())) {
                return node.path("routing_key").asString();
            }
        }
        throw new AssertionError(TOPOLOGY + " has no binding from " + source + " to " + destination);
    }
}
