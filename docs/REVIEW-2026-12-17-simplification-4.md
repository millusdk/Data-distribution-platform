# Simplification review, fourth round: 2026-12-17

A fourth pass over the codebase at commit `9aabee4`, after all findings of
[the first](REVIEW-2026-12-17-simplification.md) (S1 to S14),
[the second](REVIEW-2026-12-17-simplification-2.md) (R1 to R8) and
[the third](REVIEW-2026-12-17-simplification-3.md) (U1 to U4) simplification reviews were
fixed. This round looked for further simplifications, for text that no longer matches the code,
and for places where the same thing is done or named in two ways.

**How to use this file:** same as the earlier reviews: each finding has an id (V1 to V6) and a
status. When you handle one, update its status (`Open` → `Fixed` / `Won't fix` / `Deferred`)
and add a short note.

## Verdict

The code itself has nothing left worth restructuring. The classes are small, each rule lives in
one place, and the extension points are the documented ones. What this round found is almost
all text:

1. **The README's search documentation is split over two sections** (V1). How to add filtering
   to a service sits under "Query limits", and the configuration reference points to the wrong
   section for half of the search properties. The README is what every new team reads first, so
   this is the one finding worth real attention.
2. **A few places still describe the time before indexes became infrastructure** (V2), and one
   Compose comment gives a wrong reason.

V3 to V6 are smaller: other stale lines, two names that break the conventions set in U2, unused
leftovers, and formatting.

## Status overview

| Id | Severity | Finding | Status | Notes |
|---|---|---|---|---|
| V1 | Medium | The README's search documentation is split between "Searching" and "Query limits" | Fixed | The `QueryFields` how-to (steps 1 to 4 and "Errors") moved to a new subsection "Adding search to a service" under "Searching". "Query limits" lists all three limits, the depth limit included. The configuration reference sends each property to the section that explains it. The layout tree lists `dataplatform-opentelemetry`, `infra/` and `docker-compose.observability.yml`. |
| V2 | Low | Text that still says the service owns or creates its index | Fixed | Corrected the ARCHITECTURE heading ("the service owns the index") and the point-in-time paragraph, the `DocumentRepository` javadoc, and the Compose comment on the example loader's dependency (Elasticsearch would not create the index: writes require the alias). |
| V3 | Low | Other text that no longer matches the code | Fixed | The ARCHITECTURE per-system table described the dead-letter queue on the queue's row; "not needed for ordering" now says what it means; the README's RabbitMQ volume note is about a changed `topology.json`, not older loaders; `ExampleLoaderApplication` (one type, not "each type"), `ExampleServiceApplication` (also `ProductPage`), `ElasticsearchRefreshCandidates` (why documents without a refresh time can exist), and the garbled `page`/`after` error message. |
| V4 | Low | Names that break the conventions of U2 | Fixed | The OpenTelemetry module's transport bean is `dataPlatformElasticsearchTransport`. The trace key `messaging.message.id` is `LoaderTags.MESSAGE_ID`, next to the other keys. The example internal system reads `example.system.name` instead of a property in the platform's `dataplatform.*` namespace. |
| V5 | Low | Unused leftovers | Fixed | Removed the catalog entry `spring-boot-autoconfigure` (no module uses it) and `DocumentRepository.index()` (its only caller was a test, which now checks that the repository is created). |
| V6 | Nit | Formatting and small inconsistencies | Fixed | Prose lines re-wrapped and the trailing space removed in the README and ARCHITECTURE; main-code lines over 120 characters wrapped; imports in order in `DataPlatformLoaderAutoConfiguration` and `BackgroundRefresh`; `eq` and `in` described in every filter input of `common.graphqls`; a typo in the `QueryFields` javadoc. |

## V1. The README's search documentation is split over two sections

Files: `README.md`

- **The how-to is under the wrong heading.** "Query limits" starts with the limits, then goes
  on, after "Schema introspection ... is exempt", with "Each entity type exposes only the fields
  it chooses" and the four steps to add filtering and sorting to a service, followed by
  "Errors". None of that is about query limits. A team looking for "how do I make my entity
  searchable" finds it only by reading the limits section to the end. "Adding a new internal
  system" and "What an application can add" both send readers to "Searching" for it.
- **"Besides the depth limit"** opens "Query limits", but the README never introduces the depth
  limit (`max-query-depth`).
- **The configuration reference** sends `max-*`, `min-prefix-length` and `search-timeout` to
  "Query limits". `max-filter-depth`, `max-filter-conditions`, `max-input-length`,
  `min-prefix-length` and `search-timeout` are explained in "Searching" (the "Limits" bullet);
  only `max-query-depth`, `max-root-fields` and `max-query-cost` are in "Query limits".
- **The layout tree** at the top lists three of the four platform modules (no
  `dataplatform-opentelemetry`) and neither `infra/` nor `docker-compose.observability.yml`,
  which the README relies on later.

Recommendation: move the how-to into "Searching" as its own subsection, start "Query limits"
with all three limits, split the configuration reference rows by the section that explains
them, and complete the tree.

## V2. Text that still says the service owns or creates its index

Since R1 and U3, indexes are infrastructure: the hosting provider creates them, and the service
only checks them. These escaped U3:

