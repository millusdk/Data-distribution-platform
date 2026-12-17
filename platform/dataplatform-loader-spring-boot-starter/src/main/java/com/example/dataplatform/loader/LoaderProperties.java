package com.example.dataplatform.loader;

import java.time.Duration;

import com.example.dataplatform.events.Topology;

import org.springframework.util.unit.DataSize;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration of a loader application. A loader handles exactly one entity type of one
 * internal system: it consumes one queue and writes to one index.
 *
 * <pre>
 * dataplatform:
 *   loader:
 *     system: example                                       # internal system (required)
 *     entity-type: product                                  # entity type (required)
 *     source-url: http://internal:8081/api/products/{id}   # GET returns the entity as JSON
 *     index: dp-example-product                             # optional, this is the default
 *     schema: classpath:schemas/product.schema.json         # optional JSON Schema of the documents
 *     retry:
 *       max-retries: 5                                      # optional, these are the defaults
 *       base-delay: 1m
 *     http:
 *       connect-timeout: 5s                                 # optional, these are the defaults
 *       read-timeout: 30s
 *       max-response-size: 10MB
 *     auth:                                                 # optional, see {@link Auth}
 *       type: oauth2
 *       oauth2:
 *         token-uri: https://keycloak/realms/internal/protocol/openid-connect/token
 *         client-id: dp-loader-product
 *         ssl-bundle: loader-client                         # spring.ssl.bundle.* with the client certificate
 * </pre>
 *
 * Consumer concurrency and prefetch are configured with the standard
 * {@code spring.rabbitmq.listener.simple.*} properties. Retries are not: they are handled by
 * the broker (see {@link Retry}).
 *
 * @param system          logical name of the internal system, e.g. {@code example}
 * @param entityType      the entity type this loader handles, e.g. {@code product}
 * @param sourceUrl       URL template the entity is fetched from, with {@code {id}} as the
 *                        placeholder for the entity id. The starter then uses an
 *                        {@link HttpJsonEntityLoader}: no code is needed. Leave it out only
 *                        when the application provides its own {@link EntityLoader} bean.
 * @param index           Elasticsearch index alias to write to; defaults to
 *                        {@code dp-<system>-<entityType>}
 * @param declareTopology whether the loader declares its RabbitMQ exchanges, queues and bindings
 *                        on startup. Off by default: the topology is part of the broker's
 *                        bootstrap, and the loader only checks that its queues exist. Turn it
 *                        on for local development against a broker without the bootstrap.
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
 *                        standbys. Off by
 *                        default: events are processed concurrently, and two
 *                        events for the same entity processed at the same moment can, rarely,
 *                        store an older state. Turn it on for sources whose data must always
 *                        be correct; it overrides the listener's concurrency settings.
 * @param refresh         the background refresh of stored documents, see {@link Refresh}
 */
