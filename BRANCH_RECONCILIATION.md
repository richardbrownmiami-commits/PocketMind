# Branch Reconciliation — 2026-12-08

## Purpose

This note records repository branches that contain commits or implementation work not present in both `main` and `mei-mei`. It is an inventory, not a claim that those branch-only implementations have been reviewed, validated, or adopted into the production app.

## Canonical branch comparison

At the time of this review:

- `main`: `a580ad7ca0504bbd812dc5ab156601fac7380572`
- `mei-mei`: `e263636d1e78f40fc997e7c495201f4b818b4f94`
- `mei-mei` contains all commits from `main`: 148 commits ahead, 0 behind.
- `mei-mei` CI Build and test run #379 completed successfully at commit `e263636d`.
- Release workflow run #300 for the same commit failed; a successful build-test workflow does not imply a successful release workflow or physical-device validation.

The intended consolidation target is the current `mei-mei` source merged into `main`. After consolidation, keep only `main` and `mei-mei` as long-lived branches, with both pointing to the same integrated code. This note is preserved in `main` so the branch-only work is documented before branch cleanup.

## Branch-only work not in `main` or `mei-mei`

### `dev` — 26 commits unique relative to `mei-mei`

The branch adds a developer test lab and follow-up conversation work:

- An isolated synthetic Room database named `pocketmind-dev-lab.db`, separate from the live user database.
- A synthetic-data load of 10,000 notifications, SMS, calls, reminders, and alarms (50,000 records total).
- A sequential 12,000-question local-engine test session and JSONL export of actual parser decisions, tool results, answers, and errors.
- Optional export of recent real chat/tool diagnostics with redaction.
- Developer-lab UI/manifest/settings integration and supporting database/test/build changes.
- Additional contextual local-query follow-up handling and regression tests in the conversation engine and chat view model.

The PR associated with this branch is #12, titled “dev”. It is open and targets `main`. Its own description says the 12,000-question batch is not provider-backed and explicitly records unsupported local question types as gaps. It is not considered merged or validated by this consolidation note.

### `feature/question-pipeline` — 25 commits unique relative to `mei-mei`

The branch contains a separate schema-driven question-processing architecture:

- `ConversationState.kt` for multi-turn query state.
- `question/QuestionPipeline.kt` for routing, query specification, time parsing, slot filling, and response assembly.
- `data/DataSchema.kt` for event vocabulary, column roles, status aliases, and SQL allowlists.
- A parameterized event-query/SQL layer over a unified Room events view.
- `data/AppLogExporter.kt` for bounded, redacted diagnostic export.
- A dedicated question-pipeline test suite and JSONL question-bank fixtures.
- Room schema, migration, debug harness, and CI changes.

The PR associated with this branch is #13, titled “Question recognition pipeline, generic event SQL, and honest test harness”. It is open and targets `main`. The PR describes a production question pipeline and a debug-only question harness. This is a substantial alternate implementation and database architecture; it is recorded here but has not been merged into `mei-mei` or accepted as the canonical implementation.

### `foundation` — 7 commits unique relative to `mei-mei`

The branch contains an earlier foundation/build baseline:

- Initial Android Gradle project configuration and version catalog.
- An Android foundation CI workflow.
- Initial manifest, MainActivity, build/proguard configuration, and Gradle properties.
- A minimal `LlmEngine.kt` interface and smoke test.
- Foundation README, TESTING.md, and related setup documentation.

These are historical foundation commits. Their current equivalents should be taken from the canonical `mei-mei` implementation rather than cherry-picked over it.

## Pull-request inventory

- PR #12 (`dev` → `main`): open; branch-only developer test lab and local follow-up work described above.
- PR #13 (`feature/question-pipeline` → `main`): open; branch-only question pipeline and event SQL architecture described above.
- PR #14: closed; validation-only PR for `mei-mei`, not a feature branch to retain.
- PRs #1–#11 are closed historical PRs.

GitHub does not delete pull-request records. If consolidation is finalized, obsolete open PRs #12 and #13 should be closed with a comment pointing to this inventory. Their commits remain represented in GitHub history only while their source refs remain available; deleting a branch removes its active ref, not the historical PR record.

## Consolidation and cleanup status

This file is an inventory only. It does not state that branch deletion, PR closure, or merge has happened.

Before removing any branch, confirm that its unique implementation is intentionally being archived rather than required in the production APK. In particular, the dev test lab and the question-pipeline architecture are not interchangeable with the canonical `mei-mei` implementation.

Target repository layout after the owner-approved cleanup:

- `main`: canonical production source, including the integrated `mei-mei` code and this note.
- `mei-mei`: same integrated source as `main`, retained as the requested working branch.
- No other long-lived branches.

## Validation boundaries

- The successful #379 Build and test workflow validates its configured CI tasks for `mei-mei` at `e263636d`.
- The release workflow #300 failed for that commit and must be investigated before claiming release readiness.
- No physical Android 11 ARMv7a device validation is established by this note.
- No claim is made that the branch-only test harnesses or alternate question pipeline have passed on-device validation.