- **`docs/ARCHITECTURE.md`, decision heading:** "The loader doesn't know the data's structure;
  the service owns the index." The next decision says the opposite ("Indexes are infrastructure,
  created and changed by the hosting provider"). What the paragraph means is that the service
  is the one that depends on the model, so the index definition is written for it.
- **`docs/ARCHITECTURE.md`, snapshots:** "A point-in-time id names the indexes it covers, not the
  one the service owns". It is about the index the repository reads.
- **`DocumentRepository` javadoc:** "Create instances through `DocumentRepositoryFactory`, for
  an index the service owns."
- **`docker-compose.yml`, example loader:** "The index the loader writes to must exist, or
  Elasticsearch would create it unmapped". It wouldn't: the loader writes with `require_alias`,
  so a missing index fails the write, and the event is retried. The dependency is still right,
  as it keeps the first events from going through retries.

Recommendation: correct each of these.

## V3. Other text that no longer matches the code

- **`docs/ARCHITECTURE.md`, per-system table:** the row "Queue per entity type" says the loader
  "publishes its dead letters straight to it; the exchange is used by the queue's own
  dead-lettering". That describes the dead-letter queue and exchange, the next row.
- **`docs/ARCHITECTURE.md`, RabbitMQ topology:** publisher confirms with `mandatory` are "still
  useful for broker outages, but not needed for ordering". The paragraph is about events
  dropped before their queue exists, not about ordering.
- **README, configuration reference:** "If your local RabbitMQ volume has queues from an older
  version of the loader, remove them". Loaders no longer create queues; what can differ is a
  local volume made from an older `topology.json`, which RabbitMQ won't change on import. That
  is the same advice the Elasticsearch section gives for index definitions.
- **`ExampleLoaderApplication` javadoc:** "each type is configured with the URL it is fetched
  from". A loader has one entity type.
- **`ExampleServiceApplication` javadoc:** lists the generated `ProductFilter`, `ProductSort` and
  `ProductSortField`, but not `ProductPage` (added with the generated page type).
- **`ElasticsearchRefreshCandidates` javadoc:** documents without a refresh time were "stored
  before it existed". Every index maps `_dp` now; such documents can still come from a restore
  or a write outside a loader, which is why the query keeps them (see below).
- **`DocumentRepository`, paging error:** "page and after can't be combined: page with after
  pages from the cursor" doesn't read as a sentence.

## V4. Names that break the conventions of U2

- **Bean names:** U2 gave every starter bean the `dataPlatform` prefix. The OpenTelemetry module,
  which both starters bring in, still registers `tracedRestClientTransport`.
- **Trace keys:** `LoaderTags` holds "the names of the tags on the loader's metrics and traces",
  but the message id key (`messaging.message.id`) is a constant in
  `ChangeEventMessageListener`.
- **Property namespace:** the example internal system reads its system name from
  `dataplatform.system`. The `dataplatform.*` namespace belongs to the starters' properties,
  and an internal system isn't a platform application; the example loader already uses
  `example.system.*` for its own settings.

## V5. Unused leftovers

- `gradle/libs.versions.toml` has a `spring-boot-autoconfigure` entry that no build file uses.
- `DocumentRepository.index()` is public, and only one test calls it (to show that the repository
  was created); no code or example does.

## V6. Formatting and small inconsistencies

- README and ARCHITECTURE: a handful of paragraphs with lines broken mid-sentence or far past
  the width of the rest (left over from edits), and one trailing space.
- Main code: five lines over 120 characters (`HttpJsonEntityLoader`,
  `DataPlatformLoaderAutoConfiguration`, `DocumentRepository`, `IndexVerifier`,
  `QueryCostInstrumentation`); the rest of the code keeps to 120.
- Imports out of order in `DataPlatformLoaderAutoConfiguration` (`io.micrometer` before
  `com.example`, `QueueDepthGauges` in the middle) and `BackgroundRefresh` (`Duration` before
  `Clock`). `BackgroundRefresh.start` reads `interval` again for the log line.
- `common.graphqls`: `IdFilter` and `StringFilter` describe `eq` and `in`, `FloatFilter`,
  `IntFilter`, `DateTimeFilter` and `BooleanFilter` don't.
- `QueryFields` javadoc: "fields that are not meant for it" (them).

## Considered and left as they are

- **`ElasticsearchRefreshCandidates` still looks for documents without a refresh time.** Every
  loader write sets it, so the clause looks like migration code. But a document restored from a
  snapshot of an older index, or written by anything other than a loader, would otherwise never
  be refreshed, and the clause costs nothing. Only its javadoc changes (V3).
- **The public `MDC_*` constants of `ChangeEventMessageListener`** are used only in that class.
  They name the MDC keys the README documents for log platforms, so they stay public as the
  reference for them.
- **`Snapshot.open()` and `Snapshot.of(id)`** are only used by tests, but they are how a service
  passes a snapshot to `DocumentQuery.builder()` for a search of its own.
- **`spring-boot-starter-test` and the separate JUnit and AssertJ entries** overlap, as decided
  in R8: the plain Java module gets the latter without Spring.
- **The duplicated test `Infrastructure` classes** of the two starters: unchanged since the third
  review.
