# Simplification review, sixth round: 2026-12-17

A sixth pass over the codebase at commit `d4f6d06`, after all findings of the earlier
simplification reviews ([first](REVIEW-2026-12-17-simplification.md) to
[fifth](REVIEW-2026-12-17-simplification-5.md)) were fixed. Same questions: what can be simpler,
and where is the same thing done in two ways. This round read the tests the earlier rounds hadn't
looked at closely, and the OpenTelemetry module.

**How to use this file:** same as the earlier reviews: each finding has an id (X1 to X3) and a
status. When you handle one, update its status (`Open` → `Fixed` / `Won't fix` / `Deferred`)
and add a short note.

## Verdict

The main code had nothing new: no duplication, no stale text, no name out of line. The
OpenTelemetry module and its tests are small and to the point. All three findings are in the
loader's unit tests: a test class that repeats another, and tests that bind the loader's
properties by hand instead of through the helper that exists for it. That is the point at which
further rounds stop paying off; a later review is better done after the next real change.

## Status overview

| Id | Severity | Finding | Status | Notes |
|---|---|---|---|---|
| X1 | Low | `LoaderRetryConfigurationTest` repeats `LoaderPropertiesTest` | Fixed | Removed. `LoaderPropertiesTest` already checks the retry defaults, binding `base-delay` and `max-delay`, and the invalid values, with validation. |
| X2 | Low | Two tests bind `LoaderProperties` by hand, without validation | Fixed | `BackgroundRefreshTest` and `SequentialListenerTest` use `TestProperties.loader`, like the other loader tests. |
| X3 | Nit | Test placement and imports | Fixed | The `ChangeEvent` defaults test moved from `TopologyTest` to a new `ChangeEventTest`. `BackgroundRefreshTest`'s imports are in the usual order, and it no longer calls `org.mockito.Mockito.doAnswer` by its full name next to the static import; `SequentialListenerTest` and `SearchArgumentParserTest` import the collection classes they name in full. |

## X1. `LoaderRetryConfigurationTest` repeats `LoaderPropertiesTest`

Files: `LoaderRetryConfigurationTest`, `LoaderPropertiesTest`

`LoaderRetryConfigurationTest` sits in the `autoconfigure` package but tests only how
`dataplatform.loader.retry.*` binds: the defaults (5 retries, 1 and 5 minutes) and an explicit
`max-retries`, `base-delay` and `max-delay`. `LoaderPropertiesTest` checks the same defaults
(plus the confirm timeout and the delay of each retry), the binding of `base-delay` and
`max-delay`, and the values that are refused. It binds through `TestProperties`, so with
validation; `LoaderRetryConfigurationTest` uses a bare `Binder`, so it can't see a constraint.

Recommendation: remove it.

## X2. Two tests bind `LoaderProperties` by hand

Files: `BackgroundRefreshTest`, `SequentialListenerTest`, `TestProperties`

`TestProperties` exists so that "tests get the same defaults and the same validation, without
repeating them". `BackgroundRefreshTest` and `SequentialListenerTest` still build a `Binder`
over a map with full property names. That is longer, and it skips validation, so a test could
run with properties the application would refuse.

Recommendation: use `TestProperties.loader`.

## X3. Test placement and imports

- `TopologyTest.appliesDefaults` tests the defaults of `ChangeEvent`, not `Topology`.
- `BackgroundRefreshTest` has a blank line inside its static imports, `io.micrometer` imports
  between two `org.springframework` groups, and calls `org.mockito.Mockito.doAnswer` by its full
  name although `doAnswer` is imported statically.
- `SequentialListenerTest` writes `new java.util.HashMap<>` and `SearchArgumentParserTest`
  `new java.util.LinkedHashMap<>` instead of importing them, unlike the rest of the code.

## Considered and left as they are

- **`DocumentMetadataStampTest` next to `ElasticsearchDocumentStoreTest`.** Both test
  `ElasticsearchDocumentStore`, one the `_dp` stamp and the other how write failures are
  classified. Separate names say what each is about; merging them gains nothing.
- **`ChangeEventObservationTest` next to `ChangeEventMessageListenerTest`.** The same reasoning:
  the observation tests need a meter registry and an observation handler that the others don't.
- **The near copies of `TestProperties` and `Infrastructure` in the two starters**, unchanged
  since the third review.
