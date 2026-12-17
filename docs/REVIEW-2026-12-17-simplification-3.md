# Simplification review, third round: 2026-12-17

A third pass over the codebase at commit `065a48b`, after all findings of
[the first](REVIEW-2026-12-17-simplification.md) (S1 to S14) and
[the second](REVIEW-2026-12-17-simplification-2.md) (R1 to R8) simplification reviews were
fixed. Same question: the platform will have many loaders and services, and it replaces a
system that became unmaintainable because it was too complex to read.

**How to use this file:** same as the earlier reviews: each finding has an id (U1 to U4) and a
status. When you handle one, update its status (`Open` → `Fixed` / `Won't fix` / `Deferred`)
and add a short note.

## Verdict

The code reads well. Most classes do one thing, and the larger ones (`DocumentRepository`,
`SearchArgumentParser`, `QueryCostInstrumentation`) are large because of what they do, not
because of how. This round found fewer and smaller things than the last two. Two are worth
doing before more loaders and services are built on the starters, because they get harder to
change once teams depend on them:

1. **Names are quietly lower-cased in one place and compared as written in another** (U1).
   The forgiving rule makes a loader that dead-letters every event look correctly configured.
2. **Almost every starter bean can be replaced, but only two are documented as extension
   points** (U2). Each undocumented one is still API that a team can come to depend on.

U3 and U4 are text that no longer matches the code or the configuration. One part of U3 is a
runtime error message that sends an operator to the wrong place.

## Status overview

| Id | Severity | Finding | Status | Notes |
|---|---|---|---|---|
| U1 | Medium | `Topology` lower-cases and trims names, but the loader compares the entity type as written | Fixed | `Topology` checks names and no longer converts them, so `Product` or ` product` stops the startup ("Invalid name ..."); tests in `TopologyTest` and `LoaderPropertiesTest`, and the rule is in the README (step 3 of "Adding a new internal system"). Commit `966f5ec`. |
| U2 | Medium | The starters' replaceable beans are a larger API than the documented extension points | Fixed | Only `EntityLoader`, `DocumentValidator` and the two GraphQL instrumentations can still be replaced; the other ten beans are unconditional. `IndexVerifier` is package-private and created by `DocumentRepositoryFactory` (no bean). Every starter bean name starts with `dataPlatform`. New README section "What an application can add" lists the extension points. Commit `966f5ec`. |
| U3 | Low | Comments, docs and one error message still say the service creates its index | Fixed | The missing-index error now says indexes are created outside the applications (hosting provider; locally `elasticsearch-bootstrap`) and asks whether it has been created. Corrected the javadoc of `ElasticsearchDocumentStore`, `DocumentStore`, `DocumentMetadata`, `DataPlatformExceptionResolver` (now lists all four cases), `Filter` and `EntityRefresher`, the "Missing index" and modules-table lines of `ARCHITECTURE.md`, and the example loader's `application.yml`; removed the README's `_dp` migration note. Commit `966f5ec`. |
| U4 | Low | The common GraphQL schema states configurable defaults as facts | Fixed | `common.graphqls` no longer gives the count limit, the snapshot lifetime or the field costs as numbers ("a limit set by the service", "a limited time"); the README keeps the values for service teams. The example service's own schema still says 10,000, which is right for its configuration and is its team's text to keep in step. Commit `966f5ec`. |

## U1. Names are normalized in one place and compared as written in another

Files: `Topology`, `LoaderProperties`, `ChangeEventProcessor`

- **What `Topology` does:** `Topology.name` trims each name and lower-cases it before it
  checks it. So `Topology.exchange("Example")` gives `dp.example.changes`, and `TopologyTest`
  asserts exactly that.
- **What the loader does:** `LoaderProperties` keeps `system` and `entity-type` as written, and
  `ChangeEventProcessor` refuses an event whose `entityType` isn't equal to the configured one.
- **Where they meet:** a loader configured with `entity-type: Product` consumes
  `dp.example.product`. Publishers that send `entityType: "product"` reach that queue, but
  the loader treats every one of their events as unprocessable and dead-letters it. The same
  happens the other way round: a publisher that sends `"Product"` is routed to the queue of a
  loader configured with `product` (the routing key is lower-cased), and the loader then
  dead-letters the event. In both cases the startup looks fine.

Recommendation: reject names that aren't already in the canonical form, instead of normalizing
them. `Topology.name` then only checks the name against `[a-z0-9][a-z0-9_-]*`, and a wrong
configuration stops the startup with the message the check already has. This also removes the
question of which form each caller should use. If mixed case is really wanted, the alternative
is to normalize once in `LoaderProperties` and compare lower-cased in the processor. That keeps
two rules where one is enough, though.

## U2. The replaceable beans are a larger API than the documented extension points

Files: `DataPlatformLoaderAutoConfiguration`, `HttpSourceConfiguration`,
`DataPlatformServiceAutoConfiguration`, `IndexVerifier`, README

- **Replaceable beans:** 14 beans of the two starters are `@ConditionalOnMissingBean`:
  - loader: `DocumentStore`, `ChangeEventProcessor`, `DocumentValidator`,
    `DeadLetterPublisher`, `ChangeEventMessageListener`, `EntityRefresher`,
    `RefreshCandidates` and the HTTP `EntityLoader`;
  - service: `DocumentRepositoryFactory`, `SearchArgumentParser`, `IndexVerifier`,
    `DataPlatformExceptionResolver`, `QueryDepthInstrumentation` and
    `QueryCostInstrumentation`.
- **Documented extension points:** the README describes two of them, an `EntityLoader` bean
  and a `DocumentValidator` bean. It also tells loaders to inject `EntityRefresher`, which
  uses the bean but doesn't replace it.
