package com.example.dataplatform.loader.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.example.dataplatform.contract.Topology;
import com.example.dataplatform.loader.EntityRefresher;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * A loader against real RabbitMQ 4.3 and Elasticsearch: events published to the system's
 * exchange, and refreshes through its refresh exchange, end up in the index, failures are
 * retried by the broker's delayed retry, what cannot be processed reaches the dead-letter queue
 * with its reason, and every handled message is recorded in the system's event log.
 */
@SpringBootTest(classes = LoaderTestApplication.class, properties = {
        "dataplatform.loader.system=it-loader",
        "dataplatform.loader.entity-type=item",
        "dataplatform.loader.retry.max-retries=2",
        "dataplatform.loader.retry.base-delay=1s",
        "dataplatform.loader.refresh.enabled=false",
        "dataplatform.loader.event-log.enabled=true",
        "dataplatform.loader.event-log.flush-interval=200ms" })
class LoaderIT {

    private static final String SYSTEM = "it-loader";
    private static final String INDEX = Topology.index(SYSTEM, "item");
    private static final String DEAD_LETTERS = Topology.deadLetterQueue(SYSTEM, "item");
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private static final ElasticsearchClient elasticsearch = Infrastructure.elasticsearch();

    @Autowired
    private RabbitTemplate rabbit;

    @Autowired
    private FakeSource source;

    @Autowired
    private EntityRefresher refresher;

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        Infrastructure.register(registry);
    }

    @BeforeAll
    static void createTopology() {
        // Before the Spring context starts: the loader checks that its queues exist
        Infrastructure.importTopology("it-loader-topology.json");
    }

    @BeforeAll
    static void createIndex() {
        Infrastructure.createIndex(elasticsearch, INDEX, ElasticsearchDocumentStoreIT.MAPPING);
        Infrastructure.applyLoaderEventsTemplate(elasticsearch);
    }

    @Test
    void anExistingEntityIsStoredAndOneThatIsGoneIsRemoved() {
        source.put("1", Map.of("name", "Mug", "price", 4.5));

        publish("1");

        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(document("1"))
                .containsEntry("name", "Mug")
                .containsKey("_dp"));

        source.remove("1");
        publish("1");

        await().atMost(TIMEOUT).until(() -> document("1") == null);
    }

    @Test
    void aRefreshGoesThroughTheRefreshExchangeAndIsRecordedWithItsOrigin() {
        source.put("6", Map.of("name", "Stool"));

        refresher.refresh(List.of("6"), "manual");

        await().atMost(TIMEOUT).until(() -> document("6") != null);
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(loaderEvents("6")).singleElement()
                .satisfies(entry -> assertThat(entry)
                        .containsEntry("system", SYSTEM)
                        .containsEntry("entityType", "item")
                        .containsEntry("outcome", "stored")
                        .containsEntry("origin", "manual")
                        .containsEntry("attempt", 1)
                        .containsKeys("@timestamp", "eventId", "messageId", "instance")));
    }

    @Test
    void aRetriedEventIsRecordedForEachAttempt() {
        source.put("7", Map.of("name", "Rug"));
        source.failNext("7", 1);

        publish("7");

        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(loaderEvents("7"))
                .extracting(entry -> entry.get("outcome"), entry -> entry.get("attempt"))
                .containsExactlyInAnyOrder(tuple("retried", 1), tuple("stored", 2)));
    }

    @Test
    void anEventWithAChangeTypeFromEarlierVersionsIsProcessed() {
        source.put("5", Map.of("name", "Shelf"));

        send("{\"entityType\":\"item\",\"entityId\":\"5\",\"changeType\":\"UPDATED\"}".getBytes());

        await().atMost(TIMEOUT).until(() -> document("5") != null);
    }

    @Test
    void aFailedFetchIsRetriedAfterTheBaseDelay() {
        source.put("2", Map.of("name", "Lamp"));
        source.failNext("2", 1);
        long start = System.nanoTime();

        publish("2");

        await().atMost(TIMEOUT).until(() -> document("2") != null);
        assertThat(source.fetches("2")).isEqualTo(2);
        // The broker held the message for base-delay (1s) before the second attempt
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(900));
    }

    @Test
    void anEventThatKeepsFailingIsDeadLetteredAfterItsLastRetry() {
        source.put("3", Map.of("name", "Chair"));
        source.failNext("3", Integer.MAX_VALUE);

        String messageId = publish("3");

        Message deadLetter = awaitDeadLetter(messageId);
        assertThat(source.fetches("3")).isEqualTo(3); // first attempt and 2 retries
        assertThat(deadLetter.getMessageProperties().<Object>getHeader("x-dp-attempts")).isEqualTo(3L);
        assertThat(deadLetter.getMessageProperties().<String>getHeader("x-dp-error"))
                .contains("Source unavailable for 3");
        assertThat(deadLetter.getMessageProperties().<String>getHeader("x-dp-original-queue"))
                .isEqualTo(Topology.queue(SYSTEM, "item"));
    }

    @Test
    void aMalformedEventIsDeadLetteredAtOnce() {
        String messageId = send("not json".getBytes());

        Message deadLetter = awaitDeadLetter(messageId);
        assertThat(deadLetter.getMessageProperties().<Object>getHeader("x-dp-attempts")).isEqualTo(1L);
        assertThat(new String(deadLetter.getBody())).isEqualTo("not json");
    }

    @Test
    void aDocumentElasticsearchRejectsIsDeadLetteredWithoutRetries() {
        source.put("4", Map.of("name", "Desk", "colour", "oak"));

        String messageId = publish("4");

        Message deadLetter = awaitDeadLetter(messageId);
        assertThat(source.fetches("4")).isEqualTo(1);
        assertThat(deadLetter.getMessageProperties().<String>getHeader("x-dp-error"))
                .contains("dynamic introduction of [colour]");
    }

    private String publish(String id) {
        return send(("{\"sourceSystem\":\"" + SYSTEM + "\",\"entityType\":\"item\",\"entityId\":\"" + id
                + "\"}").getBytes());
    }

    private String send(byte[] body) {
        String messageId = UUID.randomUUID().toString();
        rabbit.send(Topology.exchange(SYSTEM), Topology.routingKey("item"),
                MessageBuilder.withBody(body).setMessageId(messageId).build());
        return messageId;
    }

    /** Reads the dead-letter queue until the message arrives; others are dropped. */
    private Message awaitDeadLetter(String messageId) {
        Message[] found = new Message[1];
        await().atMost(TIMEOUT).until(() -> {
            Message message = rabbit.receive(DEAD_LETTERS, 1000);
            if (message != null && messageId.equals(message.getMessageProperties().getMessageId())) {
                found[0] = message;
            }
            return found[0] != null;
        });
        return found[0];
    }

    /** What the system's loaders recorded for the entity, from its event log data stream. */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> loaderEvents(String entityId) throws IOException {
        String dataStream = Topology.loaderEvents(SYSTEM);
        elasticsearch.indices().refresh(r -> r.index(dataStream).ignoreUnavailable(true));
        return elasticsearch.search(s -> s.index(dataStream).ignoreUnavailable(true)
                        .query(q -> q.term(t -> t.field("entityId").value(entityId))), Map.class)
                .hits().hits().stream().map(hit -> (Map<String, Object>) hit.source()).toList();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> document(String id) throws IOException {
        return elasticsearch.get(g -> g.index(INDEX).id(id), Map.class).source();
    }
}
