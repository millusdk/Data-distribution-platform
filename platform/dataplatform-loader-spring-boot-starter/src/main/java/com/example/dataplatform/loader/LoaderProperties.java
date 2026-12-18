package com.example.dataplatform.loader;

import java.time.Duration;
import java.util.List;

import com.example.dataplatform.contract.Topology;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.hibernate.validator.constraints.time.DurationMin;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration of a loader application. A loader handles exactly one entity type of one
 * internal system: it consumes one queue and writes to one index.
 *
 * <pre>
 * dataplatform:
 *   loader:
 *     system: example
 *     entity-type: product
 *     source-url: http://internal:8081/api/products/{id}
 * </pre>
 *
 * Everything else has a default; the {@code @param} tags below describe each property.
 * <p>
 * Consumer concurrency and prefetch are configured with the standard
 * {@code spring.rabbitmq.listener.simple.*} properties. Retries are not: they are handled by
 * the broker (see {@link Retry}).
 * <p>
 * Default values are only those of {@code @DefaultValue}, and the constraints are checked when
 * the properties are bound: an invalid value stops the startup, naming the property. The
 * constructors only check what relates two values.
 *
 * @param system          logical name of the internal system, e.g. {@code example}
 * @param entityType      the entity type this loader handles, e.g. {@code product}
 * @param sourceUrl       URL template the entity is fetched from, with {@code {id}} as the
 *                        placeholder for the entity id. The starter then uses an
 *                        {@link HttpJsonEntityLoader}: no code is needed. Leave it out only
 *                        when the application provides its own {@link EntityLoader} bean.
 * @param index           Elasticsearch index alias to write to; defaults to
 *                        {@code dp-<system>-<entityType>}
 * @param retry           how failed events are retried before they are dead-lettered
 * @param http            how {@link HttpJsonEntityLoader} calls the source system
 * @param auth            how {@link HttpJsonEntityLoader} authenticates to the source system
 * @param schema          optional location of a JSON Schema every fetched document must match,
 *                        e.g. {@code classpath:schemas/product.schema.json}; a document that
 *                        doesn't match is dead-lettered instead of stored, see
 *                        {@link JsonSchemaDocumentValidator}
 * @param sequential      process events strictly one at a time, also across replicas of this
 *                        loader: one consumer thread, on a queue with a single active consumer
 *                        ({@code x-single-active-consumer}, set by whoever configures
 *                        RabbitMQ; the loader doesn't check it), so further replicas wait as
 *                        standbys. Off by default: events are processed concurrently, and two
 *                        events for the same entity processed at the same moment can, rarely,
 *                        store an older state. Turn it on for sources whose data must always
 *                        be correct; it overrides the listener's concurrency settings.
 * @param refresh         the background refresh of stored documents, see {@link Refresh}
 * @param eventLog        recording of processed events in Elasticsearch, see {@link EventLog}
 */
@ConfigurationProperties("dataplatform.loader")
@Validated
public record LoaderProperties(
        @NotBlank String system,
        @NotBlank String entityType,
        String sourceUrl,
        String index,
        @DefaultValue @Valid Retry retry,
        @DefaultValue @Valid Http http,
        @DefaultValue @Valid Auth auth,
        String schema,
        @DefaultValue("false") boolean sequential,
        @DefaultValue @Valid Refresh refresh,
        @DefaultValue @Valid EventLog eventLog) {

    public LoaderProperties {
        if (system != null && !system.isBlank() && entityType != null && !entityType.isBlank()) {
            // Checks that both are valid RabbitMQ and Elasticsearch names; a missing one is
            // reported by @NotBlank
            Topology.queue(system, entityType);
        }
        sourceUrl = blankToNull(sourceUrl);
        index = blankToNull(index);
        schema = blankToNull(schema);
    }

    /** The queue this loader consumes: {@code dp.<system>.<entityType>}. */
    public String queueName() {
        return Topology.queue(system, entityType);
    }

    /** The dead-letter queue of {@link #queueName()}: {@code dp.<system>.<entityType>.dlq}. */
    public String deadLetterQueueName() {
        return Topology.deadLetterQueue(queueName());
    }

    /** The exchange refresh events go through: {@code dp.<system>.refresh}. */
    public String refreshExchangeName() {
        return Topology.refreshExchange(system);
    }

    /** The index alias this loader writes to. */
    public String indexName() {
        return index != null ? index : Topology.index(system, entityType);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /**
     * Retries of events that failed with a transient error (source system or Elasticsearch
     * unavailable, index missing, ...). They use the delayed retry of RabbitMQ 4.3 quorum
     * queues: the loader rejects the message, and the broker holds it for a delay before it
     * delivers it again. The consumer is not blocked in the meantime.
     * <p>
     * The delay grows linearly with the number of failed attempts, up to {@code maxDelay}:
     * retry <i>n</i> waits {@code min(n × baseDelay, maxDelay)}. With the defaults, the retries
     * wait 1, 2, 3, 4 and 5 minutes. When the last retry fails as well, the event is moved to
     * the dead-letter queue. Events that can never succeed are dead-lettered at once.
     * <p>
     * The queue in RabbitMQ should have matching settings (arguments or a policy, set by whoever
     * configures RabbitMQ). If they differ, the loader still dead-letters after its own
     * {@code maxRetries}; the broker's delivery limit is only the backstop.
     *
     * @param maxRetries most retries after the first attempt (at least 1)
     * @param baseDelay  delay before the first retry; each further retry waits this much longer
     * @param maxDelay   longest delay before a retry; defaults to {@code maxRetries × baseDelay},
     *                   so the delay keeps growing until the last retry
     * @param deadLetterConfirmTimeout how long the loader waits for RabbitMQ to confirm a dead
     *                   letter before it leaves the message to the queue's own dead-lettering
     */
    public record Retry(
            @DefaultValue("5") @Min(1) int maxRetries,
            @DefaultValue("1m") @NotNull @DurationMin(millis = 1) Duration baseDelay,
            Duration maxDelay,
            @DefaultValue("10s") @NotNull @DurationMin(millis = 1) Duration deadLetterConfirmTimeout) {

        public Retry {
            if (maxDelay == null && baseDelay != null) {
                maxDelay = baseDelay.multipliedBy(Math.max(maxRetries, 1));
            }
            if (maxDelay != null && baseDelay != null && maxDelay.compareTo(baseDelay) < 0) {
                throw new IllegalStateException("Property 'dataplatform.loader.retry.max-delay' (" + maxDelay
                        + ") must not be shorter than 'base-delay' (" + baseDelay + ")");
            }
        }

        /** How long the broker holds the message before retry number {@code retry} (1-based). */
        public Duration delayBefore(long retry) {
            Duration delay = baseDelay.multipliedBy(Math.max(retry, 1));
            return delay.compareTo(maxDelay) > 0 ? maxDelay : delay;
        }
    }

    /**
     * The background refresh: while the loader's queue is empty, the loader re-fetches the
     * documents it stored longest ago, oldest first. A document whose entity no longer exists
     * in the source is removed, so deletes whose event was lost are caught up with, and a
     * document that holds an older state (see {@code sequential}) is corrected. The loader
     * finds them by the hidden refresh time it stores in every document
     * ({@link com.example.dataplatform.contract.DocumentMetadata}).
     * <p>
     * Every {@code interval}, if no events wait in the queue, the loader puts refresh events
     * for up to {@code batch-size} documents not refreshed for {@code min-age} on its own
     * queue. They are processed like change events (retries, DLQ, {@code sequential}), and the
     * next batch only follows once the queue is empty again, so real changes come first. At
     * most {@code batch-size} documents per {@code interval} are refreshed: the defaults (100
     * per minute, 144,000 a day) refresh an index of up to that size once a day.
     *
     * @param enabled   whether the background refresh runs
     * @param interval  how often the loader checks whether to refresh a batch
     * @param batchSize how many documents to refresh at most per {@code interval}
     * @param minAge    documents refreshed more recently than this are left alone
     */
    public record Refresh(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("1m") @NotNull @DurationMin(millis = 1) Duration interval,
            @DefaultValue("100") @Min(1) int batchSize,
            @DefaultValue("1d") @NotNull @DurationMin(seconds = 0) Duration minAge) {
    }

    /**
     * Recording of every message the loader handled (ids, outcome, attempt, error) in the
     * system's Elasticsearch data stream {@code dp.<system>.loader-events}, shared by all of the
     * system's loaders and their replicas, for tools that show what they processed lately. See
     * {@link ElasticsearchProcessedEventLog}: recording never slows down or fails processing,
     * and entries Elasticsearch can't take in time are dropped.
     *
     * @param enabled       whether to record; the data stream's index template must exist
     * @param flushInterval how often recorded entries are written, in one bulk request
     * @param bufferSize    most entries waiting to be written; beyond it, new ones are dropped
     */
    public record EventLog(
            @DefaultValue("false") boolean enabled,
            @DefaultValue("1s") @NotNull @DurationMin(millis = 1) Duration flushInterval,
            @DefaultValue("10000") @Min(1) int bufferSize) {
    }

    /**
     * How {@link HttpJsonEntityLoader} calls the source system. A source that doesn't answer in
     * time fails the attempt, which is then retried like any other transient error, so a
     * hanging source can't block a consumer thread for long. Other HTTP client settings, such as
     * an SSL bundle for mutual TLS, come from the standard {@code spring.http.clients.*}
     * properties.
     *
     * @param connectTimeout  longest wait for a connection to the source
     * @param readTimeout     longest wait for data from the source once connected
     * @param maxResponseSize largest response body accepted, below 2GB; a larger one can't be
     *                        stored and the event is dead-lettered at once
     */
    public record Http(
            @DefaultValue("5s") @NotNull @DurationMin(millis = 1) Duration connectTimeout,
            @DefaultValue("30s") @NotNull @DurationMin(millis = 1) Duration readTimeout,
            @DefaultValue("10MB") @NotNull DataSize maxResponseSize) {

        public Http {
            // No standard constraint for a DataSize
            if (maxResponseSize != null
                    && (maxResponseSize.toBytes() < 1 || maxResponseSize.toBytes() >= Integer.MAX_VALUE)) {
                throw new IllegalStateException("Property 'dataplatform.loader.http.max-response-size' must be "
                        + "between 1B and 2GB, but is " + maxResponseSize);
            }
        }
    }

    /**
     * How {@link HttpJsonEntityLoader} authenticates to the source system.
     * <ul>
     * <li>{@code none}: no credentials (the default).</li>
     * <li>{@code basic}: HTTP basic authentication with {@code basic.username} and
     * {@code basic.password}.</li>
     * <li>{@code oauth2}: an access token from the OAuth2 client credentials grant, sent as a
     * bearer token. The loader authenticates to the token endpoint with a client certificate
     * (mutual TLS, {@code tls_client_auth}, Keycloak's "X509 certificate" client authenticator),
     * taken from the SSL bundle {@code oauth2.ssl-bundle}. Tokens are reused until shortly
     * before they expire.</li>
     * </ul>
     */
    public record Auth(@DefaultValue("none") Type type, @Valid Basic basic, @Valid OAuth2 oauth2) {

        public enum Type {
            NONE, BASIC, OAUTH2
        }

        public Auth {
            if (type == Type.BASIC && basic == null) {
                throw new IllegalStateException("Property 'dataplatform.loader.auth.basic.username' and "
                        + "'password' must be set when 'dataplatform.loader.auth.type' is basic");
            }
            if (type == Type.OAUTH2 && oauth2 == null) {
                throw new IllegalStateException("Property 'dataplatform.loader.auth.oauth2.token-uri', 'client-id' "
                        + "and 'ssl-bundle' must be set when 'dataplatform.loader.auth.type' is oauth2");
            }
        }

        /**
         * @param username user name sent to the source system
         * @param password password sent to the source system; keep it out of the configuration
         *                 file, e.g. in an environment variable or a mounted secret
         */
        public record Basic(@NotBlank String username, @NotEmpty String password) {

            @Override
            public String toString() {
                return "Basic[username=" + username + ", password=***]";
            }
        }

        /**
         * @param tokenUri  token endpoint, e.g.
         *                  {@code https://keycloak/realms/internal/protocol/openid-connect/token};
         *                  https, because the client certificate is presented over TLS
         * @param clientId  the loader's client id
         * @param sslBundle name of the SSL bundle ({@code spring.ssl.bundle.*}) with the client
         *                  certificate and key, and the trust store for the token endpoint
         * @param scopes    scopes to request; none by default
         */
        public record OAuth2(
                @NotBlank @Pattern(regexp = "https://.+", message = "must be an https URL") String tokenUri,
                @NotBlank String clientId,
                @NotBlank String sslBundle,
                List<String> scopes) {

            public OAuth2 {
                scopes = scopes != null ? List.copyOf(scopes) : List.of();
            }
        }
    }
}