- **Why this matters:** every replaceable bean is something a team can override. Once one does,
  changing that class's constructor or behaviour breaks their loader or service. With many
  loaders and services, that limits what the platform team can change without noticing. A
  replaced `ChangeEventProcessor` or `ChangeEventMessageListener` would also quietly opt out of
  the retry, dead-letter and observation behaviour the platform promises.
- **A replacement that can't work:** `IndexVerifier` is public and replaceable, but its only
  method, `verify`, is package-private. A replacement from another package can't change what
  it does.
- **Bean names:** they follow two styles: `dataPlatformDocumentStore` and
  `dataPlatformIndexVerifier`, but `changeEventProcessor`, `changeEventMessageListener`,
  `documentRepositoryFactory`, `searchArgumentParser` and `queryDepthInstrumentation`.

Recommendation:
- Keep `@ConditionalOnMissingBean` only where the README offers a replacement (`EntityLoader`,
  `DocumentValidator`), plus the two GraphQL instrumentations, whose condition lets a service
  use graphql-java's own. Make every other bean unconditional.
- Make `IndexVerifier` package-private.
- In the README, list in one place what a loader or service may provide or inject.
- Give every starter bean the `dataPlatform` prefix, so it can't clash with an application's
  own beans.

The classes themselves can stay public: the auto-configurations live in their own
`autoconfigure` packages, so they need the constructors.

## U3. Text that still says the service creates its index

Since R1, indexes are created outside the applications (by the hosting provider; locally by
the `elasticsearch-bootstrap` container), and the service only checks them. These places still
say otherwise, or are stale for another reason:

- **`ElasticsearchDocumentStore`, error message:** for a missing index alias, a loader logs
  "It is created by the service that owns the index; is that service running?". An operator
  who follows that looks in the wrong place. It should point to the index bootstrap, as
  `IndexVerifier`'s message does.
- **`ElasticsearchDocumentStore`, javadoc:** "which the service owning the index creates
  together with its mapping", and "a loader that runs before its service".
- **`DocumentStore` javadoc:** "those belong to the service that reads the index".
- **`DocumentMetadata` javadoc:** "which the service starter maps in every index". The index
  definitions map it, and the service checks it.
- **`examples/example-loader/src/main/resources/application.yml`:** "the index is created by
  example-service".
- **`docs/ARCHITECTURE.md`:**
  - "Missing index" says a loader "that runs before its service never creates an index".
  - The modules table still lists "RabbitMQ topology" for the loader starter. Since S6, the
    loader only checks that its queues exist.
- **`DataPlatformExceptionResolver` javadoc:** it says only an `InvalidQueryException`
  reaches the client with a message of its own, and everything else gets Spring's default
  handling. It also turns search timeouts and storage failures into fixed messages of its own.
- **`Filter` javadoc:** "Services build it from the client's arguments with
  `SearchArgumentParser`". The repository does that now (`search(SearchArguments)`).
- **README, "Background refresh":** "Map `_dp` before deploying loaders of this version" is a
  migration note for indexes created before `_dp` existed. Every index definition now maps
  `_dp`, and `IndexVerifier` refuses an index without it. Remove the note unless such indexes
  exist somewhere.
- **`EntityRefresher` javadoc:** its first line runs past the line length the rest of the code
  keeps.

Recommendation: correct each of these. The error message matters most, because operators
see it.

## U4. The common GraphQL schema states configurable defaults as facts

Files: `common.graphqls`, `ServiceProperties`, `QueryCostInstrumentation`

The descriptions clients read in the schema give numbers that a service can configure:

- **Count limit:** "Searches count exactly up to a limit (10,000 by default)". This is
  `dataplatform.service.count-limit`.
- **Snapshot lifetime:** "A snapshot stays available for a while (1 minute by default)". This
  is `dataplatform.service.snapshot-keep-alive`.
- **Field cost:** "10 when it is fetched by code of its own". This one is fixed by
  `QueryCostInstrumentation.FETCH_COST`, but the schema repeats it.

A service that changes the limit shows its clients the wrong number, and nothing reminds anyone
to change the schema text. "By default" doesn't help a client, who can't see the configuration.

Recommendation: leave the numbers out of the common schema ("up to a limit",
"for a limited time"). The README's configuration reference already documents the defaults for
service teams. If clients need the actual values, generate these descriptions from
`ServiceProperties`, as `QuerySchema` already does for the per-type inputs.

## Considered and left as they are

- **`TestProperties` is the same file in both starters, and both set up the same
  Elasticsearch test container.** That is about 85 duplicated lines of test code. Sharing them
  needs a test-fixtures module or a third project that both depend on, which costs more to
  understand than the copies do. Revisit if a third starter appears.
- **`EntityRefresher` next to `BackgroundRefresh`.** Only the background refresh calls it, but
  the README offers it for refreshes on demand ("inject the loader's `EntityRefresher`"), so it
  is API, not an internal split.
- **`Topology.deadLetterExchange` and `deadLetterQueue(system, entityType)`.** Only tests use
  them, but they are part of the naming contract that publishers and the topology bootstrap
  follow. `RabbitTopologyDefinitionsTest` uses them to check `topology.json`.
- **`HttpJsonEntityLoader` checking its arguments again.** It is public and can be built by
  application code; this was already left as it is in the second review.
- **`SearchArgumentParser` reading `IntFilter` values as `Double`.** Whole numbers above 2^53
  lose precision this way. That is a correctness question, not a simplification, so it is
  noted here rather than as a finding. It only matters for very large integer fields.
