# Data distribution platform

A cache layer that distributes data from internal systems to internal and external clients:
**RabbitMQ** change events → **loaders** → **Elasticsearch** → **GraphQL services**.
It is built with Java 21+, Spring Boot 4.2 and Gradle.

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for the design, the consistency model and the roadmap.

```
platform/
  dataplatform-contract                      ChangeEvent, topology and index naming, document metadata
  dataplatform-opentelemetry                 metrics and traces (OTLP), used by both starters
  dataplatform-loader-spring-boot-starter    shared loader functionality
  dataplatform-service-spring-boot-starter   shared GraphQL service functionality
examples/
  example-internal-system   :8081   stand-in internal system (REST + publishes events)
  example-loader            :8082   loads products into Elasticsearch (configuration only)
  example-service           :8080   GraphQL API over the products
infra/
  rabbitmq/                  RabbitMQ topology (definitions), imported by the local broker
  elasticsearch/             index definitions, index templates and lifecycle policies,
                             applied locally by elasticsearch-bootstrap
build-logic/                 Gradle convention plugins (Groovy DSL)
docker-compose.yml           RabbitMQ + Elasticsearch (+ example apps with profile "examples")
docker-compose.observability.yml   Grafana, Tempo and Prometheus for the local stack
```

## Quick start

Requirements: Docker. To run the apps from your IDE, you also need JDK 21 or newer.

### Option A: everything in Docker

```powershell
docker compose --profile examples up -d --build
```

### Option B: infrastructure in Docker, apps from your IDE or Gradle

```powershell
docker compose up -d
```

```powershell
./gradlew :examples:example-internal-system:bootRun
```

```powershell
./gradlew :examples:example-loader:bootRun
```

```powershell
./gradlew :examples:example-service:bootRun
```

### Try it

1. Initial load: publish an event for every product in the example system. The example system's
   `/admin/...` endpoints only exist for this walkthrough and have no authentication; a real
   internal system keeps such operations behind its own authentication.

   ```powershell
   curl.exe -X POST http://localhost:8081/admin/products/republish
   ```

