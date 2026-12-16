# Data distribution platform

A cache layer that distributes data from internal systems to internal and external clients:
**RabbitMQ** change events → **loaders** → **Elasticsearch** → **GraphQL services**.
It is built with Java 21+, Spring Boot 4.2 and Gradle.

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for the design, the consistency model and the roadmap.

```
platform/
  dataplatform-events                        ChangeEvent contract + topology naming
  dataplatform-loader-spring-boot-starter    shared loader functionality
  dataplatform-service-spring-boot-starter   shared GraphQL service functionality
examples/
  example-internal-system   :8081   stand-in internal system (REST + publishes events)
  example-loader            :8082   loads products into Elasticsearch (one entity type, configuration only)
  example-service           :8080   GraphQL API over the products
build-logic/                 Gradle convention plugins (Groovy DSL)
docker-compose.yml           RabbitMQ + Elasticsearch (+ example apps with profile "examples")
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

1. Initial load: publish an event for every product in the example system.

   ```powershell
   curl.exe -X POST http://localhost:8081/admin/products/republish
   ```

2. Query through GraphQL. You can also use GraphiQL in the browser at http://localhost:8080/graphiql,
   or download the schema (SDL) from http://localhost:8080/graphql/schema.

   ```powershell
   curl.exe -s http://localhost:8080/graphql -H "Content-Type: application/json" -d '{\"query\":\"{ products(search: \\\"lamp\\\") { items { id name price } pageInfo { totalElements } } }\"}'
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

1. **Publisher (in the internal system).** Publish a JSON `ChangeEvent` to exchange
   `dp.<system>.changes` with routing key `<entityType>`.

   ```json
   {"eventId":"…","sourceSystem":"crm","entityType":"customer","entityId":"123",
    "changeType":"UPSERT","occurredAt":"2026-12-16T10:15:30Z","metadata":{}}
   ```

   The internal system also needs an endpoint that returns the current state of an entity as a
   JSON object, and returns `404` (or `410`) once the entity no longer exists. Only return fields
   that may be distributed: the loader stores everything the endpoint returns.
2. **Loader, one per entity type.** This needs configuration only. Create a Spring Boot app that
   depends on `dataplatform-loader-spring-boot-starter`, and configure the entity type and its URL:

   ```yaml
   dataplatform:
     loader:
       system: crm
       entity-type: customer
       source-url: http://crm.internal/api/customers/{id}
   ```

   The loader consumes queue `dp.crm.customer` and writes to index `dp-crm-customer`. It doesn't
   know the structure of the data: it stores the JSON as it comes. Each further entity type gets
   its own loader deployment, which can be the same application with different configuration.
   For a source that needs code (several calls, authentication, not HTTP), provide one
   `EntityLoader<T>` bean instead of a `source-url`.
3. **Service.** Create a Spring Boot app that depends on `dataplatform-service-spring-boot-starter`.
   - Add the index definition (settings and mappings) as `src/main/resources/elasticsearch/<entityType>.json`
     and register it under `dataplatform.service.indexes`. The service creates the index on startup.
   - Create a `DocumentRepository<T>` per index via `DocumentRepositoryFactory`.
   - Add a schema under `src/main/resources/graphql/` plus `@QueryMapping` controllers. You can use
     the shared `PageInfo` type in your schema.

## Configuration reference

| Property | Default | Description |
|---|---|---|
| `dataplatform.loader.system` | (required) | Logical system name |
| `dataplatform.loader.entity-type` | (required) | The one entity type this loader handles; with the system, determines the queue `dp.<system>.<type>` and the index |
| `dataplatform.loader.source-url` | (required unless an `EntityLoader` bean is provided) | URL the entity is fetched from, with `{id}` as placeholder |
| `dataplatform.loader.index` | `dp-<system>-<type>` | Index alias to write to |
| `dataplatform.loader.declare-topology` | `true` | Declare the exchanges, the queue and its DLQ on startup |
| `dataplatform.loader.delivery-limit` | `5` | Quorum queue redelivery limit before a message is dead-lettered |
| `dataplatform.service.indexes.<alias>` | | Location of the index definition (settings and mappings) of an index the service owns; created or updated on startup |
| `dataplatform.service.default-page-size` | `20` | Default page size |
| `dataplatform.service.max-page-size` | `100` | Largest page size a client may request |
| `dataplatform.service.max-query-depth` | `10` | Maximum GraphQL query depth (schema introspection is exempt; turn it off with `spring.graphql.schema.introspection.enabled=false`) |

Listener concurrency, prefetch and retry use the standard `spring.rabbitmq.listener.simple.*`
properties. See `examples/example-loader/src/main/resources/application.yml`.