@ConfigurationProperties("dataplatform.loader")
public record LoaderProperties(
        String system,
        String entityType,
        String sourceUrl,
        String index,
        @DefaultValue("false") boolean declareTopology,
        @DefaultValue Retry retry,
        @DefaultValue Http http,
        @DefaultValue Auth auth,
        String schema,
        @DefaultValue("false") boolean sequential,
        @DefaultValue Refresh refresh) {

    public LoaderProperties {
        if (system == null || system.isBlank()) {
            throw new IllegalStateException("Property 'dataplatform.loader.system' must be set");
        }
        if (entityType == null || entityType.isBlank()) {
            throw new IllegalStateException("Property 'dataplatform.loader.entity-type' must be set");
        }
        // Validates both names, so misconfiguration fails at startup
        Topology.queue(system, entityType);
        sourceUrl = blankToNull(sourceUrl);
        index = blankToNull(index);
        retry = retry != null ? retry : Retry.defaults();
        http = http != null ? http : Http.defaults();
        auth = auth != null ? auth : Auth.none();
        schema = blankToNull(schema);
        refresh = refresh != null ? refresh : Refresh.defaults();
    }

    /** The queue this loader consumes: {@code dp.<system>.<entityType>}. */
    public String queueName() {
        return Topology.queue(system, entityType);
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
            @DefaultValue("5") int maxRetries,
            @DefaultValue("1m") Duration baseDelay,
            Duration maxDelay,
            @DefaultValue("10s") Duration deadLetterConfirmTimeout) {

        public Retry(int maxRetries, Duration baseDelay, Duration maxDelay) {
            this(maxRetries, baseDelay, maxDelay, null);
        }

        @ConstructorBinding
        public Retry {
            if (maxRetries < 1) {
                throw new IllegalStateException(
                        "Property 'dataplatform.loader.retry.max-retries' must be at least 1, but is " + maxRetries);
            }
            if (baseDelay == null || baseDelay.toMillis() < 1) {
                throw new IllegalStateException(
                        "Property 'dataplatform.loader.retry.base-delay' must be positive, but is " + baseDelay);
            }
            maxDelay = maxDelay != null ? maxDelay : baseDelay.multipliedBy(maxRetries);
            if (maxDelay.compareTo(baseDelay) < 0) {
                throw new IllegalStateException("Property 'dataplatform.loader.retry.max-delay' (" + maxDelay
                        + ") must not be shorter than 'base-delay' (" + baseDelay + ")");
            }
            deadLetterConfirmTimeout = deadLetterConfirmTimeout != null ? deadLetterConfirmTimeout : Duration.ofSeconds(10);
            if (deadLetterConfirmTimeout.toMillis() < 1) {
                throw new IllegalStateException("Property 'dataplatform.loader.retry.dead-letter-confirm-timeout' "
                        + "must be positive, but is " + deadLetterConfirmTimeout);
            }
        }

        public static Retry defaults() {
            return new Retry(5, Duration.ofMinutes(1), null);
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
     * ({@link com.example.dataplatform.events.DocumentMetadata}).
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
            @DefaultValue("1m") Duration interval,
            @DefaultValue("100") int batchSize,
            @DefaultValue("1d") Duration minAge) {

        public Refresh {
            if (interval == null || interval.toMillis() < 1) {
                throw new IllegalStateException(
                        "Property 'dataplatform.loader.refresh.interval' must be positive, but is " + interval);
            }
            if (batchSize < 1) {
                throw new IllegalStateException(
                        "Property 'dataplatform.loader.refresh.batch-size' must be at least 1, but is " + batchSize);
            }
            if (minAge == null || minAge.isNegative()) {
                throw new IllegalStateException(
                        "Property 'dataplatform.loader.refresh.min-age' must not be negative, but is " + minAge);
            }
        }

        public static Refresh defaults() {
            return new Refresh(true, Duration.ofMinutes(1), 100, Duration.ofDays(1));
        }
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
     * @param maxResponseSize largest response body accepted; a larger one can't be stored and
     *                        the event is dead-lettered at once
     */
    public record Http(
            @DefaultValue("5s") Duration connectTimeout,
            @DefaultValue("30s") Duration readTimeout,
            @DefaultValue("10MB") DataSize maxResponseSize) {

        public Http {
            requirePositive("connect-timeout", connectTimeout);
            requirePositive("read-timeout", readTimeout);
            if (maxResponseSize == null || maxResponseSize.toBytes() < 1
                    || maxResponseSize.toBytes() >= Integer.MAX_VALUE) {
                throw new IllegalStateException("Property 'dataplatform.loader.http.max-response-size' must be "
                        + "between 1B and 2GB, but is " + maxResponseSize);
            }
        }

        public static Http defaults() {
            return new Http(Duration.ofSeconds(5), Duration.ofSeconds(30), DataSize.ofMegabytes(10));
        }

        private static void requirePositive(String name, Duration value) {
            if (value == null || value.toMillis() < 1) {
                throw new IllegalStateException(
                        "Property 'dataplatform.loader.http." + name + "' must be positive, but is " + value);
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
    public record Auth(@DefaultValue("none") Type type, Basic basic, OAuth2 oauth2) {

        public enum Type {
            NONE, BASIC, OAUTH2
        }

        public Auth {
            type = type != null ? type : Type.NONE;
            if (type == Type.BASIC && basic == null) {
                throw new IllegalStateException("Property 'dataplatform.loader.auth.basic.username' and "
                        + "'password' must be set when 'dataplatform.loader.auth.type' is basic");
            }
            if (type == Type.OAUTH2 && oauth2 == null) {
                throw new IllegalStateException("Property 'dataplatform.loader.auth.oauth2.token-uri', 'client-id' "
                        + "and 'ssl-bundle' must be set when 'dataplatform.loader.auth.type' is oauth2");
            }
        }

        public static Auth none() {
            return new Auth(Type.NONE, null, null);
        }

        /**
         * @param username user name sent to the source system
         * @param password password sent to the source system; keep it out of the configuration
         *                 file, e.g. in an environment variable or a mounted secret
         */
        public record Basic(String username, String password) {

            public Basic {
                if (username == null || username.isBlank() || password == null || password.isEmpty()) {
                    throw new IllegalStateException(
                            "Property 'dataplatform.loader.auth.basic.username' and 'password' must both be set");
                }
            }

            @Override
            public String toString() {
                return "Basic[username=" + username + ", password=***]";
            }
        }

        /**
         * @param tokenUri  token endpoint, e.g.
         *                  {@code https://keycloak/realms/internal/protocol/openid-connect/token}
         * @param clientId  the loader's client id
         * @param sslBundle name of the SSL bundle ({@code spring.ssl.bundle.*}) with the client
         *                  certificate and key, and the trust store for the token endpoint
         * @param scopes    scopes to request; none by default
         */
        public record OAuth2(String tokenUri, String clientId, String sslBundle, java.util.List<String> scopes) {

            public OAuth2 {
                require("token-uri", tokenUri);
                require("client-id", clientId);
                require("ssl-bundle", sslBundle);
                if (!tokenUri.startsWith("https://")) {
                    throw new IllegalStateException("Property 'dataplatform.loader.auth.oauth2.token-uri' must be an "
                            + "https URL, because the client certificate is presented over TLS, but is " + tokenUri);
                }
                scopes = scopes != null ? java.util.List.copyOf(scopes) : java.util.List.of();
            }

            private static void require(String name, String value) {
                if (value == null || value.isBlank()) {
                    throw new IllegalStateException(
                            "Property 'dataplatform.loader.auth.oauth2." + name + "' must be set");
                }
            }
        }
    }
}
