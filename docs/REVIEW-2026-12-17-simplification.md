# Simplification review: 2026-12-17

Review of the codebase at commit `da5d89e` for maintainability and readability, with one
question in mind: the platform will have many loaders and services, and it replaces a system
that became unmaintainable because it was too complex to read. Correctness was covered by
[REVIEW-2026-12-16](REVIEW-2026-12-16.md); this review doesn't repeat it.

**How to use this file:** same as the 2026-12-16 review: each finding has an id and a status.
When you handle one, update its status (`Open` → `Fixed` / `Won't fix` / `Deferred`) and add a
short note.

## Verdict

The design is simple, and the code mostly reads well: small classes, clear names, and comments
that explain *why*. The complexity that has crept in comes from two places:

1. **What each team writes per entity type.** A new GraphQL service repeats the same eight search
   arguments in the schema, the controller and `DocumentQuery`, and wires the same three objects
   together by hand. With many services, this is where most of the code will be, so it matters
   most (S1, S2).
2. **Things done in more than one way inside the starters.** Two document representations
   (`RawJson` and objects), two sources for every default value, two ways to create the RabbitMQ
   topology, three ways to enforce publisher confirms, and test-only constructors next to the
   real ones. Each one is small, but a reader has to understand all the variants (S3 to S8).

None of this is urgent. S1 and S2 change the API teams code against, so they are cheapest to do
before the first real services exist.

## Status overview

| Id | Impact | Finding | Status | Notes |
|---|---|---|---|---|
| S1 | High | Every service repeats the search arguments in three places and wires the repository, parser and fields by hand | Fixed | New `SearchArguments` record, bound with `@Arguments`; the repository keeps its `QueryFields` and parses `filter`/`sort` itself (`search(SearchArguments)`), so a controller method is one line and injects only the repository. A repository created without `QueryFields` refuses filter and sort as a bad request. `QuerySchema` also generates `<Type>Page`. README, ARCHITECTURE and example service updated. Verified: unit and integration tests, and GraphQL queries against the running example stack (search, filter, sort, snapshot, cursor, bad request). Commit `c1668ac`. |
| S2 | High | `DocumentQuery` has 8 positional, nullable arguments and 4 ways to construct it | Fixed | One canonical constructor plus `DocumentQuery.builder()`; the two short constructors and `text(...)` are gone. `search(DocumentQuery)` stays for searches a service builds itself. Commit `c1668ac`. |
| S3 | Medium | Documents are parsed up to three times, through two representations (`RawJson` and objects) | Fixed | `ChangeEventProcessor` converts the document to an `ObjectNode` once; validator and store take it. `HttpJsonEntityLoader` returns its parsed tree. `RawJson` deleted. Commit `6b426ea`. |
| S4 | Medium | Every default value is defined twice (`@DefaultValue` and a `defaults()` factory), plus test-only constructors | Fixed | `defaults()`, `none()` and the null fallbacks removed; test-only constructors removed from the processor, listener, background refresh, HTTP loader, `Retry` and `QueryFields.Field`. Tests bind properties through a `TestProperties` helper. Kept: the package-private `IndexVerifier` constructor with a short backoff, so its tests stay fast. Commit `6b426ea`. |
| S5 | Medium | Over 100 lines of hand-written property validation with hand-typed property names | Fixed | `@Validated` with Jakarta constraints (`spring-boot-starter-validation`); constructors only keep the checks that compare two values, plus the response-size range and name rules. Startup reports every invalid property at once. Commit `6b426ea`. |
| S6 | Medium | The queue arguments are defined in four places; `declare-topology` is a second way to create the topology | Fixed | Decision (2026-12-17): remove `declare-topology`. `LoaderQueues`, its test and the `Declarables` bean are gone; `topology.json` and its test are the one definition. `TopologyVerifier` checks two names with `AmqpAdmin.getQueueInfo` (no reply-code digging). `LoaderIT` imports its own small definitions file into the test broker, as the bootstrap does. The stale javadoc, README, architecture note and the L5 note are corrected. Commit `3d5c0dc`. |
| S7 | Medium | The `EntityLoader` is chosen by hand-written logic inside the processor bean (9 parameters) | Fixed | The `HttpJsonEntityLoader` is its own bean (`@ConditionalOnMissingBean(EntityLoader.class)`) and the processor takes the one `EntityLoader`. `resolveLoader` is gone; the HTTP loader bean names `source-url` when it is missing, since Spring's own "no bean" message doesn't, and the processor refuses a custom loader next to a `source-url`. Commit `dcf2fad`. |
| S8 | Medium | Publisher confirms are enforced in three places, two of them different mechanisms | Fixed | `PublisherConfirmDefaults` (an `EnvironmentPostProcessor`, like `ExportDefaults`) sets correlated confirms and returns as defaults; the `BeanPostProcessor` is gone and the `DeadLetterPublisher` bean keeps the one check. The listener retry and observation checks stay: Boot already defaults both to off, so only an override trips them. Commit `dcf2fad`. |
| S9 | Medium | `DocumentRepository.search` is one 90-line method doing six things | Fixed | `search` is now a dozen lines over a `Paging` record, `buildRequest`, `toPage` and `translate`. The input checks stay in the repository, since they also guard queries the service builds itself. Commit `dcf2fad`. |
| S10 | Low | `QueryFields` has two modes; the one without a type name is only used by tests | Fixed | `QueryFields.builder(String)` is the only builder and `typeName()` is a plain `String`; the auto-configuration filter and `QuerySchema.of`'s error case are gone. Commit `8686146`. |
| S11 | Low | Listener exception handling still carries Spring AMQP container concepts it no longer uses | Fixed | `UnprocessableEventException` is a plain `RuntimeException`; the listener looks for it in the cause chain (new test for a wrapped one), and `describe` prints the exception it gets. Commit `8686146`. |
| S12 | Low | Small duplications in the loader starter (tags, schedulers, queue counts, DLQ name) | Fixed | Tag names in `LoaderTags`; the scheduler code in a shared `PeriodicTask`; the DLQ name from `Topology.deadLetterQueue(queue)`; the gauge interval a constant. With S6, the queue message counts use `AmqpAdmin.getQueueInfo` too (commit `3d5c0dc`). Commit `8686146`. The store now gets its index once, in its constructor: `DocumentStore.upsert(id, document)` and `delete(id)`. Commit `9ed2628`. |
| S13 | Low | Smaller readability items in the service starter | Fixed | `SearchArgumentParser` takes `ServiceProperties` and parses each filter with a small `FilterParser` that holds the condition count; `ElasticsearchFilters` sets range bounds with one generic helper for numbers and dates; `IndexVerifier` builds `NUMBER` and `SEARCHABLE` as unions. `NumberRange` and `DateRange` stay two typed filters, so service code keeps type checks. Commit `634aac4`. |
| S14 | Low | Comments carry history, and the same property is documented in three places | Fixed | The `changeType` history is gone from `ChangeEvent` and the listener; the Elasticsearch 9.5 and Spring Security 7.2 notes stay, next to their workarounds. The record javadoc is the one property reference (it feeds the configuration metadata); the README table is replaced by a pointer and a map to the sections, and the examples no longer repeat defaults. Commit `634aac4`. |