2. Query through GraphQL. You can also use GraphiQL in the browser at http://localhost:8080/graphiql,
   or download the schema (SDL) from http://localhost:8080/graphql/schema. GraphiQL is off in the
   service's `application.yml`, so it can't reach production by accident; the Compose stack and
   `./gradlew bootRun` turn it on (`SPRING_GRAPHQL_GRAPHIQL_ENABLED=true`), and so must a run
   from the IDE.

   ```powershell
   curl.exe -s http://localhost:8080/graphql -H "Content-Type: application/json" -d '{\"query\":\"{ products(search: \\\"lamp\\\") { items { id name price } pageInfo { totalElements } } }\"}'
   ```

   Filters can be combined with `and`, `or` and `not`, and results sorted on several fields
   (see [Searching](#searching)):

   ```graphql
   {
     products(
       filter: { price: { gt: 15 }, or: [{ name: { prefix: "Note" } }, { description: { match: "lamp" } }] }
       sort: [{ field: PRICE, direction: DESC }]
     ) { items { id name price } }
   }
   ```

3. Change a product in the internal system and watch it propagate.

   ```powershell
   curl.exe -X PUT http://localhost:8081/admin/products/2 -H "Content-Type: application/json" -d '{\"name\":\"Notebook XL\",\"description\":\"A4 dotted\",\"price\":15.00}'
   ```

4. Delete a product.

   ```powershell
   curl.exe -X DELETE http://localhost:8081/admin/products/3
   ```

The RabbitMQ management UI is at http://localhost:15672 (guest/guest). Elasticsearch is at
http://localhost:9200 (try `/dp-example-product/_search`).

## Adding a new internal system

1. **RabbitMQ topology (broker bootstrap).** Add the system's exchanges and each entity type's
   queue, dead-letter queue and bindings to the broker's bootstrap, and apply it before the
   loader or the internal system is deployed. See [RabbitMQ topology](#rabbitmq-topology).
2. **Publisher (in the internal system).** Publish a JSON `ChangeEvent` to exchange
   `dp.<system>.changes` with routing key `<entityType>` whenever an entity is created, changed
   or deleted. It is the same event in all three cases: it says which entity to look at, and the
   loader fetches its current state (or removes the document when the entity is gone).

   ```json
   {"eventId":"…","sourceSystem":"crm","entityType":"customer","entityId":"123",
    "occurredAt":"2026-12-16T10:15:30Z","metadata":{}}
   ```

   Only `entityType` and `entityId` are required. Loaders ignore fields they don't know, so
   fields can be added to the contract without breaking anything, and a publisher may send more,
   such as a `changeType` (which earlier versions of the contract had). Renaming or redefining
   `entityType` or `entityId` is a breaking change: it needs a coordinated migration, not a
   version field.

   **Requirements for entity ids.** The `entityId` identifies the entity for good: it is the
   document id in Elasticsearch, the id clients look the entity up by, and it is put into the
   `source-url` to fetch the entity. The platform doesn't check ids, so before onboarding the
   internal system must guarantee that every `entityId` it sends:

   - is unique within the entity type and never reused for another entity;
   - is stable: the same entity always has the same id, also across updates, migrations and
     restores;
   - is not empty and at most 512 bytes in UTF-8 (Elasticsearch's limit for document ids);
   - has no leading or trailing whitespace and no control characters, as `" 42"` and `"42"`
     would be two documents;
   - is not `.` or `..`, and preferably uses only letters, digits, `-`, `_` and `:`. Other
     characters are percent-encoded in the `source-url`, but `.` and `..` are path segments and
     would make the loader fetch a different resource of the source;
   - is exactly the id the source endpoint accepts at `{id}`, so the loader can fetch it.

   An event that breaks these rules can end up in the dead-letter queue or, worse, store the
   wrong data under a wrong id.

   The internal system also needs an endpoint that returns the current state of an entity as a
   JSON object, and returns `404` (or `410`) once the entity no longer exists. Only return fields
   that may be distributed: the loader stores everything the endpoint returns.
3. **Loader, one per entity type.** This needs configuration only. Create a Spring Boot app that
   depends on `dataplatform-loader-spring-boot-starter`, and configure the entity type and its URL:

   ```yaml
   dataplatform:
     loader:
       system: crm
       entity-type: customer
       source-url: http://crm.internal/api/customers/{id}
   ```

   `system` and `entity-type` are lowercase letters, digits, `-` and `_`, and the events must use
   the same `entityType`: the loader refuses any other spelling at startup, and dead-letters
   events whose `entityType` differs.

   The loader consumes queue `dp.crm.customer` and writes to index `dp-crm-customer`. It doesn't
   know the structure of the data: it stores the JSON as it comes, under the event's `entityId`
   as document id. Each further entity type gets its own loader deployment, which can be the
   same application with different configuration. For a source that needs code (several calls,
   authentication, not HTTP), provide one `EntityLoader<T>` bean instead of a `source-url`.
4. **Service.** Create a Spring Boot app that depends on `dataplatform-service-spring-boot-starter`.
   - Write the index definition (aliases, settings and mappings) and hand it to the hosting
     provider, who creates the index before the service is deployed; add it to
     `infra/elasticsearch/indexes` for the local stack. See
     [Elasticsearch indexes](#elasticsearch-indexes).
   - Create a `DocumentRepository<T>` per index via `DocumentRepositoryFactory`. The index is
     checked when the repository is created: one that doesn't exist stops the startup, so a typo
     can't quietly return empty results. If an index disappears while the service runs, reads fail
     with "Data is temporarily unavailable" (logged as an error) rather than return nothing.
     Once it is recreated (by the hosting provider), a resync from the source refills it.
   - Pass the entity's `QueryFields` to `DocumentRepositoryFactory.create`, so the startup
     checks that the index maps every field clients filter, sort and search on.
   - Add a schema under `src/main/resources/graphql/` plus `@QueryMapping` controllers. You can use
     the shared types in your schema: `PageInfo`, the filter inputs and `SortDirection`.
   - For filtering and sorting, see [Searching](#searching).

### RabbitMQ topology

The exchanges, queues and bindings are part of the shared infrastructure. They are created
by a bootstrap step for RabbitMQ, before any loader or internal system is deployed, so an
event can't be published before its queue exists. RabbitMQ drops a message that no queue
receives, without telling the publisher.

The bootstrap is a set of [RabbitMQ definitions](https://www.rabbitmq.com/docs/definitions)
in `infra/rabbitmq/definitions/`:

- `topology.json`: the platform's exchanges, queues and bindings, for every environment.
- `local-users.json`: the `guest` user, only for local development. Other environments
  provision their users their own way.

`docker compose` mounts the directory and imports it when the broker starts
(`infra/rabbitmq/20-definitions.conf`). In other environments, apply `topology.json` as part
of setting up the broker, with the same configuration, or with
`rabbitmqadmin definitions import` or the management API (`POST /api/definitions`). Importing
is idempotent: what exists stays as it is, so the definitions can be applied on every
deployment.

For each internal system `<sys>` and entity type `<type>`, `topology.json` holds:

| Kind | Name | Details |
|---|---|---|
| Exchange | `dp.<sys>.changes` | topic |
| Exchange | `dp.<sys>.refresh` | direct |
| Exchange | `dp.<sys>.dlx` | direct |
| Queue | `dp.<sys>.<type>` | quorum, with the retry settings below |
| Queue | `dp.<sys>.<type>.dlq` | quorum |
| Binding | `dp.<sys>.changes` → `dp.<sys>.<type>` | routing key `<type>` |
| Binding | `dp.<sys>.refresh` → `dp.<sys>.<type>` | routing key `<type>` |
| Binding | `dp.<sys>.dlx` → `dp.<sys>.<type>.dlq` | routing key `dp.<sys>.<type>.dlq` |

The queue's settings should match the loader's `dataplatform.loader.retry.*` settings. The local
bootstrap sets them as queue arguments; the hosting provider may use these or the matching
policy keys:

| Argument | Value |
|---|---|
| `x-queue-type` | `quorum` |
| `x-delivery-limit` | `max-retries` |
| `x-delayed-retry-type` | `failed` |
| `x-delayed-retry-min` | `base-delay` in milliseconds |
| `x-delayed-retry-max` | `max-delay` in milliseconds |
| `x-dead-letter-exchange` | `dp.<sys>.dlx` |
| `x-dead-letter-routing-key` | `dp.<sys>.<type>.dlq` |
| `x-single-active-consumer` | `true`, only for a loader with `sequential: true` (see [Processing events one at a time](#processing-events-one-at-a-time)) |

Outside local development, RabbitMQ is configured by the hosting provider, including how
these settings change (RabbitMQ only applies queue arguments when it creates a queue; policies
can change on live queues). If they differ from the loader's settings, nothing is lost: the
loader dead-letters a message itself, with the error in its headers, once it has failed
`max-retries` + 1 times, and a lower broker delivery limit dead-letters it earlier without
those headers. Single active consumer for a sequential loader is the exception: without it,
replicas process events in parallel.

The loader publishes its own dead letters straight to the DLQ and waits for RabbitMQ to
confirm each one before it acknowledges the original, so the dead-letter exchange and its
binding are only needed for RabbitMQ's own dead-lettering (the delivery limit). For that, the
starter turns on correlated publisher confirms and publisher returns for the loader's
connection; don't set `spring.rabbitmq.publisher-confirm-type` to `simple`.

Refresh events (from the [background refresh](#background-refresh), or queued on demand) go
through `dp.<sys>.refresh`, not `dp.<sys>.changes`. Only the loaders' queues are bound to it, so
other consumers of a system's changes never see refreshes. Being an exchange of its own, it
also lets RabbitMQ permissions decide who may queue refreshes for a system: write permission on
`dp\.<sys>\.refresh` and nothing else. The default exchange, which reaches every queue, can't be
limited that way.

The example loader has a test (`RabbitTopologyDefinitionsTest`) that compares `topology.json`
with its configuration at build time; a loader of your own can copy it.

**Loaders don't create the topology.** At startup, a loader checks that its queue, its
dead-letter queue and its system's refresh exchange exist, and stops with an error naming what
is missing if not. It doesn't check how they are configured or bound: those settings may be
policies, and bindings can't be read over AMQP. A refresh event that reaches no queue (the
refresh exchange isn't bound to the loader's queue) is logged as a warning.
Internal systems don't declare anything either: they publish to `dp.<sys>.changes`. Every local
setup runs RabbitMQ from Compose, which imports the bootstrap; a test against a bare broker
imports its own definitions first, as the loader starter's `LoaderIT` does.

Importing leaves existing queues as they are, so after changing `topology.json`, recreate the
local queues (`docker compose down -v`, or delete them in the management UI and restart the
broker).

### Elasticsearch indexes

Like the RabbitMQ topology, indexes are part of the shared infrastructure. The hosting provider
creates them, and changes their mappings and settings, through its own process; the
applications don't. Each index definition is a create-index request body (aliases, settings,
mappings) under `infra/elasticsearch/indexes/`, named after the physical index, for example
`dp-example-product-000001.json` with the alias `dp-example-product`. Those files are what is
handed to the hosting provider. Settings such as the number of replicas are set per
environment in that process; the files hold the local values.

Every definition maps the platform's own field `_dp.refreshedAt` as `date` (see
[Background refresh](#background-refresh)), also under `dynamic: strict`.

Avoid `ignore_above` on keyword fields clients filter or sort on. Elasticsearch doesn't index
the keyword value of a longer string, so such a document quietly never matches `eq`, `in` or
`prefix` on that field and sorts as if the field were missing. Keywords can be up to 32 KB, and
search input is limited to `max-input-length` (256) characters anyway.

The [event log](#event-log) is a data stream per system rather than an index, so it is set up
with an index template and a lifecycle policy instead of an index definition:
`infra/elasticsearch/index-templates/dp-loader-events.json` (mapping, pattern
`dp.*.loader-events`) and `infra/elasticsearch/lifecycle-policies/dp-loader-events.json` (keeps
entries about an hour). Both are handed to the hosting provider like the index definitions.

Locally, the `elasticsearch-bootstrap` container applies every lifecycle policy and index
template, and creates every index of `infra/elasticsearch/indexes` that doesn't exist yet, before
the services and loaders start. Policies and templates are applied again on every start; existing
indexes are left alone: after changing a definition, recreate the local index
(`docker compose down -v`, or delete the index and run
`docker compose run --rm elasticsearch-bootstrap`).

On startup, when `DocumentRepositoryFactory.create` makes a repository, the service checks its
index (and every physical index the alias points to), and refuses to start, naming each
problem, if:

- an index doesn't exist;
- the tie-breaker field (`id`) isn't a keyword, or `_dp.refreshedAt` isn't a date;
- a field of the `QueryFields` passed to `DocumentRepositoryFactory.create` isn't mapped, or is
  mapped with a type its filters and sorts don't work on (for example a `number` field mapped
  as `keyword`), or a search field isn't mapped.

That catches a difference between what the hosting provider applied and what the service
expects before a client sees errors. If Elasticsearch can't be reached, the check retries with
a growing delay for `index-check-timeout` (2 minutes) before the startup fails.

### Logging

A loader logs at INFO only what needs attention or describes its setup: its configuration at
startup, the background refresh, retries (WARN) and dead letters (WARN). Events that are stored
or removed as expected are logged at DEBUG, so an initial load or resync of millions of events
doesn't flood the log; set `logging.level.com.example.dataplatform.loader.ChangeEventProcessor`
to `DEBUG` to see them.

While a message is handled, the logging MDC holds `messageId` and, once the event is parsed,
`eventId`, `entityType` and `entityId`. Every line logged meanwhile carries them, also stack
traces from the HTTP client or Elasticsearch. The default console pattern doesn't print the MDC;
structured logging writes it as fields, which is what log platforms ingest:

```yaml
logging:
  structured:
    format:
      console: ecs   # or logstash, gelf
```

The local stack keeps plain text logs for readability.

### Metrics and traces

Loaders and services report metrics and traces through OpenTelemetry (OTLP), from the starters;
an application needs no code or dependencies for it. The application's `spring.application.name`
is its service name.

**What a loader reports.** Each event is one trace, `process <entityType>`, with the fetch from
the source system (`http get`) and the Elasticsearch write or delete as child spans. The span
holds the message id, event id and entity id; the trace and span ids are also in the logging
MDC. The trace starts in the loader: a trace context the internal system sends with the message
(such as a `traceparent` header) is not continued, so a publisher's traces and the platform's
stay apart. Loaders refuse to start with `spring.rabbitmq.listener.simple.observation-enabled`,
which would continue it. In the other direction, the loader sends its trace context to the
source system (a `traceparent` header on the fetch), so a source system that traces its requests
can link them to the platform's trace.

| Metric | Type | Tags | Meaning |
|---|---|---|---|
| `dataplatform.loader.event` | timer | `dp.system`, `dp.entity_type`, `dp.outcome` | Events handled, and how long each took. Outcomes: `stored`, `removed`, `retried`, `dead_lettered`, `rejected` (dead-lettering failed; left to the queue's own dead-lettering), `failed` (the listener itself failed; redelivered) |
| `dataplatform.loader.refresh` | timer | `dp.system`, `dp.entity_type`, `dp.outcome` | Background refresh runs. Outcomes: `queued`, `busy` (events waiting), `nothing_due`, `failed` |
| `dataplatform.loader.queue.messages` | gauge | `dp.system`, `dp.entity_type` | Messages waiting in the loader's queue, checked every 30 seconds |
| `dataplatform.loader.dlq.messages` | gauge | `dp.system`, `dp.entity_type` | Messages in the dead-letter queue, e.g. to alert when it is not empty |

Spring Boot's own metrics (JVM, HTTP client, RabbitMQ connections) come along.

**What a service reports.** Each request is a trace: `http post /graphql`, the GraphQL operation
and fields, and every Elasticsearch call (search, get, point in time). Search queries are not
recorded in spans, as they can contain client input. Metrics: Spring Boot's HTTP server and
GraphQL timers.

**Configuring an environment.** Export is off until the environment says where to send it, so an
application without a collector doesn't log connection errors. The hosting provider sets:

| Property (environment variable) | Example |
|---|---|
| `management.otlp.metrics.export.url` (`MANAGEMENT_OTLP_METRICS_EXPORT_URL`) | `http://collector:4318/v1/metrics` |
| `management.opentelemetry.tracing.export.otlp.endpoint` (`MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_ENDPOINT`) | `http://collector:4318/v1/traces` |
| `management.tracing.sampling.probability` (`MANAGEMENT_TRACING_SAMPLING_PROBABILITY`) | `0.1` (Spring Boot's default): one trace in ten. Metrics count every event whatever the sampling. |

**Locally**, `docker-compose.observability.yml` adds Grafana with a collector, Tempo and
Prometheus (`grafana/otel-lgtm`), and points the example loader and service at it with every
trace sampled:

```powershell
docker compose -f docker-compose.yml -f docker-compose.observability.yml --profile examples up -d --build
```

Open http://localhost:3000, then Explore: Tempo for traces (search for `process product`),
Prometheus for metrics (`dataplatform_loader_event_milliseconds_count`).

### Processing events one at a time

By default a loader processes events concurrently (`spring.rabbitmq.listener.simple.*`), and
for each event it fetches the entity's current state. If two events for the same entity are
processed at the same moment, the one that fetched first can write last. The cache then keeps
an older state, or a deleted entity reappears, until the entity changes again or is refreshed.
That is rare, and acceptable for most sources.

For a source whose data must always be correct, turn concurrency off:

```yaml
dataplatform:
  loader:
    sequential: true
```

- The loader consumes with exactly one thread, whatever the listener's concurrency says.
- The queue must have a single active consumer (`x-single-active-consumer: true` in the broker
  bootstrap). Then only one consumer gets events across all replicas of the loader; the other
  replicas wait as standbys, and one takes over when the active one stops. The loader doesn't
  check this; it is part of the hand-over to whoever configures RabbitMQ.
- Events are processed strictly one after another, so the last write is always the latest
  state. Throughput is that of a single consumer.

RabbitMQ's exclusive consumers would need no queue argument, but quorum queues don't enforce
them.

### Background refresh

Each loader keeps its index in line with the source by itself: while its queue is empty, it
fetches again the documents it stored longest ago. A document whose entity no longer exists in
the source (404 or 410) is removed. That covers a delete whose event was lost, which
"republish all" in the source can't reach. A document that holds an older state is corrected.

- Every document the loader stores gets a hidden field, `_dp.refreshedAt`: when the loader last
  fetched it. Every index definition maps it (`_dp.refreshedAt` as `date`), also under
  `dynamic: strict`; the service checks that on startup. The service leaves it out of
  everything it reads, so clients never see it. Source
  data must not use a top-level field `_dp`: the loader replaces it.
- Every `interval`, if no events wait in the queue, the loader puts refresh events for up to
  `batch-size` documents not refreshed for `min-age` on its own queue, oldest first. They are
  processed like change events (retries, DLQ, `sequential`), and the next batch only follows
  once the queue is empty, so changes always come first.
- The defaults refresh at most 100 documents a minute (144,000 a day), so an index of up to that
  size is refreshed once a day; each refresh is one call to the source. Every replica runs the
  job; when two queue the same batch, those documents are just fetched twice.

```yaml
dataplatform:
  loader:
    refresh:
      enabled: true        # default
      interval: 1m
      batch-size: 100
      min-age: 1d
```

To refresh entities on demand, for example from an admin endpoint of your own, inject the
loader's `EntityRefresher` and call `refresher.refresh(List.of(id), "manual")`. Refresh events go
through the system's refresh exchange `dp.<sys>.refresh` (see [RabbitMQ topology](#rabbitmq-topology))
and carry their origin in the metadata (`origin`), which the [event log](#event-log) records.

### Event log

A loader can record every message it handled in its system's Elasticsearch data stream,
`dp.<sys>.loader-events`. All of a system's loaders and their replicas write to the same
stream, so a tool (such as the planned admin UI, see the roadmap) can show what they processed
lately without asking each instance. It is off by default:

```yaml
dataplatform:
  loader:
    event-log:
      enabled: true
      flush-interval: 1s     # default: how often entries are written, in one bulk request
      buffer-size: 10000     # default: most entries waiting to be written
```

Each entry holds `@timestamp`, `system`, `entityType`, `instance` (the host name), `messageId`,
`eventId`, `entityId`, `outcome` (as in the `dataplatform.loader.event` metric), `origin` (for
refreshes, e.g. `background-refresh` or `manual`; missing for the internal system's own
events), `attempt` and, for a failed attempt, `error`. A retried event has one entry per
attempt. Message bodies and fetched documents are not recorded.

- **Recording never slows down or fails processing.** Entries go into a buffer, and a thread of
  their own writes them every `flush-interval`. When Elasticsearch is down or slow and the
  buffer is full, new entries are dropped; entries that couldn't be written are lost too. Both
  are reported as one warning a minute at most. It is a view of recent activity, not an audit
  log.
- **The data stream must be set up first** (see [Elasticsearch indexes](#elasticsearch-indexes)):
  writes require a data stream, so without the index template they fail rather than create an
  index with a guessed mapping. The lifecycle policy keeps entries about an hour; tools show the
  last few minutes.
- **Access per system.** One data stream per system lets Elasticsearch permissions give each
  domain's tools access to their own system's entries only. The loader needs to write to
  `dp.<sys>.loader-events` (`create_doc`, plus `auto_configure` if the hosting provider doesn't
  create the data stream itself).

### Authenticating to the source system

The configuration-only loader supports two ways to authenticate to the source system, set with
`dataplatform.loader.auth.type`:

- **`basic`:** HTTP basic authentication with a user name and password. Keep the password out
  of the file, for example in an environment variable or a mounted secret:

  ```yaml
  dataplatform:
    loader:
      auth:
        type: basic
        basic:
          username: dp-loader
          password: ${SOURCE_PASSWORD}
  ```

- **`oauth2`:** the loader gets an access token from Keycloak (or another OAuth2 server) with
  the client credentials grant and sends it to the source as a bearer token (a JWT). The loader
  authenticates to the token endpoint with a client certificate over mutual TLS, not with a
  secret (`tls_client_auth`, Keycloak's "X509 certificate" client authenticator). The
  certificate, its key and the CA that signed Keycloak's certificate form a Spring Boot SSL
  bundle. The certificate is presented only to the token endpoint.

  ```yaml
  spring:
    ssl:
      bundle:
        pem:
          loader-client:
            keystore:
              certificate: file:/certs/dp-loader-product.crt
              private-key: file:/certs/dp-loader-product.key
            truststore:
              certificate: file:/certs/internal-ca.crt
  dataplatform:
    loader:
      auth:
        type: oauth2
        oauth2:
          token-uri: https://keycloak.internal/realms/internal/protocol/openid-connect/token
          client-id: dp-loader-product
          ssl-bundle: loader-client
          # scopes: [products:read]   # optional
  ```

  In Keycloak, the client needs *Client authentication* on, *Service accounts roles* on, and
  *Client Authenticator* set to *X509 Certificate* with the certificate's subject DN (for
  example `CN=dp-loader-product`). Keycloak must see the client certificate: either it
  terminates TLS itself with `https-client-auth=request` and a trust store that contains the CA,
  or a proxy in front of it forwards the certificate. A token is reused until one minute before
  it expires. When the source rejects a token (401), the loader drops it, so the retry gets a
  new one.

Either way, a failed authentication counts as a transient error: the event is retried and then
dead-lettered with the reason in its headers. Use an `https` source URL; with `http`, the
loader warns at startup that it sends credentials without TLS. If the source itself uses TLS
with an internal CA, or wants a client certificate too, configure that with
`spring.http.clients.ssl.bundle`.

### Validating documents against a JSON Schema

A loader can check every fetched document against a JSON Schema before it stores it:

```yaml
dataplatform:
  loader:
    schema: classpath:schemas/product.schema.json   # or file:/config/product.schema.json
```

- A document that doesn't match isn't stored. The event goes to the dead-letter queue at once,
  without retries, and `x-dp-error` says what's wrong, for example
  `Document 2 doesn't match classpath:schemas/product.schema.json: /name: null found, string expected`.
  **The previously stored version stays** until the source sends a valid one; the next change
  event for that entity, or a replay from the DLQ, loads it.
- Deletes (404 or 410 from the source) aren't validated.
- Schemas are read as draft 2020-12 unless they say otherwise with `$schema`. `format` is
  checked (for example `date-time`), not only annotated. A schema must be self-contained:
  references to other files or URLs aren't fetched. At startup the schema itself is checked
  against the JSON Schema meta-schema, and a missing or invalid schema stops the loader.
- Documents of a custom `EntityLoader` are converted to JSON first. To check documents some
  other way, provide your own `DocumentValidator` bean.

**Convention: the JSON Schema decides what may be non-null in GraphQL.** One stored document
without a value for a non-null (`!`) GraphQL field makes the whole list it is in null, so a
search fails for everyone. A field may therefore be `!` in the service's GraphQL schema only if
the JSON Schema of every loader that writes that index lists it as `required` and doesn't allow
`null`; all other fields are nullable. The example follows this: `product.schema.json` requires
`id` and `name`, the only `!` fields of `Product`. Documents stored before a schema was added
aren't checked; a resync replaces them.

## Searching

Clients search with a filter language defined in the GraphQL schema. They never see
Elasticsearch's query language, so they don't depend on the Elasticsearch version. The service
starter translates filters to Elasticsearch queries in one place (`ElasticsearchFilters`).

- **Combining:** all conditions in one filter object must match. `and: [...]`, `or: [...]` and
  `not: {...}` nest further filter objects.
- **Operators** depend on the field type. The shared input types are in the starter's
  `common.graphqls`:

  | Input type | Operators |
  |---|---|
  | `IdFilter` | `eq`, `in`, `prefix`, `exists` |
  | `StringFilter` | `eq`, `in`, `prefix` (exact, case-sensitive); `match` (full-text, if the field has a text representation); `exists` |
  | `TextFilter` | `match`, `exists` |
  | `FloatFilter`, `IntFilter` | `eq`, `in`, `gt`, `gte`, `lt`, `lte`, `exists` |
  | `DateTimeFilter` | `eq`, `gt`, `gte`, `lt`, `lte`, `exists` (ISO-8601 dates or date-times with an offset) |
  | `BooleanFilter` | `eq`, `exists` |
- **Sorting:** pass a list of `{ field: <ENUM>, direction: ASC|DESC }`, with up to 5 criteria.
  Every search ends with the `tie-breaker-field` (`id` by default, compared as a string), so
  results that compare equal always come in the same order and paging doesn't skip or repeat
  them. Without `sort`, a text search is ordered by relevance and a search without text by id.
- **Snapshots:** pages are read from the current data, so a document added or removed between
  two requests can shift the following pages. To page through a fixed set of results, pass
  `snapshot: {}` with the first page and `snapshot: { id: <pageInfo.snapshot> }` with the
  following ones. The search then runs on an Elasticsearch point in time. Each request keeps the
  snapshot open for another `snapshot-keep-alive` (1 minute); an expired snapshot is reported as
  a bad request, and the client starts over. Elasticsearch removes expired snapshots about once
  a minute, so one may stay usable for up to a minute longer.

  ```graphql
  { products(filter: { price: { lt: 20 } }, size: 50, snapshot: {}) {
      items { id name } pageInfo { hasNext snapshot } } }
  ```
- **Reading every result (cursors):** `page` reaches the first 10,000 results, Elasticsearch's
  result window. To read further, or to read all results, page with a cursor: every page returns
  `pageInfo.cursor`, the position of its last result, and `after: <cursor>` returns the page
  after it. Each page costs the same however deep it is. Use the same `search`, `filter` and
  `sort` as the page the cursor came from (another sort is a bad request), and don't combine
  `after` with `page`; `pageInfo.page` is null then. To read a fixed set while the data changes,
  combine cursors with a snapshot:

  ```graphql
  # first page
  { products(sort: [{ field: PRICE }], size: 100, snapshot: {}) {
      items { id name } pageInfo { hasNext cursor snapshot } } }
  # next pages, until hasNext is false
  { products(sort: [{ field: PRICE }], size: 100, snapshot: { id: "<snapshot>" }, after: "<cursor>") {
      items { id name } pageInfo { hasNext cursor snapshot } } }
  ```
- **Counting:** a search counts its matches exactly up to `count-limit` (10,000). Beyond that,
  `totalElements` is the limit and `totalElementsExact` is false, which a client shows as
  "10,000+"; counting every match of a broad search on a large index is expensive. A client that
  needs the exact number passes `exactCount: true`. `hasNext` is always exact, as the repository
  fetches one result more than the page. Above 2,147,483,647 matches an exact count no longer
  fits GraphQL's `Int` and the search fails.
- **Limits:** filters can nest at most `max-filter-depth` levels and have at most
  `max-filter-conditions` conditions. An `in` list takes at most 1000 values. Text values and the
  `search` text take at most `max-input-length` characters, and a `prefix` needs at least
  `min-prefix-length` characters. Invalid filters are rejected as bad requests with a readable
  message. A search that runs longer than `search-timeout` is stopped and reported as an error,
  never as an incomplete page.

### Adding search to a service

Each entity type exposes only the fields it chooses. They are declared once, in Java, and the
service starter generates the GraphQL types for them. To add searching, filtering and sorting to
a service:

1. Declare the fields as a `QueryFields` bean, named after the GraphQL type, with their storage
   paths. A description becomes the field's description in the schema:

   ```java
   @Bean
   QueryFields productFields() {
       return QueryFields.builder("Product")
               .id("id", "id")
               .string("name", "name.keyword", "name")   // exact path, full-text path
               .text("description", "description")
               .number("price", "price")                 // FloatFilter; integer(...) for IntFilter
               .dateTime("updatedAt", "updatedAt")
               .description("When the product last changed in the source system.")
               .build();
   }
   ```

   At startup the starter adds to the schema:
   - `type ProductPage`: the result of a search, `items: [Product!]!` and `pageInfo: PageInfo!`
     (your schema defines `type Product`);
   - `input ProductFilter`: `and`, `or`, `not`, and one field per declared field, typed with the
     shared filter input of its type (`name: StringFilter`, `price: FloatFilter`, ...);
   - `enum ProductSortField`: the sortable fields in upper snake case (`updatedAt` →
     `UPDATED_AT`); full-text-only fields can't be sorted on;
   - `input ProductSort`: a `field` and a `direction` (`SortDirection`, default `ASC`).

   Don't define these types in the schema files yourself: two definitions fail the startup.
   Set `logging.level.com.example.dataplatform.service.autoconfigure=DEBUG` to log the
   generated types; the full schema is at `/graphql/schema` when
   `spring.graphql.schema.printer.enabled` is on.
2. Pass the same `QueryFields` to `DocumentRepositoryFactory.create`. The repository keeps them,
   to check the index's mapping on startup and to parse each search's `filter` and `sort`.
3. In the schema, declare the search field with the arguments it offers, by these names, and the
   generated types:

   ```graphql
   products(search: String, filter: ProductFilter, sort: [ProductSort!], page: Int, size: Int,
           snapshot: SnapshotInput, after: String, exactCount: Boolean): ProductPage!
   ```

   See `examples/example-service/src/main/resources/graphql/product.graphqls`.
4. In the controller, bind the arguments to `SearchArguments` and hand them to the repository:

   ```java
   @QueryMapping
   DocumentPage<Product> products(@Arguments SearchArguments arguments) {
       return products.search(arguments);
   }
   ```

   A field may leave arguments out (they are `null` then), and new platform arguments need no
   change to the controller. For a search of your own, such as a fixed filter on top of the
   client's, build a `DocumentQuery` with `DocumentQuery.builder()`.

   A service with several entity types declares one `QueryFields` bean per type; inject them by
   bean name (`QueryFields productFields`).

**Errors.** Clients see an error's message only for an `InvalidQueryException`, reported as
`BAD_REQUEST`; the starter uses it for invalid filters, sorts, paging, cursors and snapshots.
Throw it from your own controllers for input checks of your own, with a message that tells the
client what to change. A search timeout or a failure of Elasticsearch reaches the client as
`INTERNAL_ERROR` with a fixed message of the starter's. Any other exception, also a plain
`IllegalArgumentException`, is logged as an error with its stack trace and reaches the client as
`INTERNAL_ERROR` without details, so library internals never leak.

## Query limits

Every service rejects operations that would be too expensive, before they run:

- **Depth:** at most `max-query-depth` levels of nested fields.
- **Top-level fields:** at most `max-root-fields` (aliases included), so one request can't run the
  same search hundreds of times.
- **Estimated cost:** at most `max-query-cost`. The starter derives the cost from the service's
  own schema, with no code per data model. A field read from the loaded document costs 1, and a
  field that is fetched by code of its own (`@QueryMapping`, `@SchemaMapping`, `@BatchMapping`)
  costs 10. A list multiplies the cost of what it contains by how many items it can return: its
  `size` argument, or that of the field returning its page (`items` in `products(size: 50)`), or
  `max-page-size` for a fetched list without one. For example,
  `products(size: 100) { items { id name price } pageInfo { hasNext } }` costs 313, and a full
  page of the example's products with all fields about 520.
- **Tuning:** put `@cost(weight: n)` on a field in the schema to override its own cost, for
  example for a field whose fetch is particularly expensive. Set
  `logging.level.com.example.dataplatform.service.QueryCostInstrumentation=DEBUG` to log the cost
  of each operation.

Schema introspection (GraphiQL, IDEs, code generators) is exempt from the depth and cost limits.

## What an application can add

The starters set up everything else themselves, and an application can't replace those parts
with beans of its own. If a loader or service needs something else, ask the platform team, so
that every loader and service keeps the same retries, dead-lettering, checks and limits.

A loader can:

- provide one `EntityLoader<T>` bean instead of a `source-url`, for a source that needs code
  (see [Adding a new internal system](#adding-a-new-internal-system));
- provide a `DocumentValidator` bean instead of a `schema`, to check documents in another way
  (see [Validating documents against a JSON Schema](#validating-documents-against-a-json-schema));
- inject `EntityRefresher` to refresh entities on demand (see
  [Background refresh](#background-refresh)).

A service can:

- declare `QueryFields` beans, and create its `DocumentRepository` beans with
  `DocumentRepositoryFactory` (see [Searching](#searching));
- build a `DocumentQuery` of its own and throw `InvalidQueryException` for input checks of its
  own;
- provide a graphql-java `MaxQueryDepthInstrumentation` or a `QueryCostInstrumentation` bean,
  to replace the starter's depth or cost limit (see [Query limits](#query-limits)).

## Building and testing

```powershell
./gradlew build
```

`build` runs two kinds of tests:

- **Unit tests** (`./gradlew test`, in `src/test`): fast, no Docker needed.
- **Integration tests** (`./gradlew integrationTest`, in `src/integrationTest` of both starters):
  against real RabbitMQ 4.3 and Elasticsearch 9.5 containers, started with Testcontainers, so
  they need Docker. They check what mocks can't:
  - loader: events published to the exchange are stored and removed; a failed fetch is retried
    by the broker's delayed retry; an event that keeps failing, a malformed one and a document
    Elasticsearch rejects reach the dead-letter queue with their reason; a loader whose queue is
    missing doesn't start; how the store classifies Elasticsearch's errors (rejected document
    versus missing alias or no write index); the background refresh's query;
  - service: filters, sorting, text search, paging by cursor, snapshots while the index
    changes, expired snapshots, the count limit and exact counts, refused cursors, and the index
    check on startup.

  The containers start once per module and take about half a minute. Without Docker, skip them
  with `./gradlew build -x integrationTest`.

## Container image and memory

The `Dockerfile` builds any application module into a JRE image:

```powershell
docker build --build-arg MODULE=examples/example-loader -t example-loader .
```

The JVM sizes its heap from the container's memory limit. The image sets
`JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"`:

- **75% of the limit for the heap** instead of the JVM's default 25%. The rest is for threads,
  metaspace, direct buffers (RabbitMQ and Elasticsearch clients) and the code cache. With a
  512 MiB limit, the heap is at most 384 MiB.
- **Exit on `OutOfMemoryError`** instead of running on in a broken state. The orchestrator
  restarts the container; a loader's unacknowledged messages go back to the queue.

Give every container a memory limit; without one, the JVM sizes its heap from the host's memory.
To change the options for a deployment, set `JAVA_TOOL_OPTIONS` there; it replaces the image's
value, so repeat the options you want to keep. The example apps in `docker-compose.yml` run
with 512 MiB each, and use about 200–230 MiB after a load.

## Configuration reference

Every `dataplatform.loader.*` and `dataplatform.service.*` property is described, with its
default, in one place: the javadoc of
[`LoaderProperties`](platform/dataplatform-loader-spring-boot-starter/src/main/java/com/example/dataplatform/loader/LoaderProperties.java)
and
[`ServiceProperties`](platform/dataplatform-service-spring-boot-starter/src/main/java/com/example/dataplatform/service/ServiceProperties.java).
The starters publish those descriptions as Spring Boot configuration metadata, so IDEs show them
while you edit `application.yml`. A missing or invalid value stops the startup with the property's
name and what's wrong with it.

Only `system` and `entity-type` (and a `source-url`, unless the loader has its own
`EntityLoader`) must be set; everything else has a default. The sections above explain the
properties that need more than a line:

| Properties | Explained in |
|---|---|
| `dataplatform.loader.system`, `entity-type`, `source-url`, `index` | [Adding a new internal system](#adding-a-new-internal-system) |
| `dataplatform.loader.retry.*` | [RabbitMQ topology](#rabbitmq-topology) |
| `dataplatform.loader.sequential` | [Processing events one at a time](#processing-events-one-at-a-time) |
| `dataplatform.loader.refresh.*` | [Background refresh](#background-refresh) |
| `dataplatform.loader.event-log.*` | [Event log](#event-log) |
| `dataplatform.loader.auth.*` | [Authenticating to the source system](#authenticating-to-the-source-system) |
| `dataplatform.loader.schema` | [Validating documents](#validating-documents-against-a-json-schema) |
| `dataplatform.service.index-check-timeout` | [Elasticsearch indexes](#elasticsearch-indexes) |
| `dataplatform.service.tie-breaker-field`, `snapshot-keep-alive`, `count-limit`, `max-filter-*`, `max-input-length`, `min-prefix-length`, `search-timeout` | [Searching](#searching) |
| `dataplatform.service.max-query-depth`, `max-root-fields`, `max-query-cost` | [Query limits](#query-limits) |

Listener concurrency and prefetch use the standard `spring.rabbitmq.listener.simple.*`
properties. See `examples/example-loader/src/main/resources/application.yml`. Don't enable
`spring.rabbitmq.listener.simple.retry.*`: loaders retry through the broker, and refuse to start
when Spring's in-process retry is enabled as well.

The retry settings must also be set on the loader's queue in RabbitMQ (see
[RabbitMQ topology](#rabbitmq-topology)). Loaders need RabbitMQ 4.3 or newer.
