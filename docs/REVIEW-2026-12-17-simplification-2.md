# Simplification review, second round: 2026-12-17

A second pass over the codebase at commit `1e56e51`, after all findings of
[the first simplification review](REVIEW-2026-12-17-simplification.md) (S1 to S14) were fixed.
Same question: the platform will have many loaders and services, and it replaces a system that
became unmaintainable because it was too complex to read.

**How to use this file:** same as the earlier reviews: each finding has an id (R1 to R8) and a
status. When you handle one, update its status (`Open` → `Fixed` / `Won't fix` / `Deferred`)
and add a short note.

## Verdict

The code is in good shape. The first round removed the duplicated per-service code and the
"two ways to do one thing" in the starters, and what is left is mostly small. Two findings are
worth real effort, because their cost grows with every service or field type:

1. **A service names each of its indexes twice** (R1): once in `dataplatform.service.indexes`
   and once when it creates the repository. The second is enough.
2. **The rules for each filter type live in four places** (R2): the `QueryFields.Type`
   javadoc, the common GraphQL schema, the parser's operator checks and the index check. A new
   field type means editing all four in step.

The rest (R3 to R8) are tidy-ups: one large auto-configuration, a duplication the S6 fix
introduced, inconsistent constructor shapes, unused API, a few stale comments, and the build
pulling in the Spring Boot BOM three different ways.

## Status overview

| Id | Severity | Finding | Status | Notes |
|---|---|---|---|---|
| R1 | Medium | A service names each index twice: in `dataplatform.service.indexes` and in `factory.create` | Fixed | `dataplatform.service.indexes` is gone. `IndexVerifier.verify` checks an index (existence, tie-breaker, `_dp.refreshedAt`, with the retry) when the first repository for it is created, keeps its mapping for the next ones, then checks the repository's fields. The factory no longer has its own list check; the example service has no `dataplatform.service` settings left. README and the repository javadoc (see R7) updated. Commit `f27194f`. |
| R2 | Medium | The rules of each filter type are spread over four places | Fixed | `QueryFields.Type` carries its filter input, operators and Elasticsearch mapping types. The parser makes one operator check (plus `match` needing a text path); `IndexVerifier` takes the mapping types from the enum. `QueryFieldsTypeTest` compares each type's operators with its input in `common.graphqls`. Behaviour change: `in` on a date is now refused by the parser too, as the schema already did. The README's operator table in "Searching" stays as user documentation. Commit `f27194f`. |
| R3 | Low | The loader auto-configuration does nine things, and its startup checks are scattered over bean methods | Fixed | The HTTP loader and its authentication moved to `HttpSourceConfiguration`, imported by the auto-configuration (283 → 199 lines). `LoaderSetupCheck` holds every rule a loader refuses to start with (listener retry, listener observation, publisher confirms and returns, `source-url` next to an `EntityLoader` bean) and reports all broken ones in one message; the bean methods no longer check anything. `LoaderSetupCheckTest` covers each rule. Also: the Elasticsearch test containers get a 3-minute startup timeout, after the default timed out repeatedly on a busy machine. Commit `7c03466`. |
| R4 | Low | The queue message count is read the same way in two classes | Fixed | A package-private `Queues.messageCount(admin, queue)` reads the count and refuses a missing queue; `QueueDepthGauges` and `BackgroundRefresh` both use it. `TopologyVerifier` keeps its own `getQueueInfo` check, since it only asks whether the queue exists and lives in the auto-configuration package. Commit `2eb251b`. |
| R5 | Low | The same settings are passed in different shapes; outcome names and observation setup are written twice | Fixed | `ChangeEventMessageListener` takes `LoaderProperties` (five parameters instead of seven), and `QueryDepthInstrumentation` takes `ServiceProperties`, like `QueryCostInstrumentation`. `BackgroundRefresh` names its outcomes as constants. A package-private `LoaderObservations.newTrace` builds both observations: a new trace with the system and entity type tags. Commit `f7773a8`. |
| R6 | Low | Unused public API and build dependencies | Fixed | Removed `DocumentPage.empty` and `PageInfo.of(page, size, total)`; `PageInfoTest` now tests the page count through the remaining `of`. The `QuerySchema` name helpers are private. The example service lost its unused GraphQL test dependency (and the catalog entry), and the application convention no longer adds the configuration processor; the starters keep it. Commit `1017036`. |
| R7 | Low | Stale or inaccurate comments | Fixed | The `DocumentRepository` javadoc was corrected with R1. The generated sort enum now says results that compare equal "always come in the same order", without naming a field. The `LoaderProperties` javadoc shows only the three properties a loader usually sets, and points to the `@param` tags. Commit `333e5b1`. |
| R8 | Low | The build gets the Spring Boot BOM in three ways and repeats the test dependencies | Fixed | `dataplatform.java-conventions` adds the BOM for tests, JUnit, AssertJ and the JUnit launcher once, from the catalog (new `junit-jupiter` and `assertj-core` entries). Both Spring conventions take the BOM from the catalog's `spring-boot-dependencies` and add only Spring Boot's test starter; `dataplatform-events/build.gradle` has no dependencies left. Commit `333e5b1`. |