Suggested order: S1 and S2 together (they change the service API), then S3, S4 and S5 (they
remove the most code), then the rest as the files are touched anyway.

---

## S1. Every service repeats the search arguments in three places

Files: `examples/example-service/.../ProductController.java`, `product.graphqls`,
`ExampleServiceApplication.java`

To expose one entity type, a team writes:

- the `products(search, filter, sort, page, size, snapshot, after, exactCount)` field in the
  schema, and a `ProductPage` type;
- a controller method with the same eight `@Argument` parameters, which passes them on
  positionally to `new DocumentQuery(...)`;
- the controller's constructor taking the repository, the `SearchArgumentParser` *and* the
  `QueryFields`, although the repository was already created with those same `QueryFields`
  (`factory.create("dp-example-product", Product.class, productFields, ...)`) and then forgets them.

When a search argument is added to the platform (as `snapshot`, `after` and `exactCount` were),
every service has to change in three places. With many services, this is the code that will
make up most of the platform.

Recommendation:

- Keep the `QueryFields` in the `DocumentRepository` (the factory has them already) and let it
  own the parsing, so a service never handles `SearchArgumentParser` or `QueryFields` itself.
- Add one argument record to the starter, bound with Spring for GraphQL's `@Arguments`:
  ```java
  @QueryMapping
  DocumentPage<Product> products(@Arguments SearchArguments arguments) {
      return products.search(arguments);
  }
  ```
  New platform arguments then only change the starter and the schema.
- Let `QuerySchema` also generate `<Type>Page` (`items` and `pageInfo`), like it already generates
  `<Type>Filter` and `<Type>Sort`. The `products(...)` field itself stays hand-written, since its
  name and description belong to the service.

## S2. `DocumentQuery` has 8 positional, nullable arguments and 4 ways to construct it

File: `platform/dataplatform-service-spring-boot-starter/.../DocumentQuery.java`

