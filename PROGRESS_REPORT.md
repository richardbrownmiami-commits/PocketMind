# PocketMind — Mei Mei Branch Progress Report

Updated: 2026-12-06
Working branch: `mei-mei`
Base: `main` at `a580ad7ca0504bbd812dc5ab156601fac7380572`

## Objective

Make a lightweight, local-first assistant for Android 11 (API 30), targeting ARMv7a 32-bit. Python is intended to become the central language-understanding and orchestration layer. Kotlin remains the Android execution, UI, storage, permission, and safety layer. Configured AI providers are used only when the local engine cannot safely or adequately answer.

## Branch policy

- All work in this phase is isolated on `mei-mei`; `main` is unchanged.
- No existing branches have been merged, renamed, or deleted.
- No branch will be deleted without separate explicit approval.
- Existing code is reviewed before it is modified.

## Repository review completed

- Reviewed the main app's Gradle configuration, manifest, MainActivity, ChatViewModel, local conversation engine, LLM boundary, provider client, tool registry, Room database, and build workflow.
- Reviewed the question-pipeline branch's pipeline, conversation-state, schema, and ChatViewModel implementation.
- Reviewed the dev branch's local engine/settings differences and the foundation branch's prototype entry point.
- `dev` largely tracks the current app implementation; its developer-only activity is not a release feature.
- `feature/question-pipeline` contains reusable query-planning, time parsing, schema, follow-up, and oracle-test work. It must be reconciled with the current Room schema and current ChatViewModel rather than copied wholesale.
- `foundation` is an older prototype and is not a safe merge source.

## Architecture decision

1. Python interprets the user's text, language, context, intent, entities, dates, constraints, and follow-up references.
2. Python returns a typed JSON plan; it never creates SQL, accesses Android APIs, or executes tools.
3. Kotlin validates the plan against an allowlist and executes permitted Room queries, device actions, and provider calls.
4. Local deterministic answers and device data stay on-device and should return without network latency.
5. AI is the fallback for open-ended knowledge, ambiguous requests requiring reasoning, and tasks the local engine cannot answer. AI tool calls still pass through Kotlin's permission and confirmation gates.
6. Room remains the persistent source of truth for chat history, device data, and saved memory.

## Work status

| Area | Status |
|---|---|
| Create isolated `mei-mei` branch | Complete |
| Inspect source files across existing branches | Initial review complete |
| Python orchestration protocol and rule engine | In progress |
| MicroPython runtime embedded for ARMv7a | Not yet integrated |
| Kotlin JNI/runtime adapter and chat routing | Not yet integrated |
| Reconcile question-pipeline features and tests | Pending |
| Preserve Room schema and migrations | Pending |
| API 30 / ARMv7a build and device validation | Pending |

## Important implementation constraint

A Python source file alone does not execute inside Android. The app needs a real embedded interpreter. The selected direction is MicroPython (not full CPython/Chaquopy) to keep the runtime smaller for 32-bit ARM. The interpreter must be built and packaged as an ARMv7a native library, then called through a serialized JNI boundary. Until that native runtime and Kotlin adapter are built and tested, the Python source is not yet the active chat engine.

## Validation gates

- Python rule-engine unit tests and malformed-input tests.
- Kotlin plan validation: reject unknown routes, event types, fields, actions, oversized values, and invalid time bounds.
- Room query execution must remain parameterized and schema-whitelisted.
- Existing chat, provider fallback, privacy redaction, tool confirmation, reminders, alarms, notifications, SMS/call capture, and migrations must continue to pass.
- Build debug and release APKs with `armeabi-v7a`; inspect the APK's native libraries.
- Run API 30 tests, then validate on a real ARMv7 device where available.
- Report compile, automated-test, migration, emulator, and physical-device results separately. A successful compile is not proof of runtime correctness.

## Next implementation sequence

1. Finish the Python intent/plan contract and test it independently.
2. Add and build the pinned MicroPython embed runtime for ARMv7a.
3. Add the Kotlin JNI adapter, plan validator, and local-first chat routing.
4. Port/reconcile the useful question-pipeline functionality and tests.
5. Run the full regression and ABI/API 30 validation before considering integration complete.