## R1. A service names each index twice

Files: `ServiceProperties.indexes`, `IndexVerifier`, `DocumentRepositoryFactory.create`,
`examples/example-service/src/main/resources/application.yml`, `ExampleServiceApplication`

A service lists its indexes in `dataplatform.service.indexes`, and names each one again when
it creates a repository: `factory.create("dp-example-product", ...)`. The factory then checks
that the name is in the list, and `IndexVerifier` checks every listed index on startup. The list
exists so that a misspelt name can't quietly return empty results. But `create` already fails
the startup for an index that doesn't exist: `verifyFields` needs its mapping. Every
repository is a bean, so all of this happens at startup either way.

So the list only adds a second place to keep in step, and an extra startup error ("the service
doesn't own that index") for a mistake the index check catches anyway.

Recommendation: drop `dataplatform.service.indexes`. `IndexVerifier` fetches and checks an
index (existence, tie-breaker, `_dp.refreshedAt`, with the retry for an unreachable
Elasticsearch) the first time a repository is created for it, and keeps the mapping for the
next ones. The index name then appears once in a service's code. Note: this changes the
configuration contract; the README sections "Elasticsearch indexes" and "Searching" describe
the property.

## R2. The rules of each filter type are spread over four places

Files: `QueryFields.Type`, `dataplatform/graphql/common.graphqls`, `SearchArgumentParser`,
`IndexVerifier.exactTypes`

What a field type supports is written in four places:

- **`QueryFields.Type`:** a javadoc line per type that lists its operators ("eq, in, prefix,
  exists").
- **`common.graphqls`:** the filter inputs (`IdFilter`, `FloatFilter`, ...) define the same
  operators for GraphQL.
- **`SearchArgumentParser.parseField`:** it checks them again, one operator at a time:
  `prefix` only for `ID` and `STRING`, ranges only for numbers and dates (inside
  `rangeValue`), `match` only with a text path, and `eq`/`in` only with an exact path.
- **`IndexVerifier.exactTypes`:** it maps each type to the Elasticsearch mapping types it
  works on.

Adding a type, say geo points, means changing all four in step, and nothing checks that they
agree.

Recommendation: let `Type` carry what it supports: its set of operators and its Elasticsearch
mapping types. `parseField` then makes one check (`type.supports(op)`), the javadoc lines go,
and `IndexVerifier` reads the mapping types from the enum. A unit test compares each type's
operators with the fields of its filter input in `common.graphqls`, so the schema can't drift.

## R3. The loader auto-configuration does nine things

Files: `DataPlatformLoaderAutoConfiguration` (283 lines)

The class wires the store, the processor, the schema validator (including reading the
resource), the HTTP loader with its three authentication modes and timeouts, the dead-letter
publisher, the listener, the listener container, the refresh, the gauges and the topology
check. The HTTP part alone, `dataPlatformHttpEntityLoader` and `httpLoader`, is about 70
lines.

The checks that refuse a bad setup are spread over bean methods that also do other things:

- `spring.rabbitmq.listener.simple.retry` and `observation-enabled` are refused in the listener
  configurer.
- Publisher confirms are checked in the dead-letter publisher bean.
- A `source-url` together with a custom `EntityLoader` is refused in the processor bean.

A reader looking for "what does a loader refuse to start with" has to read all of them.

Recommendation:
- Move the HTTP loader and its authentication into an `HttpSourceConfiguration` that the
  auto-configuration imports.
- Gather the setup checks into one bean, for example `LoaderSetupCheck`, that runs first and
  lists every rule.

## R4. The queue message count is read the same way in two classes

Files: `QueueDepthGauges.messageCount`, `BackgroundRefresh.runOnce`

Both call `AmqpAdmin.getQueueInfo`, treat `null` as "the queue does not exist" and throw the
same exception. The fix for S6 introduced this.

Recommendation: one package-private helper, for example `Queues.messageCount(admin, queue)`,
used by both.

## R5. The same settings are passed in different shapes

Files: `ChangeEventMessageListener`, `BackgroundRefresh`, `QueryDepthInstrumentation`,
`QueryCostInstrumentation`

- **`ChangeEventMessageListener`:** its constructor takes `retry`, `system` and `entityType`
  as three separate parameters (seven in all). Every other loader class takes
  `LoaderProperties`.
- **The two instrumentations:** `QueryDepthInstrumentation` takes an `int`, while
  `QueryCostInstrumentation` takes `ServiceProperties`.
- **Outcome names:** the listener names its outcomes as constants (`OUTCOME_RETRIED`, ...),
  while `BackgroundRefresh` writes its own as string literals (`"busy"`, `"queued"`,
  `"nothing_due"`, `"failed"`).
- **Observation setup:** both classes build their observation the same way: a new trace, a
  contextual name, and the system and entity type tags.

Recommendation:
- The listener takes `LoaderProperties`, like the other loader classes.
- Both instrumentations take `ServiceProperties`.
- The refresh outcomes become constants, like the listener's.
- A small `LoaderObservations.start(name, contextualName, properties, registry)` builds both
  observations.

## R6. Unused public API and build dependencies

- **Unused methods:** `DocumentPage.empty(page, size)` is used nowhere. `PageInfo.of(page,
  size, total)` is only used by `DocumentPage.empty` and its own test.
- **Public name helpers:** `QuerySchema.pageType`, `filterInput`, `sortInput` and `sortEnum`
  are public, but only `QuerySchema` uses them.
- **`examples/example-service/build.gradle`:** it declares
  `testImplementation libs.spring.boot.starter.graphql.test`, but the module has no tests.
- **Configuration processor:** the `dataplatform.spring-boot-application` convention adds it
  to every application, but no example application has `@ConfigurationProperties` of its own.

Recommendation: remove them. A service that needs an empty page can build one in one line.

## R7. Stale or inaccurate comments

- **`DocumentRepository`:** its javadoc says "The service creates its indexes at startup".
  Indexes are created outside the application, and the service only checks them.
- **`QuerySchema`:** the generated sort enum's description says results that compare equal
  "are ordered by id". The tie-breaker field is configurable
  (`dataplatform.service.tie-breaker-field`), so the text should use the configured field, or
  not name one.
- **`LoaderProperties`:** the javadoc still opens with a 20-line YAML sample with the default
  values. After S14 the `@param` tags are the property reference, and the example
  `application.yml` shows a working configuration, so the sample is a third copy of the
  defaults. Keep two or three lines that show the required properties.

## R8. The build gets the Spring Boot BOM in three ways

Files: `build-logic/src/main/groovy/*.gradle`, `platform/dataplatform-events/build.gradle`

- **`dataplatform.spring-library`:** it builds the BOM coordinates from the catalog's
  `spring-boot` version.
- **`dataplatform.spring-boot-application`:** it uses `SpringBootPlugin.BOM_COORDINATES`.
- **`dataplatform-events/build.gradle`:** it uses `SpringBootPlugin.BOM_COORDINATES` again,
  only for its test dependencies.

All three conventions also repeat the same test dependencies (the test starter or JUnit and
AssertJ, plus `junit-platform-launcher`).

Recommendation: let `dataplatform.java-conventions` add the BOM for tests and the shared test
dependencies once, from the catalog. The other two conventions then only add what is theirs.

## Considered and left as they are

- **`DocumentRepository` (341 lines):** S9 already split `search` into named steps. What is
  left belongs together: paging, the request, the page and the snapshot handling.
- **`SearchArguments` next to `DocumentQuery`:** two records with the same eight fields. They
  are the client's raw input and the checked query, and services that build their own searches
  need the second.
- **`SourceAuthentication`:** the length comes from Spring Security's OAuth2 client API. The
  comments already explain the one workaround.
- **`HttpJsonEntityLoader` checking `source-url` and the response size again:** it is public
  and can be built by application code, so checking its own arguments is right.