`new DocumentQuery(search, filter, sort, page, size, snapshot, after, exactCount)` has two
`Integer`s next to each other (`page`, `size`), two `String`s that mean very different things
(`text`, `after`) and a `Boolean` that can be null. Swapping two of them compiles. There are also
two shorter constructors and `DocumentQuery.text(...)`, used by tests only.

Recommendation: with S1, services no longer build it. Keep one canonical constructor for the
repository and tests, or a small builder (`DocumentQuery.builder().text("lamp").size(10).build()`)
if tests need readable construction. Remove the other constructors and `text(...)`.

## S3. Documents are parsed up to three times, through two representations

Files: `HttpJsonEntityLoader`, `JsonSchemaDocumentValidator`, `ElasticsearchDocumentStore`,
`RawJson`, `EntityLoader`, `DocumentValidator`, `DocumentStore`

One event with the configuration-only loader and a schema:

1. `HttpJsonEntityLoader.requireJsonObject` parses the body to check that it is an object, then
   throws the tree away and returns `RawJson`.
2. `JsonSchemaDocumentValidator.validate` parses it again (`document instanceof RawJson raw ? ...
   : valueToTree(...)`).
3. `ElasticsearchDocumentStore.withMetadata` parses it a third time (the same `instanceof`
   branch), checks again that it's an object, and adds `_dp`.

`RawJson`'s javadoc says it "is written to Elasticsearch unchanged", which stopped being true when
`_dp.refreshedAt` was added. So `RawJson` no longer buys anything, and every component that
receives a document has to handle `Object` as either `RawJson` or a POJO.

Recommendation: convert once. `ChangeEventProcessor` turns whatever the `EntityLoader` returned
into an `ObjectNode` (one place that checks "is a JSON object"), and `DocumentValidator` and
`DocumentStore` take that `ObjectNode`. `HttpJsonEntityLoader` returns the tree it parsed.
`RawJson` and both `instanceof` branches go away, and `DocumentStore.upsert` gets a precise type
instead of `Object`.

## S4. Every default value is defined twice, plus test-only constructors

Files: `LoaderProperties`, `ServiceProperties`, and the classes listed below

- `LoaderProperties.Retry` has `@DefaultValue("5") int maxRetries, @DefaultValue("1m") ...` and
  also `Retry.defaults()` returning `new Retry(5, Duration.ofMinutes(1), null)`; the dead-letter
  confirm timeout appears a third time inside the compact constructor. The same holds for `Http`,
  `Refresh` and `Auth.none()`. `ServiceProperties.defaults()` repeats all 15 values positionally
  in one line. Change a default in one place and the other silently disagrees.
- The compact constructors contain `retry = retry != null ? retry : Retry.defaults()` for each
  nested record, which only matters when the record is built by hand (tests), since binding
  applies `@DefaultValue`.
- Several classes have a second constructor that only tests use: `ChangeEventMessageListener`
  (fills in `"unknown"` for system and entity type), `BackgroundRefresh`, `ChangeEventProcessor`
  (`DocumentValidator.NONE`), `HttpJsonEntityLoader` (default max size), `Retry` (3 arguments),
  `QueryFields.Field` (4 arguments). A reader has to check which one production uses.
- The listener's `outcome != null ? outcome : STORED` exists only for mocks that return null.

Recommendation: defaults live only in `@DefaultValue`. Tests get properties by binding, as
`RabbitTopologyDefinitionsTest` already does: one small test helper such as
`TestProperties.loader(Map.of("dataplatform.loader.retry.max-retries", "1"))`. Each class keeps
one constructor; tests pass `ObservationRegistry.NOOP` or `DocumentValidator.NONE` explicitly.

## S5. Over 100 lines of hand-written property validation

Files: `LoaderProperties` (about 75 lines of checks), `ServiceProperties` (about 35)

Each check is written out by hand, including the property name in the message
(`"Property 'dataplatform.loader.retry.base-delay' must be positive, but is "`). The name is
typed separately from the field it belongs to, so a rename leaves a wrong message behind, and
every new property needs the same boilerplate.

