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

1. The internal system publishes a *thin* `ChangeEvent` (entity type, entity id, change type,
   metadata) to its exchange.
2. The system's loader consumes the event from the queue for that entity type.
3. The loader fetches the **current** state from the internal system's API.
4. The loader writes the document to the entity type's index, or deletes it.
5. The system's GraphQL service reads from the index (alias).
6. Clients only ever talk to the service. They never reach the internal system or the broker.

## Per-system isolation

Each logical internal system (`<sys>`) gets its own:

| Resource | Name | Owner |
|---|---|---|
| Topic exchange | `dp.<sys>.changes` (routing key = entity type) | declared by publisher and loader |
| Queue per entity type | `dp.<sys>.<entityType>` (quorum, delivery limit) | loader starter |
| Dead-letter exchange and queue | `dp.<sys>.dlx` → `dp.<sys>.<entityType>.dlq` | loader starter |
| Index alias per entity type | `dp-<sys>-<entityType>` → `dp-<sys>-<entityType>-000001` | loader starter |
| Loader application | e.g. `example-loader` | system team |
| GraphQL service application | e.g. `example-service` | system team |

The naming lives in `Topology` (module `dataplatform-events`), so publishers and loaders always
agree on it.

## Modules

| Module | Kind | Contents |
|---|---|---|
| `platform/dataplatform-events` | plain Java library | `ChangeEvent`, `ChangeType` and `Topology` naming conventions. The contract for publishers. |
| `platform/dataplatform-loader-spring-boot-starter` | Spring Boot starter | `EntityLoader<T>` SPI, RabbitMQ topology and listener, retries and dead-lettering, index creation from a mapping file, versioned writes |
| `platform/dataplatform-service-spring-boot-starter` | Spring Boot starter | `DocumentRepository<T>` (get, multi-get, paged search), shared GraphQL types (`PageInfo`), error mapping, query depth limit |
| `examples/example-internal-system` | app | Stand-in internal system: `GET /api/products/{id}` plus admin endpoints that simulate changes |
| `examples/example-loader` | app | `ProductLoader`: the only code a system team writes for a loader |
| `examples/example-service` | app | GraphQL schema and controller for products |
| `build-logic` | Gradle included build | Convention plugins: `dataplatform.java-conventions`, `dataplatform.spring-library`, `dataplatform.spring-boot-application` |

## Consistency model

- **Thin events, fetch on processing.** The loader stores what the source holds *now*, not what
  the event said. Duplicate, replayed or out-of-order events all converge to the same state.
- **External versioning.** If `EntityLoader.version()` returns a monotonically increasing version,
  writes use Elasticsearch `version_type=external_gte`. A slow consumer can then never overwrite
  newer data with older data. A stale write is detected (HTTP 409) and skipped.
- **Deletes.** These come either from an explicit `DELETE` event or from an `UPSERT` whose fetch
  finds nothing.
- **Failures.** Transient errors (source or Elasticsearch down) are retried with exponential
  backoff (`spring.rabbitmq.listener.simple.retry.*`). After the retries, the message goes to the
  DLQ. Malformed events and unknown entity types go to the DLQ immediately. Each dead-lettered
  message is logged as one WARN line, and the reason is stored in its `x-dp-error`,
  `x-dp-original-queue` and `x-dp-failed-at` headers. The quorum queue
  `x-delivery-limit` is a broker-side safety net against endless redelivery.
- **Initial load and resync.** These replay `UPSERT` events for all ids. The example system has
  `POST /admin/products/republish`.

## Decisions and trade-offs

- **The Elasticsearch Java client is used directly (no Spring Data Elasticsearch).** This gives
  explicit control over versioning, aliases and index definitions. It is also one less mapping
  layer.
- **Index alias plus a physical index.** This allows a zero-downtime reindex later: create `-000002`
  with a new mapping, backfill, then switch the alias.
- **Mapping files are owned by the loader** (`src/main/resources/elasticsearch/<entityType>.json`).
  The loader is the writer, so it owns the schema. `dynamic: strict` catches drift early.
- **Messages are parsed with Jackson directly** (no `__TypeId__` header needed), so publishers can be
  written in any language.
- **The RabbitMQ starter is `spring-boot-starter-rabbitmq`** (`spring-rabbit`, AMQP 0.9.1). Since
  Spring Boot 4.2, `spring-boot-starter-amqp` is the generic AMQP 1.0 client, so don't use it here.
  Listener retry is configured with `spring.rabbitmq.listener.simple.retry.max-retries` (Boot 4.2
  renamed it from `max-attempts`). The loader starter keeps rejections out of the retry loop.
- **One combined module per starter** (autoconfigure and starter in one), which fits a
  single-organization platform.

## Roadmap / next steps

1. **Security for services.** Use an OAuth2 resource server (`spring-boot-starter-oauth2-resource-server`)
   in the service starter, with scopes per system. Add field-level authorization for external
   parties if needed.
2. **Reliable publishing in internal systems.** Use a transactional outbox, or publisher confirms
   plus `mandatory`, so events are not lost when the broker is briefly unavailable.
3. **Resync and reindex tooling.** Add a loader admin endpoint, or a scheduled job, to resync one
   id or a full entity type, and alias switching for mapping changes.
4. **DLQ handling.** Add alerts on DLQ depth and a shovel or endpoint to replay dead letters.
5. **Observability.** Add Micrometer counters (processed, skipped stale, failed) and timers per
   entity type, plus tracing from event to index.
6. **Cursor pagination.** Use `search_after` for deep paging past Elasticsearch's 10,000-result
   window.
7. **Integration tests.** Use Testcontainers (RabbitMQ and Elasticsearch) for the starters.
8. **Publishing the starters.** Add `maven-publish` to the internal artifact repository, so system
   teams can build loaders and services in their own repositories.
