# Simplification review, fifth round: 2026-12-17

A fifth pass over the codebase at commit `0a4b74b`, after all findings of the earlier
simplification reviews ([first](REVIEW-2026-12-17-simplification.md),
[second](REVIEW-2026-12-17-simplification-2.md), [third](REVIEW-2026-12-17-simplification-3.md),
[fourth](REVIEW-2026-12-17-simplification-4.md)) were fixed. Same questions: what can be
simpler, and where is the same thing done or named in two ways. This round looked hardest at
what the fourth one read least: the source authentication, the tests and the test helpers.

**How to use this file:** same as the earlier reviews: each finding has an id (W1 to W4) and a
status. When you handle one, update its status (`Open` → `Fixed` / `Won't fix` / `Deferred`)
and add a short note.

## Verdict

Little is left. The main code has no duplication worth removing and no rule that lives in two
places. The one finding with some weight is a test class whose name promises more than it
checks (W1): the rule that decides which `EntityLoader` a loader uses has no test. The rest are
two naming details and copy-paste in the test helpers.

## Status overview

| Id | Severity | Finding | Status | Notes |
|---|---|---|---|---|
| W1 | Low | `LoaderSelectionTest` doesn't test which `EntityLoader` is selected | Fixed | Rewritten with an `ApplicationContextRunner` over `HttpSourceConfiguration`: a `source-url` gives the HTTP loader, an application's `EntityLoader` bean replaces it, and neither stops the startup naming the property. "Not both" stays in `LoaderSetupCheckTest`. |
| W2 | Low | Two constants named `ORIGIN` mean different things | Fixed | `EntityRefresher.ORIGIN` (the metadata key) is `ORIGIN_KEY`; `BackgroundRefresh.ORIGIN` stays the value it records. |
| W3 | Low | The dead-letter queue name is derived from the properties in two classes | Fixed | `LoaderProperties.deadLetterQueueName()`, next to `queueName()` and `indexName()`; `TopologyVerifier` and `QueueDepthGauges` use it. |
| W4 | Nit | Copy-paste and formatting in the test helpers | Fixed | The service's `TestProperties` javadoc gave a loader property as its example; both `TestProperties` javadocs re-wrapped; the loader's `Infrastructure` lines over 120 characters wrapped. |

## W1. `LoaderSelectionTest` doesn't test which `EntityLoader` is selected

Files: `LoaderSelectionTest`, `HttpSourceConfiguration`

The class says it tests "which `EntityLoader` a loader uses: the HTTP loader for a
`source-url` unless the application has its own". Two of its three tests build a loader by
hand, pass it to `dataPlatformChangeEventProcessor`, and assert that the processor isn't null.
Since U2 that method only logs and calls a constructor, so the tests pass whatever the
selection does. The rule itself is `@ConditionalOnMissingBean(EntityLoader.class)` on the HTTP
loader bean, and nothing runs that condition. If it were dropped or changed, an application's
own `EntityLoader` would meet a second loader bean and fail the startup, and no unit test would
notice.

Recommendation: run `HttpSourceConfiguration` in an `ApplicationContextRunner` and check the
three cases: a `source-url` alone, an application's `EntityLoader` bean, and neither. The third
test already does the last one by calling the bean method; the runner covers it the way the
application meets it.

## W2. Two constants named `ORIGIN` mean different things

Files: `EntityRefresher`, `BackgroundRefresh`

`EntityRefresher.ORIGIN` is `"origin"`, the metadata key under which a refresh event records
why it was queued. `BackgroundRefresh.ORIGIN` is `"background-refresh"`, a value for that key.
Both read as "the origin", and `refresher.refresh(ids, ORIGIN)` in `BackgroundRefresh` reads
the same whichever one is meant.

Recommendation: call the key what it is, `ORIGIN_KEY`.

## W3. The dead-letter queue name is derived in two classes

Files: `LoaderProperties`, `TopologyVerifier`, `QueueDepthGauges`

`LoaderProperties` gives the loader's queue (`queueName()`) and index (`indexName()`). The
dead-letter queue is derived where it is needed, as
`Topology.deadLetterQueue(properties.queueName())`, in `TopologyVerifier` and in
`QueueDepthGauges`. A third name of the same kind, built a different way.

Recommendation: add `deadLetterQueueName()` next to the other two. `DeadLetterPublisher` keeps
deriving it from the message's consumer queue, which is what it gets.

## W4. Copy-paste and formatting in the test helpers

- The service starter's `TestProperties` documents its parameter with the example
  `"retry.max-retries", "3"`, a loader property; it was copied from the loader's.
- Both `TestProperties` javadocs have lines broken mid-sentence.
- The loader's integration-test `Infrastructure` has three lines of 134 to 139 characters.

## Considered and left as they are

- **`HttpSourceConfiguration` takes its HTTP client parts as `ObjectProvider`s with fallbacks,
  and checks for missing SSL bundles.** In an application, Spring Boot always provides them,
  so the fallbacks and the check only matter when the configuration runs without Boot's
  auto-configuration (the tests). They keep the configuration usable on its own, at the cost of
  a few lines.
- **`PageInfo.of` guards against a page size of 0**, which the repository never passes. The
  method is public, and the guard is one expression.
- **The two `TestProperties` and the two `Infrastructure` classes** are near copies; unchanged
  since the third review (sharing them needs a test-fixtures module).
- **`Topology.deadLetterQueue(system, entityType)`** is used only by tests, as noted in the
  third review: it is part of the naming contract publishers and the bootstrap follow.
