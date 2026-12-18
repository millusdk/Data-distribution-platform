# Data distribution platform: architecture and plan

## Purpose

Let internal and external parties read data from internal systems without exposing those
systems. The platform is a **read-only cache layer with eventual consistency**. Internal systems
announce changes. The platform pulls the current state, stores it in Elasticsearch, and serves it
through GraphQL.

```
 Internal system ──(1) ChangeEvent──▶ RabbitMQ ──(2)──▶ Loader ──(4) index/delete──▶ Elasticsearch
       ▲                       exchange dp.<sys>.changes    │                          │
       └────────(3) GET current state (internal API)────────┘                          │
                                                                                       ▼
                              Clients ◀──(6) GraphQL── Service ◀──(5) get/search ─────┘
```

1. The internal system publishes a *thin* `ChangeEvent` (entity type, entity id, metadata)
   to its exchange. It says which entity changed, not how.
2. The loader for that entity type consumes the event from the entity type's queue.
3. The loader fetches the **current** state from the internal system's API, as JSON.
4. The loader writes that JSON unchanged to the entity type's index, or deletes the document if
   the entity no longer exists. The loader never interprets the data.
5. The system's GraphQL service reads from the index (alias).
6. Clients only ever talk to the service. They never reach the internal system or the broker.

## Per-system isolation

Each logical internal system (`<sys>`) gets its own:

| Resource | Name | Owner |
|---|---|---|
| Topic exchange | `dp.<sys>.changes` (routing key = entity type) | broker bootstrap (`infra/rabbitmq/definitions`) |
| Queue per entity type | `dp.<sys>.<entityType>` (quorum, delivery limit) | broker bootstrap; the loader checks it exists |
| Refresh exchange | `dp.<sys>.refresh` (direct, routing key = entity type), bound only to the loaders' queues | broker bootstrap; the loader checks it exists and publishes its refresh events to it |
| Dead-letter exchange and queue | `dp.<sys>.dlx` → `dp.<sys>.<entityType>.dlq` | broker bootstrap; the loader checks the queue exists and publishes its dead letters straight to it; the exchange is used by the queue's own dead-lettering |
| Index alias per entity type | `dp-<sys>-<entityType>` → `dp-<sys>-<entityType>-000001` | hosting provider (locally the Compose bootstrap, from `infra/elasticsearch/indexes`); checked by the service |
| Event log data stream | `dp.<sys>.loader-events` (one for all the system's loaders, entries kept about an hour) | hosting provider sets up the index template and lifecycle policy (locally the Compose bootstrap, from `infra/elasticsearch/index-templates` and `lifecycle-policies`); written by loaders with `event-log.enabled` |
| Loader application per entity type | e.g. `example-loader` (products) | system team |
| GraphQL service application | e.g. `example-service` | system team |

Separate resources per system also mean access can be granted per system: RabbitMQ permissions
and Elasticsearch privileges are set by name pattern, so a domain's tools can be limited to
`dp.<sys>.*` (exchanges, queues, data stream) and `dp-<sys>-*` (indexes).

The naming lives in `Topology` (module `dataplatform-contract`), so publishers and loaders always
agree on it.

## Modules

| Module | Kind | Contents |
|---|---|---|
| `platform/dataplatform-contract` | plain Java library | What publishers, loaders and services agree on: `ChangeEvent`, the `Topology` naming conventions (exchanges, queues, indexes) and `DocumentMetadata` (the platform's fields in stored documents) |
| `platform/dataplatform-opentelemetry` | Spring library | OpenTelemetry for loaders and services (both starters depend on it): OTLP export of metrics and traces, off until an endpoint is configured (`ExportDefaults`), and Elasticsearch client calls as spans (`ElasticsearchTracingAutoConfiguration`) |
| `platform/dataplatform-loader-spring-boot-starter` | Spring Boot starter | One entity type per loader: configuration-driven `HttpJsonEntityLoader` (stores JSON as is), `EntityLoader<T>` SPI for sources that need code, listener on its queue (whose existence it checks on startup), retries and dead-lettering |
| `platform/dataplatform-service-spring-boot-starter` | Spring Boot starter | Startup check of its indexes (`IndexVerifier`), `DocumentRepository<T>` (get, multi-get, paged search straight from the client's `SearchArguments`), filter language (`QueryFields`, `SearchArgumentParser`, `ElasticsearchFilters`, shared filter inputs), shared GraphQL types (`PageInfo`), error mapping, query limits (depth, top-level fields, estimated cost, input length, search timeout) |
| `examples/example-internal-system` | app | Stand-in internal system: `GET /api/products/{id}` plus admin endpoints that simulate changes |
| `examples/example-loader` | app | Loader for the `product` entity type. Configuration only (`entity-type` and `source-url`), no code. |
| `examples/example-service` | app | GraphQL schema and controller for products |
| `build-logic` | Gradle included build | Convention plugins: `dataplatform.java-conventions`, `dataplatform.spring-library`, `dataplatform.spring-boot-application`, `dataplatform.integration-test` (Testcontainers suite of the starters) |

## Consistency model

- **The source always wins.** Every event makes the loader fetch the current state, and whatever
  the fetch returns is written unconditionally. There are no version checks, so the loader never
  reads a field of the data. The event says only which entity changed, not how: a creation, a
  change and a deletion are the same event. Duplicate, replayed or out-of-order events all
  converge to the source's state; an entity deleted and recreated in the meantime is stored.
- **Deletes.** A fetch answered with `404` or `410` removes the document.
- **Document id.** The document id in Elasticsearch is always the `entityId` of the change event,
  whether the entity is stored or removed. A removal therefore deletes exactly the document an
  earlier event stored, and services look documents up by the same id. The id is never taken
  from the document's content. If a source's ids need normalizing, the publisher does that in
  the event.
  Ids aren't validated by the platform: only known internal systems publish events, and meeting
  the id requirements (unique, stable, at most 512 bytes, no surrounding whitespace or control
  characters, never `.` or `..`) is a condition for onboarding; see the README's "Adding a new
  internal system".
- **Overlapping events for the same entity: accepted by default, excluded on request.** Events
  are processed in parallel, with no coordination per entity. If the same entity changes twice
  in quick succession and the fetch-and-write for the first change spans the whole
  fetch-and-write for the second, the older state can be written last; for a delete, the entity
  reappears. It then stays until the entity's next change or a refresh. With several consumers
  and a prefetch, a batch job that updates the same entity twice can hit this, but it stays rare.
  By default it is accepted, and an admin fixes the occasional case by refreshing the entity.
  For sources whose data must always be correct, a loader can be made sequential
  (`sequential: true`): one consumer thread, and a single active consumer on the queue, so only
  one replica consumes and the others are standbys. Since every event fetches the current state,
  strictly sequential processing makes the last write the latest state, without any version in
  the data. Exclusive consumers would have kept this purely in the loader, but quorum queues
  accept and ignore them. A version guard (`version_type=external_gte`) was considered too: it
  needs a version from every source and doesn't cover deletes.
- **Documents that don't fit the mapping** (for example, a new field under `dynamic: strict`, or a
  value of the wrong type) go straight to the DLQ: have the index definition updated (or fix
  the data in the source), then replay them. The loader recognizes them by Elasticsearch's error
  type (`strict_dynamic_mapping_exception`, `document_parsing_exception`,
  `mapper_parsing_exception`, `action_request_validation_exception`), not by the HTTP status.
  Other 400 responses concern the index rather than the document, such as an alias without a
  write index during a reindex, or a closed index. Those are retried like any other transient
  failure.
- **Missing index.** Writes require the index alias to exist, so a loader never creates an index
  with a guessed mapping when the index hasn't been created yet. The write fails and is retried.
- **Failures.** Transient errors (source or Elasticsearch down, index missing) are retried by
  the broker, with the delayed retry of RabbitMQ 4.3 quorum queues. The loader rejects the
  message (`basic.reject` with requeue), and the queue holds it for `n × base-delay` (capped at
  `max-delay`) before it delivers it again, where *n* is the number of failed attempts. With the
  defaults (`dataplatform.loader.retry.*`) the retries come after 1, 2, 3, 4 and 5 minutes, so an
  outage of up to about 15 minutes is bridged. The consumer isn't blocked while a message waits,
  and each failed attempt is logged as one WARN line. When the last retry fails, the loader
  moves the message to the DLQ. Malformed events, unknown entity types and documents that
  Elasticsearch rejects go to the DLQ immediately. Each dead-lettered message is logged as one
  WARN line, and the reason is stored in its `x-dp-error`, `x-dp-attempts`,
  `x-dp-original-queue` and `x-dp-failed-at` headers. The loader publishes a dead letter straight
  to the DLQ (default exchange, the queue's name as routing key, `mandatory`) and acknowledges the
  original only once RabbitMQ confirms it (publisher confirms, `retry.dead-letter-confirm-timeout`,
  10 s). So a dead letter can't be lost between the two, and it doesn't depend on the dead-letter
  exchange's binding. If RabbitMQ returns, refuses or doesn't confirm it, the loader logs an error
  and rejects the original without requeue, leaving it to the queue's own dead-lettering. The
  queue's delivery limit (equal to `max-retries`) and dead-letter exchange dead-letter a message
  as well if the loader stops without answering, for example when it crashes; such messages have
  no `x-dp-*` headers.
- **A slow source can't hold a consumer.** The configuration-only loader calls the source with
  a connect timeout (5 s) and a read timeout (30 s), and a timeout counts as a transient error
  like any other. Without them, a source that accepts connections but never answers would block
  a consumer thread indefinitely, and the HTTP client's default connect timeout is 3 minutes.
  Response bodies are read up to `max-response-size` (10 MB). A larger entity is dead-lettered at
  once, because retrying doesn't make it smaller. Other client settings, such as an SSL bundle
  for mutual TLS, come from Spring Boot's `spring.http.clients.*`.
- **Source authentication is configuration too.** Sources expect either basic authentication
  or an OAuth2 access token. For OAuth2, the loader uses the client credentials grant against
  Keycloak and authenticates with a client certificate (`tls_client_auth`) instead of a secret,
  so no shared secret has to be distributed and rotated; the certificate comes from a Spring
  Boot SSL bundle. Token handling (caching, renewal one minute before expiry) is Spring
  Security's OAuth2 client, used as a library only: the loader doesn't include
  `spring-boot-security`, so no web security is switched on for its actuator endpoints. A token
  the source rejects is dropped, so the broker-side retry gets a new one. Authentication
  failures count as transient errors, like an unavailable source.
- **The RabbitMQ topology is infrastructure, created before the applications.** Exchanges,
  queues and bindings come from RabbitMQ definitions that are applied when the shared
  infrastructure is set up, before loaders and internal systems are deployed. Previously the
  loader declared its queue at startup, and RabbitMQ silently dropped every event published
  before that: on a first deployment, for a new entity type, or after a queue was recreated.
  With the topology in place first, that window doesn't exist. Loaders only check that their
  queues exist, and fail at startup otherwise, rather than creating a queue nobody reviewed.
  Internal systems declare nothing. Outside local development, RabbitMQ is
  configured by the hosting provider, which may use queue arguments or policies, so loaders
  don't check the queues' settings: a loader can't see policies. The retry settings therefore
  live in two places, RabbitMQ and the loader's configuration, and may drift. That is safe: the
  loader dead-letters after its own `max-retries` either way, and the broker's delivery limit is
  only the backstop. Single active consumer for sequential loaders is a requirement of the
  hand-over. A test in the example compares the local definitions with the loader's settings at
  build time. Loaders have no option to declare their queues, so the bootstrap is the one
  definition. Considered instead: an alternate exchange to collect unroutable events, and
  publisher confirms with `mandatory` in the internal systems. Both only notice a missing queue
  after the event is sent; the bootstrap prevents it. Publisher confirms stay useful for broker
  outages (roadmap item 2).
- **A JSON Schema guards what gets stored.** Elasticsearch's strict mapping rejects unknown
  fields but not missing ones, and one stored document without a non-null GraphQL field breaks
  every search that includes it. A loader can therefore validate each document against a JSON
  Schema (draft 2020-12, `format` asserted, the schema itself checked against the meta-schema at
  startup). A document that fails is dead-lettered at once and the stored version stays, so a
  bad record in the source makes that entity stale, not the API unusable, and the DLQ shows the
  problem. The schema is a language-neutral form of the distribution contract that the source
  team can validate against too. It lives with the loader while the GraphQL schema lives with
  the service, so the two are kept aligned by convention: only fields the JSON Schema requires
  (non-null) may be non-null in GraphQL. Enforcing required fields in Elasticsearch (an ingest
  pipeline as `index.final_pipeline`) was considered and works, but would move this into the
  index definition, away from the source contract. Validation uses networknt
  `json-schema-validator` 3.x, which is built on Jackson 3 like the rest of the platform.
- **The index heals itself: a background refresh of the oldest documents.** A delete whose
  event is lost, or dead-lettered and never replayed, would otherwise leave its document
  forever: a resync only republishes entities that exist. So every loader stores, in a hidden
  field (`_dp.refreshedAt`), when it last fetched each document, and while its queue is empty it
  re-fetches the ones fetched longest ago, through refresh events on its own queue. A deleted
  entity returns 404 and its document is removed; a stale one (see overlapping events above) is
  corrected. The queue doubles as the load signal: a batch is only queued when no events wait,
  so changes keep priority, and the cost (one source call per document per cycle) is capped by
  `batch-size` per `interval`. A refresh time had to be the platform's own: a source's
  `updatedAt` doesn't change when a document is refetched, so "oldest" would always pick the
  same documents, and not every source has one. Considered instead: a full rebuild into a new
  index with an alias switch (needs coordinating live changes with the rebuild; still the way
  for mapping changes, see the roadmap) and mark-and-sweep after a resync (needs a reliable
  "resync finished" signal, which concurrency and delayed retries make hard).
- **Refreshes have an exchange of their own.** Refresh events used to go to the loader's queue
  through the default exchange. That kept them away from other consumers of `dp.<sys>.changes`,
  but RabbitMQ checks permission to publish per exchange, not per target queue, so anyone allowed
  to use the default exchange could put events on any system's queue. With `dp.<sys>.refresh`,
  bound only to the system's loader queues, a tool can be allowed to queue refreshes for one
  system and nothing else. The loader publishes refreshes with `mandatory`, because RabbitMQ
  can't show whether the exchange is bound; an unbound one is logged instead of silently
  dropping refreshes.
- **What loaders processed lately is kept in Elasticsearch, not Redis.** Tools need to see
  recent events across every replica of a system's loaders, for a few minutes. Redis would
  expire entries exactly (sorted sets or lists), but it would be one more service to host,
  secure and monitor, and to configure in every loader; Elasticsearch is already there. A data
  stream per system (`dp.<sys>.loader-events`) takes the entries, with a lifecycle policy that
  deletes them after about an hour: lifecycle runs aren't exact (every 10 minutes by default),
  so tools filter on time, and the policy only bounds storage. One stream per system rather
  than one shared stream, so access is granted per index pattern; per-document access would
  need a paid Elasticsearch feature. Recording goes through a bounded buffer written in bulk by
  a thread of its own and drops entries when Elasticsearch can't keep up, so it can never slow
  down or fail processing.
- **Longer outages.** An outage that lasts longer than all retries together still moves the
  events of that period to the DLQ, which then need to be replayed (see the roadmap).
- **Initial load and resync.** These publish an event for every id. The example system has
  `POST /admin/products/republish`.

## Decisions and trade-offs

- **The Elasticsearch Java client is used directly (no Spring Data Elasticsearch).** This gives
  explicit control over aliases and index definitions, and lets the loader pass JSON bytes
  through without parsing them into objects. It is also one less mapping layer.
- **Index alias plus a physical index.** This allows a zero-downtime reindex later: create `-000002`
  with a new mapping, backfill, then switch the alias.
- **One loader per entity type.** Each loader consumes exactly one queue and writes to exactly
  one index, which keeps its responsibility clear. Entity types can be deployed, scaled and
  monitored independently, and a failing source endpoint or a growing DLQ affects only its own
  type. The cost is more deployments per system. Since loaders are configuration only, these can
  all be the same image with different settings.
- **The loader doesn't know the data's structure; the index definition is written for the
  service.** Only the internal system (which produces the data) and the service (whose GraphQL
  schema and queries depend on it) need to know the model. The index definition is written for
  the service's queries, and `dynamic: strict` makes schema drift in the source visible as
  dead-lettered messages instead of silently guessed field types.
- **Indexes are infrastructure, created and changed by the hosting provider.** Like the
  RabbitMQ topology, indexes are created before the applications are deployed, and mapping and
  settings changes (replicas, analyzers, new fields, reindexing) go through the hosting
  provider's process. The definitions live in `infra/elasticsearch/indexes` as the hand-over;
  locally a bootstrap container applies them. The applications have no rights or code to manage
  indexes. Instead, each service checks on startup that its indexes exist and map every field it
  filters, sorts and searches on with a suitable type, plus the tie-breaker and `_dp.refreshedAt`,
  and refuses to start otherwise. That turns drift between the definition the provider applied
  and the service's expectations into a failed deployment, not into query errors. Startup waits
  for an unreachable Elasticsearch (`index-check-timeout`) rather than failing at once, so
  starting the platform and Elasticsearch together doesn't cause restarts.
- **The platform has its own filter language instead of exposing Elasticsearch.** Some consumers
  query Elasticsearch directly today, which ties them to a specific Elasticsearch version and to
  the index layout. The GraphQL API instead offers typed filter inputs per entity type, with
  `and`, `or` and `not` and a fixed set of operators (`eq`, `in`, ranges, `prefix`, `match`,
  `exists`). They are parsed into a storage-independent `Filter` model, which
  `ElasticsearchFilters` translates. That class is the only one that changes when Elasticsearch
  is upgraded or replaced. The schema lists exactly which fields can be filtered and sorted.
  Those fields are declared once, as `QueryFields` in Java with their storage paths, and the
  service starter generates each type's page type, filter input, sort input and sort enum from them,
  so the schema and the query code can't drift apart. Checking a hand-written schema against
  them at startup was the alternative; generating was preferred so there is only one
  definition. The schema files keep the entity types and queries.
  Nesting depth, number of conditions, `in` list size and sort criteria are limited to protect
  the cluster from expensive queries.
- **Query cost is derived from each service's schema.** Depth alone doesn't bound a query's
  cost: aliases repeat a search within one request, and nested lists multiply. The service
  starter limits the number of top-level fields and an estimated cost per operation. The cost
  comes from the schema's shape and the `size` arguments, and fields with a data fetcher of their
  own (controller mappings) count as fetches. graphql-java's default property fetcher is a
  trivial data fetcher, which Spring doesn't wrap, so the starter can tell the two kinds of
  fields apart with no code per data model. Services only tune the limit, and optionally weights
  with `@cost`. Batched fetches (`@BatchMapping`) are counted per item, which overestimates them:
  the limit errs on the side of refusing.
- **Stable paging by default, snapshots on request.** Every search ends its sort with a
  tie-breaker field (`id`), because Elasticsearch can't sort on `_id` and ties would otherwise
  come back in arbitrary order. That makes paging repeatable as long as the data doesn't
  change. Clients that must see a consistent set while the data changes ask for a snapshot,
  which is an Elasticsearch point in time with a keep-alive refreshed on every request. A
  point-in-time id names the indexes it covers, and a search on it names no index, so the
  repository always adds an `_index` filter for the index it reads: a snapshot opened on another
  index returns nothing. Open snapshots hold
  resources in the cluster (`search.max_open_pit_context`, 300 per node by default), so
  snapshots depend on the rate limiting still open in review finding H4.
- **Two ways to page: numbers for the first 10,000, cursors for everything.** `page` and `size`
  map to `from` and `size`, which Elasticsearch limits to the first 10,000 results and which get
  more expensive the deeper they go. Consumers must be able to read the full dataset, so every
  page also returns a cursor: the sort values of its last result, passed back as `search_after`.
  That works for any sort because the tie-breaker makes positions unique, costs the same at any
  depth, and with a snapshot gives a consistent read of everything. Counting is separate: a
  search counts up to `count-limit` (10,000, Elasticsearch's own default) and says whether the
  count is exact; a client that needs the exact number asks for it per search, and only that
  search pays for it. `hasNext` doesn't depend on the count: the repository fetches one result
  more than the page.
- **The source endpoint is the distribution contract.** The loader can't filter or reshape the
  data, so the internal system's endpoint must return only what may leave the system. GraphQL
  only exposes the fields declared in the schema. Even so, anything returned is stored in the
  platform.
- **Messages are parsed with Jackson directly** (no `__TypeId__` header needed), so publishers
  can be written in any language.
- **The RabbitMQ starter is `spring-boot-starter-rabbitmq`** (`spring-rabbit`, AMQP 0.9.1). Since
  Spring Boot 4.2, `spring-boot-starter-amqp` is the generic AMQP 1.0 client, so don't use it here.
- **Retries are broker-side, not in the listener.** Spring's in-process listener retry blocks the
  consumer thread for the whole backoff, and only fits short delays. The loader instead
  acknowledges messages itself (manual acknowledgement) and uses the quorum queue's delayed retry
  (RabbitMQ 4.3), whose delay grows linearly. It must reject with `basic.reject`: since 4.3,
  `basic.nack` with requeue does not count as a failed delivery, so it would neither delay the
  message nor reach the delivery limit. The former `rabbitmq-delayed-message-exchange` plugin is
  deprecated and archived, so it is not an option.
- **One combined module per starter** (autoconfigure and starter in one), which fits a
  single-organization platform.

## Roadmap / next steps

1. **Security for services.** Use an OAuth2 resource server
   (`spring-boot-starter-oauth2-resource-server`) in the service starter, with scopes per system.
   Add field-level authorization for external parties if needed.
2. **Reliable publishing in internal systems.** Use a transactional outbox, or publisher confirms
   plus `mandatory`, so events are not lost when the broker is briefly unavailable.
3. **Resync and reindex tooling.** Resync a full entity type (single ids are covered by the admin
   starter, item 6), and alias switching for mapping changes.
4. **DLQ handling.** Add a shovel or endpoint to replay dead letters. The DLQ depth is reported
   (`dataplatform.loader.dlq.messages`); alerts on it belong to the hosting environment. Replaying
   would fit in the admin UI of item 6.
5. **Publishing the starters.** Add `maven-publish` to the internal artifact repository, so system
   teams can build loaders and services in their own repositories.
6. **Admin starter for loaders** (`platform/dataplatform-admin-spring-boot-starter`). A small web
   UI that a domain team adds to an admin application of its own (or to one of its loaders), set
   up with the system and entity type pairs it covers:

   ```yaml
   dataplatform:
     admin:
       entities:
         - system: crm
           entity-type: customer
   ```

   - **Recent events:** lists what the configured loaders processed in the last minutes (default
     5), across all their instances, from `dp.<sys>.loader-events` (written by loaders with
     `event-log.enabled`): time, entity id, outcome, attempt, origin, error and instance.
   - **Queue events by id:** puts refresh events for the given ids on the loader's queue
     through `dp.<sys>.refresh` with `origin=admin-ui` (the same message as `EntityRefresher`
     builds), so they are processed with the usual retries and dead-lettering.
   - **Access:** the configured pairs are the only ones the UI and its endpoints accept, and the
     application's credentials should allow no more: read on `dp.<sys>.loader-events` in
     Elasticsearch, write on `dp\.<sys>\.refresh` in RabbitMQ. The starter is secure by default:
     it refuses to start unless the application has set up authentication (for example Spring
     Security with the organization's single sign-on), and never serves an open page.
   - **Dependencies:** web MVC and a static page with two small JSON endpoints (no template
     engine), the RabbitMQ and Elasticsearch clients, and `dataplatform-contract` for the
     naming. It doesn't depend on the loader starter.
   - **Already in place:** the refresh exchange, the event log data stream (template, lifecycle
     policy, `Topology.loaderEvents`) and its recording in the loader starter.
   - **When it is built:** its integration tests need RabbitMQ and Elasticsearch too. Add
     `java-test-fixtures` to the loader starter then, and share `Infrastructure` and
     `TestProperties` instead of copying them a third time.