Recommendation: annotate the records with `@Validated` and Jakarta constraints (`@NotBlank`,
`@Positive`, `@Min`, Hibernate Validator's `@DurationMin`). Spring Boot then reports the full
property name and value itself. Keep hand-written checks only for rules that relate two values
(`default-page-size ≤ max-page-size`, `max-delay ≥ base-delay`, auth type ↔ its section, the
token URI being https). Cost: one dependency, `spring-boot-starter-validation`.

## S6. The queue arguments are defined in four places

Files: `infra/rabbitmq/definitions/topology.json`, `LoaderQueues`, `RabbitTopologyDefinitionsTest`,
README ("RabbitMQ topology"), `DataPlatformLoaderAutoConfiguration.dataPlatformTopology`,
`TopologyVerifier`

The delayed-retry arguments, delivery limit and dead-letter settings are written in
`topology.json`, built again in `LoaderQueues`, listed a third time in the test and a fourth time
in the README. `LoaderQueues` exists for `declare-topology=true`, a second way to create the
topology, for "local development without the bootstrap". But both local options in the README
run RabbitMQ from Compose, which imports the bootstrap, so that case doesn't seem to come up.

`TopologyVerifier` builds the two full `Queue` objects (with arguments) from `LoaderQueues`, then
only uses their names. Its 25 lines of `ShutdownSignalException` reply-code digging can be
replaced by `RabbitAdmin.getQueueInfo(name)`, which returns `null` for a missing queue.

Also stale: the auto-configuration's javadoc still says the queue is "declared together with its
dead-letter queue", and the 2026-12-16 review's L5 note says the loader refuses to start when the
queue's arguments differ, which `TopologyVerifier` doesn't do (it checks existence only, as its
own javadoc says).

Recommendation (**needs a decision**): remove `declare-topology`. That deletes `LoaderQueues`,
the `Declarables` bean and both `@ConditionalOnProperty` variants; `TopologyVerifier` checks two
names from `Topology`. `topology.json` and its test remain the single definition. If there is a
local setup without the Compose broker that needs it, keep it, but let `TopologyVerifier` use
names only.

Further on: with many loaders, `topology.json` becomes a long hand-edited file where each entity
type is 4 entries. Generating it from a short list (system, entity type, sequential) would keep
it consistent; worth doing once there are more than a handful.

## S7. The `EntityLoader` is chosen by hand inside the processor bean

File: `DataPlatformLoaderAutoConfiguration.changeEventProcessor` and `resolveLoader`

The `ChangeEventProcessor` bean method takes 9 parameters, most of them to build the HTTP loader
on demand, and `resolveLoader` decides by hand between "custom bean", "source-url" and the error
cases. This is what Spring's conditions are for:

```java
@Bean
@ConditionalOnMissingBean(EntityLoader.class)
@ConditionalOnProperty(prefix = "dataplatform.loader", name = "source-url")
HttpJsonEntityLoader dataPlatformHttpEntityLoader(...) { ... }

@Bean
@ConditionalOnMissingBean
ChangeEventProcessor changeEventProcessor(LoaderProperties properties, EntityLoader<?> loader, ...) { ... }
```

"No loader" and "two loaders" then fail with Spring's own messages, and the processor bean reads
like the others. Keep one explicit check for "both a bean and a source-url" if that mistake is
likely; it's one `if`.

## S8. Publisher confirms are enforced in three places

Files: `DataPlatformLoaderAutoConfiguration` (`dataPlatformPublisherConfirms`,
`dataPlatformDeadLetterPublisher`)

A `BeanPostProcessor` rewrites the `CachingConnectionFactory` (and throws on simple confirms),
then the `DeadLetterPublisher` bean checks again that confirms and returns are on, and the
listener-retry and listener-observation properties are rejected in a third bean. The
observability module already solves the same kind of problem more simply: `ExportDefaults` is an
`EnvironmentPostProcessor` that sets default property values.

Recommendation: one `EnvironmentPostProcessor` in the loader starter that sets
`spring.rabbitmq.publisher-confirm-type=correlated`, `spring.rabbitmq.publisher-returns=true`
and `spring.rabbitmq.listener.simple.observation-enabled=false` as defaults (last property
source, like `ExportDefaults`). Keep the single check in the `DeadLetterPublisher` bean for
someone overriding them. The `BeanPostProcessor` goes away, and the platform uses one mechanism
for "defaults this starter needs".

## S9. `DocumentRepository.search` is one 90-line method doing six things

File: `platform/dataplatform-service-spring-boot-starter/.../DocumentRepository.java`

It validates paging, computes `from`/`fetch`, validates the text length, resolves the snapshot,
builds the request (with a lambda containing branches), interprets the response (timeouts,
missing contexts, totals, `hasNext` at the end of the result window, cursor, next snapshot id)
and translates Elasticsearch errors. Each part is correct, but the paging rules in particular
(`fetch == size && (!totalExact || total > from + size)`) are hard to follow when they are
spread over the method.

Recommendation: split into a small private `Paging` record (validated `page`, `size`, `from`,
`fetch`, `after`, built from the query and the properties), `buildRequest`, `toPage` and
`translate(ElasticsearchException)`. `search` becomes a dozen lines that read in order. The
input checks (`page`/`after`, text length) could also move to wherever S1 puts argument parsing,
next to the other input checks.

## S10. `QueryFields` has two modes; one is only used by tests

Files: `QueryFields`, `QuerySchema`, `DataPlatformServiceAutoConfiguration`

`QueryFields.builder()` without a type name means "I write the GraphQL types by hand". It's used
only in three tests, but it makes `typeName()` an `Optional`, adds a filter to the
auto-configuration and an error case to `QuerySchema.of`. M7 of the 2026-12-16 review introduced
generation to stop schema and fields drifting apart; the hand-written mode reopens that.

Recommendation: require a type name, remove the no-argument builder and the `Optional`.

## S11. Listener exception handling carries container concepts it no longer uses

Files: `UnprocessableEventException`, `ChangeEventMessageListener`, `DeadLetterPublisher.describe`

The listener acknowledges manually and decides the outcome itself, so the container never wraps
or interprets its exceptions any more. Still:

- `UnprocessableEventException` extends Spring AMQP's `AmqpRejectAndDontRequeueException`, and
  `isUnprocessable` checks for that base class, so any library exception of that type also
  dead-letters at once.
- `describe` unwraps `ListenerExecutionFailedException` and plain
  `AmqpRejectAndDontRequeueException`, which the listener never receives.

Recommendation: make `UnprocessableEventException` a plain `RuntimeException`, check for it (in
the cause chain, so a custom `EntityLoader` can wrap it), and let `describe` print the exception
it gets. That removes the Spring AMQP coupling from the loader's own error model.

## S12. Small duplications in the loader starter

- **Observation tags:** `"dp.system"`, `"dp.entity_type"`, `"dp.outcome"` are written out in
  `ChangeEventMessageListener`, `BackgroundRefresh` and `QueueDepthGauges`. One constants class
  (or a `KeyValues` helper taking `LoaderProperties`) keeps dashboards and code in step.
- **Scheduler lifecycle:** `BackgroundRefresh` and `QueueDepthGauges` each contain the same
  25 lines of daemon single-thread executor plus `start`/`stop`/`isRunning`. One small shared
  helper, or Spring's `TaskScheduler`, removes it.
- **Queue message count:** `BackgroundRefresh` and `QueueDepthGauges` both do
  `channel.queueDeclarePassive(queue).getMessageCount()`. `RabbitAdmin.getQueueInfo` (S6) covers
  both and `TopologyVerifier`.
- **DLQ name:** `DeadLetterPublisher` builds `queue + ".dlq"` itself instead of using
  `Topology.deadLetterQueue`, so the naming convention lives in two places.
- **Fixed values passed as parameters:** `QueueDepthGauges` takes an interval that is always
  30 seconds; `ChangeEventProcessor` passes the same index to `DocumentStore` on every call. Fine
  either way, but each is a parameter a reader has to trace.

## S13. Smaller readability items in the service starter

- `SearchArgumentParser` threads an `int[] count` through four recursive methods as a mutable
  counter. A private per-call parser object holding the counter makes the signatures shorter and
  the intent obvious. Its constructor takes four `int`s in a row from `ServiceProperties`;
  taking `ServiceProperties` avoids mixing them up.
- `ElasticsearchFilters` has two identical 15-line blocks for `NumberRange` and `DateRange`, and
  the parser casts `Object` bounds to `Double`/`String` to build them. One `Range` filter with a
  typed value, or a shared helper for the four bounds, halves that.
- `IndexVerifier`: `NUMBER` repeats every entry of `INTEGER`, and `SEARCHABLE` repeats `TEXT`
  and `KEYWORD`. Build them as unions so a new type is added once.

## S14. Comments carry history, and properties are documented in three places

The comments are a strength: they say why, not what. Two things will age badly with many
contributors:

- **History in code.** For example `ChangeEvent` ("such as a `changeType`, which earlier versions
  had"), the listener's parse comment, "Checked against Elasticsearch 9.5", "Spring Security 7.2
  still registers ...". Version-specific notes are useful next to a workaround, but "what it used
  to be" belongs in git history and goes stale.
- **Triple documentation.** Each property is described in the `LoaderProperties` /
  `ServiceProperties` javadoc (including a YAML sample), the README's "Configuration reference",
  and the example `application.yml` comments. The drift found in S3 and S6 shows what happens.
  Pick one source: the record javadoc already feeds Spring Boot's configuration metadata (IDE
  completion), so the README table could shrink to a link plus the few properties that need
  explanation.
