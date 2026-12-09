# PocketMind — Mei Mei Branch Progress Report

Updated: 2026-12-09
Working branch: `mei-mei`
Base: `main` at `a580ad7ca0504bbd812dc5ab156601fac7380572`

## Objective

Make a lightweight, local-first assistant for Android 11 (API 30), targeting ARMv7a 32-bit. The Kotlin task catalog is the first route for known local tasks; the embedded MicroPython planner remains the language-understanding fallback, followed by Kotlin local parsing and a configured AI provider when needed. Kotlin owns Android execution, UI, storage, permissions, SQL validation, and safety.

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

1. Kotlin's deterministic task catalog handles recognized local SQL queries, tools, web tasks, compound requests, and follow-ups first.
2. When the catalog cannot confidently handle a request, the embedded MicroPython planner returns a typed JSON plan; it never creates SQL, accesses Android APIs, or executes tools.
3. Kotlin validates the MicroPython plan against an allowlist and executes permitted Room queries and device actions.
4. Local deterministic answers and captured device data stay on-device and do not enter AI-provider history.
5. A configured AI provider is used for open-ended knowledge or unresolved requests; provider tool calls still pass through Kotlin permission and confirmation gates.
6. Room remains the persistent source of truth for chat history, captured data, decision logs, and saved examples.

## Work status

| Area | Status |
|---|---|
| Create isolated `mei-mei` branch | Complete |
| Inspect source files across existing branches | Initial review complete |
| Python orchestration protocol and rule engine | Integrated; CPython and embedded MicroPython CI checks pass |
| MicroPython runtime embedded for ARMv7a | Integrated; pinned native runtime verified in debug APK |
| Kotlin JNI/runtime adapter and chat routing | Integrated; Kotlin catalog first, MicroPython fallback |
| Reconcile question-pipeline features and tests | Catalog matcher, slots, compound/follow-up routing and tests integrated |
| Preserve Room schema and migrations | Room schema v6; 3→4→5 chain, 4→5, 5→6 and fresh-install tests |
| API 30 / ARMv7a build and device validation | CI debug APK passes; physical Android 11 phone verification remains |

## Important implementation constraint

MicroPython is embedded as the ARMv7a native library and called through the Kotlin JNI boundary. The deterministic Kotlin task catalog runs first for supported local requests; the existing MicroPython planner remains the fallback before Kotlin local parsing and the configured AI provider. CI verifies the embedded runtime and APK packaging. A successful CI build does not replace physical Android 11 device verification.

## Validation gates

- Python rule-engine unit tests and malformed-input tests.
- Kotlin plan validation: reject unknown routes, event types, fields, actions, oversized values, and invalid time bounds.
- Room query execution must remain parameterized and schema-whitelisted.
- Existing chat, provider fallback, privacy redaction, tool confirmation, reminders, alarms, notifications, SMS/call capture, and migrations must continue to pass.
- Build the debug APK only with `armeabi-v7a`; verify the fixed debug signing certificate and native library contents.
- Run API 30 JVM/Robolectric tests and verify the catalog SQL suite in CI.
- Validate on the real Android 11 ARMv7a phone; CI does not perform physical-device verification.
- Report compile, automated-test, migration, and physical-device results separately. A successful compile is not proof of runtime correctness.

## Next implementation sequence

1. Install the latest debug APK on the Android 11 ARMv7a phone and verify the fixed signing/update flow.
2. Grant capture permissions, import SMS/call/notification data, and exercise local catalog queries and tool confirmations.
3. Verify reminders, alarms/timers, follow-ups, Teach me, feedback, and provider fallback on-device.
4. Record device-only failures in this report; do not infer phone verification from CI.


## Progress update — 2026-12-06

### Change: local Python intent engine hardening (v0.2.0)

**Why this change was needed**

- Phrase matching previously used substring checks. This could mistake the letters `hi` inside `this` for a greeting and incorrectly bypass device-data routing.
- Hindi and Punjabi SMS/data phrases were not represented in the event vocabulary, so common requests fell through to AI.
- The request context parameter was accepted but not used for short time-only follow-ups.
- A follow-up must not blindly copy arbitrary fields from caller-provided context into a new plan.

**What changed**

- Replaced substring routing with explicit phrase-boundary checks that avoid regex lookbehind, reducing dependency on regex features that may be absent in MicroPython.
- Added Hindi and Punjabi aliases for common local data categories, actions, and time phrases.
- Added bounded time-only follow-up handling that inherits one canonical event type from the previous query.
- Rebuilt inherited query fields from an allowlist; aggregation, result limit, actor/source lengths, and status are constrained.
- Kept the engine plan-only: no SQL, Android API, database, or network access. Device writes remain confirmation-gated proposals.

**Expected behavior**

- "Show my calls this week" routes to local device-data retrieval, not smalltalk.
- Common Hindi and Punjabi SMS requests produce a local SMS query plan.
- A follow-up such as "today" can refine a prior SMS/call query when a valid prior plan is supplied.
- Open-ended questions still request AI fallback; local greetings and recognized device queries do not.
- Malformed or oversized inputs remain rejected.

**Workspace test-first validation**

- Ran the Python unit suite against the edited script in the workspace Python runtime before committing it.
- Result: **12 tests passed** (including substring-boundary regression, Hindi/Punjabi routing, confirmation gating, follow-up context, context allowlisting, malformed input, and JSON-lines protocol).
- This is desktop/workspace Python validation only. It is **not** proof that the script has run under MicroPython.

**CI status observed before this update**

- The previous `mei-mei` workflow's Python tests and Kotlin compile/unit-test compilation passed.
- The full build job failed during `Assemble debug APK and run JVM unit tests`; the failure details still need to be diagnosed from the uploaded build logs/reports.
- No ARMv7a APK or MicroPython runtime integration is claimed.

### Current implementation status

| Area | Status |
|---|---|
| Python routing and basic multilingual vocabulary | Improved prototype; limited phrase coverage, not general language understanding |
| Python workspace tests | 12/12 passed for v0.2.0 |
| MicroPython-specific execution test | Not yet run |
| Embedded MicroPython native runtime | Not integrated |
| Kotlin JNI bridge and Python chat routing | Not integrated |
| Room query-plan execution and contextual state handoff | Not integrated |
| ARMv7a APK build/device validation | Pending |
| Previous full APK/JVM test workflow | Failed; root cause investigation pending |

### Next work

1. Diagnose the previous full build/JVM test failure before treating the Android baseline as green.
2. Build and run the same Python tests under the pinned MicroPython runtime, then fix any runtime incompatibilities.
3. Inspect the current Android DAO, ChatViewModel, Gradle, NDK, and CI code before implementing the JNI bridge and plan validator.
4. Integrate only after the runtime passes its own tests; then verify local-first routing, AI fallback, Room query allowlists, and confirmation gates on ARMv7a/API 30.


## Build investigation and test fixes — 2026-12-06

### Why the previous APK workflow was red

The GitHub Actions artifact contained both debug and unsigned release APKs, but the workflow correctly marked the build failed because JVM tests failed. Inspection of the XML test reports identified two independent test problems:

1. **Human-style Room count expectations were off by one.** The fixture inserts timestamps at offsets 0 through 180 minutes (inclusive) and 0 through 120 minutes (inclusive). The production time parser includes the exact lower time boundary, so the correct totals are 19 notifications and 9 calls, not 18 and 8. The query implementation was consistent with the inclusive-window contract; the test expectations were corrected.
2. **The version 3-to-4 migration test was outside its test class.** An extra closing brace ended the class before the test method, so JUnit treated the method as an invalid static test. The method was moved inside `PocketMindMigrationRobolectricTest`.

### Changes made

- `app/src/test/java/com/pocketmind/LocalAnswerEngineTest.kt`: corrected the two expected inclusive-window totals.
- `app/src/test/java/com/pocketmind/PocketMindMigrationRobolectricTest.kt`: moved the v3-to-v4 migration test into the Robolectric test class.

### Expected outcome

- All existing Room-backed query tests should agree with inclusive time-range semantics.
- Both database migration tests should be discovered as ordinary JUnit instance tests.
- CI should proceed through debug APK assembly, JVM unit tests, release APK assembly, and APK-entry validation.

### Validation status

- The preceding CI run did compile Kotlin and package debug and release APKs, but its overall build job failed due to the two test issues above.
- The fixes are committed on `mei-mei`; the new CI run is the validation gate.
- The produced APK from the earlier run is not considered a passing build and does not contain MicroPython.
- ARMv7a packaging, MicroPython runtime, JNI, and Python-driven chat routing remain unimplemented. No claim of embedded Python integration is made.

### Next

Wait for the new `mei-mei` CI run. If green, retrieve and inspect the exact APK artifact from that commit. Then proceed with MicroPython port validation and native ARMv7a integration as a separate, test-gated change.


## APK build verification — 2026-12-06

### Successful CI build

- Branch: `mei-mei`
- Source commit built: `25d0ee53cfe90084833a1f7741424aad4d9ee5d6`
- Workflow: [Build and test run 47650512610](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/47650512610)
- Overall workflow: **success**
- Python orchestration tests: passed
- Kotlin compile and Kotlin unit-test compilation: passed
- JVM unit tests: passed
- Debug APK assembly: passed
- Release APK assembly: passed
- APK native-library policy check: passed

### Retrieved APK inspection

- Debug APK extracted from the successful workflow artifact `pocketmind-step1`.
- File: `app-debug.apk`
- Size: 24,551,478 bytes
- SHA-256: `d08091a5b586a9604c40b71812037d75eb218cc61ceecf63f76a053cef6f16d0`
- APK archive inspection found no `lib/*.so` native libraries and no packaged Python script assets.

### Important limitation

This is a successful build of the current Android/Kotlin baseline and the Python prototype test suite. It is **not yet the requested MicroPython-powered APK**: the Python script is not packaged in the APK, there is no embedded MicroPython runtime/JNI bridge, and chat still follows the existing Kotlin local-engine/provider routing. ARMv7a-specific native packaging and on-device Android 11 validation are still pending.

### Next implementation gate

Before claiming the architecture is complete, pin and build the MicroPython embed port for `armeabi-v7a`, test the script under that runtime, package the native library and script, implement a serialized JNI bridge plus strict Kotlin plan validation, and route chat through Python first with existing Kotlin/Room execution and AI fallback. Rebuild and inspect the APK for the expected ARMv7a native library and Python asset.


## Embedded MicroPython integration — implementation commit

### Why

The previous APK contained neither a Python runtime nor the Python engine asset. A `.py` source file cannot execute by itself on Android. Chat also still routed directly through the Kotlin phrase parser, so the selected Python-first architecture was not active.

### What changed

- Pinned the official MicroPython embed port to commit `ecfdd5d6f9be971852003c2049600dc7b3e2a838` (v1.24.1) and added a reproducible source-generation script.
- Added an embed configuration enabling JSON and regular-expression modules required by the orchestration script.
- Added a native C runtime wrapper with a bounded 512 KiB GC heap, captured output, bounded JSON-line requests, and a JNI entry point.
- Added a single-thread Kotlin executor so interpreter calls use one serialized runtime thread.
- Packaged `pocketmind_engine.py` as an APK asset and configured Gradle for `armeabi-v7a` native code only.
- Added strict Kotlin plan validation. Only canonical calls/SMS/notification retrieval plans and supported aggregations can reach existing typed Room query APIs.
- Routed chat through MicroPython first. Kotlin remains responsible for Room/device execution; AI providers remain fallback for open-ended questions and device actions needing parameter extraction. The old Kotlin parser is a resilience fallback if native initialization fails.
- Added MicroPython host-runtime smoke tests and strengthened intent-routing tests. CI now builds the native library and verifies the exact ABI library and Python asset in both APK variants.

### Expected behavior

- Chat is interpreted by embedded MicroPython first; validated plans are executed through Kotlin and existing Room/ToolRegistry APIs.
- Follow-up time phrases reuse canonical Python query context.
- Open-ended questions and incomplete device actions use configured AI fallback; writes remain confirmation-gated.
- APKs should contain `lib/armeabi-v7a/libpocketmind_micropython.so` and `assets/pocketmind_engine.py` only for the target ABI.

### Validation status at commit time

- CPython tests are extended; CI must pass them.
- A host-compiled test harness runs the script inside the pinned MicroPython runtime; CI must pass this before integration is considered validated.
- Kotlin compilation, JVM tests, debug/release builds, and APK archive checks are pending the new workflow.
- No physical ARMv7a Android 11 device is attached; device execution and performance remain a separate validation gate.
- This commit does not claim a successful integrated APK until CI produces and verifies the expected library and asset.


## MicroPython integration CI correction — 2026-12-06

- The first integration workflow reached the existing CPython suite and passed all 15 tests.
- The workflow then stopped before runtime compilation because the new preparation script had been committed without its executable bit. The script is now stored as mode `100755`.
- Review also caught escaping errors in the first CMake and shell-script versions before the native build stage. The CMake variable references and the quoted `MP_CONFIGFILE` argument are corrected, and the MicroPython JSON error path no longer passes CPython-only keyword arguments to `json.dumps`.
- The first run did not compile MicroPython or produce an APK. The next workflow run is the actual runtime/NDK validation gate.


### Embed configuration quoting follow-up

The source-generation script now passes `MP_CONFIGFILE` with a single escaped quote layer to the host source generator. The previous attempt failed before compilation, so no runtime or APK success is claimed.


## MicroPython host compile correction — 2026-12-06

- The preparation script now completes and generates the pinned MicroPython embed source package.
- The host-runtime compile then failed because CMake passed an incorrectly escaped `MP_CONFIGFILE` macro, so `py/mpconfig.h` could not include PocketMind’s port configuration. The compiler consequently reported missing MicroPython integer typedefs; those were secondary errors from the missing config include.
- Corrected the CMake definition to pass one quoted header path. The CPython suite passed 15/15 in the same run; the MicroPython runtime smoke test has not passed yet.


## MicroPython qstr configuration correction — 2026-12-06

- The corrected CMake macro now loads the PocketMind port header, and the host compile proceeds beyond the earlier missing-type errors.
- The next failure showed that MicroPython generated its qstr header using the upstream minimal example configuration, while C compilation used PocketMind extra features. That mismatch omitted qstr constants for enabled builtins.
- The preparation script now copies the exact PocketMind `mpconfigport.h` into the temporary MicroPython embedding example directory before qstr generation. This makes source generation and C compilation use the same feature configuration.
- Code review also caught missing Kotlin imports for the new MicroPython routing types in `ChatViewModel`; those imports are added before the next compile.
- The MicroPython host smoke suite and APK build are still pending.


## MicroPython minimal-module build correction — 2026-12-06

- The host compile confirmed the embed source package was otherwise generated, but the extra-feature ROM level enabled `input()` and caused `modbuiltins.c` to require readline sources that the embed port intentionally does not ship.
- Kept the runtime on MicroPython minimum ROM level and enabled only JSON and regex features required by PocketMind.
- The embed port intentionally packages core sources only, so the preparation script now adds `modjson.c`, `modre.c`, and the upstream `re1.5` support sources through MicroPython’s supported `USER_C_MODULES` mechanism. It also packages those exact upstream sources for the Android and host CMake targets.
- The host runtime compile and smoke test must now confirm that module registration and qstr generation are consistent before proceeding to Kotlin/NDK builds.


## MicroPython regex support-source correction — 2026-12-06

- The reduced MicroPython feature configuration removed the readline dependency, and the host compile advanced to the bundled `re1.5` support library.
- Two upstream `re1.5` C files rely on MicroPython port macros and the C boolean type without including their defining headers directly. The preparation script now adds the required upstream `py/mpconfig.h` and `<stdbool.h>` includes to the temporary copies only; the pinned upstream repository itself remains unchanged.
- The host-runtime smoke suite remains pending. No Android APK has been built from this integration yet.


### Regex support include patch correction

The previous shell edit used a `\n` sequence in a `sed` insert command, which GNU sed treated as literal text rather than two inserted header lines. The preparation script now uses two explicit single-line insert operations so `compilecode.c` receives `<stdbool.h>` and `py/mpconfig.h` correctly. The runtime build remains unvalidated until the next host smoke run passes.


### Regex source packaging correction

The previous run confirmed the two header insertions were present in the temporary user-module copies, but the final embed package was still copying the original upstream `re1.5` C files instead of those patched copies. The preparation script now packages the patched user-module C files and the pinned upstream header together. The next host run will verify the corrected package.


## MicroPython JSON/regex module link correction — 2026-12-06

- The host linker showed that MicroPython `modre.c` already includes the `re1.5` implementation `.c` files directly. Compiling those files a second time caused duplicate symbols; CMake now excludes the included source files from its standalone source list while keeping them available as include inputs.
- The JSON module also depends on MicroPython IO/StringIO types. Enabled the minimal `MICROPY_PY_IO` feature needed by `modjson.c` without enabling the REPL/input/readline feature set.
- The user-module hook now registers only `modjson.c` and `modre.c`; the regex implementation remains included exactly once by upstream `modre.c`.
- Host MicroPython smoke, Kotlin compile and APK packaging remain unverified pending the next run.


## MicroPython filesystem stub correction — 2026-12-06

- The JSON module now compiles and the host link reached MicroPython IO integration, where the embed port correctly had no platform filesystem implementation for `mp_builtin_open_obj`.
- Added a fail-closed `open()` stub to the custom MicroPython HAL source. PocketMind does not expose a filesystem to the Python engine; attempted file access now raises an explicit `OSError` instead of linking to a missing port function.
- The embedded runtime remains offline and filesystem-restricted. The next run must pass the host runtime smoke test before Android compilation begins.


## MicroPython engine-load diagnostics — 2026-12-06

- The host build now compiles and links the MicroPython core plus JSON/regex modules successfully.
- The first execution attempt fails while loading the PocketMind script. The runtime wrapper previously cleared the captured MicroPython exception text during shutdown, hiding the cause. Initialization failure now preserves the captured output after deinitializing the interpreter so the next CI run can identify the exact incompatible import or syntax feature.
- Runtime script execution is still not validated; APK compilation has not started because the host smoke gate correctly stops the pipeline.


## MicroPython syntax diagnostics — 2026-12-06

- The host executable now links successfully with the minimal MicroPython core, JSON/regex modules, and filesystem-safe open stub.
- Loading the existing engine source fails with a MicroPython `SyntaxError: invalid syntax`. The runtime wrapper now preserves the exception output, but the current normal error-reporting mode does not show the source line.
- Enabled MicroPython detailed error reporting for the next host smoke run so the incompatible syntax location can be isolated rather than guessed.
- No APK build is claimed while the actual MicroPython engine script does not load.


## MicroPython Unicode source support — 2026-12-06

- Detailed MicroPython diagnostics still report a parser-level `SyntaxError` while loading the engine source, without a source line.
- The selected minimal ROM profile disables Unicode strings by default. PocketMind embeds Hindi, Punjabi and mixed-script literals directly in its source and must enable MicroPython Unicode support for those literals and normalization boundaries.
- Enabled `MICROPY_PY_BUILTINS_STR_UNICODE` in the shared port configuration so qstr generation and host/Android compilation use the same Unicode-capable profile. The next runtime smoke run will determine whether any further syntax adaptation is needed.
- The interpreter still has not passed its source-load smoke gate; APK assembly remains blocked pending that result.


## MicroPython source parser diagnostic gate — 2026-12-06

The interpreter still rejects the engine script with a generic `SyntaxError` despite enabling Unicode strings and detailed error reporting. Added a pinned v1.24.1 `mpy-cross` compilation of the same script to the preparation step. This separates a source-language incompatibility (which will report a source line) from an embed-runtime import/configuration problem. The `.mpy` output is a build-time diagnostic only; Android continues loading the Python source in the embedded interpreter.


### mpy-cross diagnostic executable path

The pinned MicroPython `mpy-cross` target builds to `mpy-cross/build/mpy-cross`, not the repository root. Corrected the preparation script to invoke the generated binary at its actual output path; the prior diagnostic run stopped before parsing the PocketMind source.


## MicroPython parser isolation harness — 2026-12-06

- The pinned `mpy-cross` compiler successfully compiles the engine source, proving the file is valid for the v1.24.1 compiler in its default configuration.
- The embedded interpreter still reports a generic syntax error when loading the full script under PocketMind’s custom minimal configuration. The host harness now initializes a clean interpreter, tries the whole script, then isolates top-level Python blocks and reports the first failing block with its source line range.
- This is a diagnostic-only host test change; Android runtime behavior is unchanged. The next result should identify the specific configuration-sensitive construct or show whether the issue is only whole-file execution.


## ASCII-safe multilingual MicroPython source — 2026-12-06

- The parser isolation harness narrowed the embedded source-load failure to the first top-level phrase dictionary containing raw Devanagari and Gurmukhi source characters (engine line 13). The pinned `mpy-cross` compiler accepted the same file, but the embedded port lexer rejected the raw UTF-8 source block.
- Converted non-ASCII source characters in the engine and its MicroPython smoke test into `\\uXXXX` string escapes. The interpreter still constructs the original Hindi/Punjabi Unicode strings at runtime; only the source representation is ASCII-safe.
- Kept Unicode string support enabled in the runtime. The next host smoke run verifies that Hindi/Punjabi matching works after the escaped literals are decoded.


## MicroPython Unicode literal compatibility adjustment — 2026-12-06

- The source-block diagnostic continued to fail at the first multilingual dictionary even after converting raw UTF-8 to `\\uXXXX` escapes. This embed profile’s lexer therefore does not accept those Unicode literal forms reliably.
- Replaced multilingual source literals with an ASCII-only `_u()` code-point constructor. It uses MicroPython `chr()` at runtime to create the same Devanagari and Gurmukhi strings; no language aliases are removed or transliterated away.
- Updated the MicroPython smoke cases to use the same constructor. The next host run will validate that the engine source loads and that Hindi/Punjabi queries match inside the actual runtime.


### Remaining escaped-literal conversion

A second review found a few multilingual time-hint and missed-message literals that the first source transformation left as `\\uXXXX` strings. Those remaining literals are now converted to the same `_u(codepoints...)` form, leaving the complete MicroPython engine and smoke test free of Unicode escape syntax as well as raw UTF-8 characters.


### Top-level parser isolation boundary fix

The block-isolation harness incorrectly treated an unindented closing `}`, `]`, or `)` as a new statement boundary, so it reported the first dictionary as a syntax failure even though the block was merely truncated by the diagnostic splitter. Closing delimiters are now retained with their preceding expression. This is a test-harness correction only; no production engine code changed in this commit.


## MicroPython route-parser compatibility correction — 2026-12-06

- The corrected block-isolation harness now identifies the first unsupported construct in `_route`: a nested generator expression used to flatten action phrases, alongside compact one-line conditional returns.
- Replaced the nested generator with explicit list-building loops and expanded the one-line conditionals. Also changed the Unicode helper to use a list comprehension before `join`, reducing reliance on compact generator syntax in the constrained interpreter.
- These changes preserve the same routing decisions and phrase set. The next embedded runtime test checks whether the complete engine now parses and executes.


## MicroPython parser investigation — 2026-12-06

### Change: conservative iteration syntax in the router

**Why:** The actual embedded MicroPython host smoke test failed while compiling the _route function, although the C runtime itself compiled and linked. The error did not include a useful parser location. The router used tuple-unpacking loop targets over dictionary .items() and dictionary .values(); these have been replaced with explicit key iteration and indexed lookup to reduce parser/runtime assumptions in the constrained embedded port.

**Files changed:** app/src/main/python/pocketmind_engine.py.

**Expected behavior:** Routing decisions and phrase sets remain unchanged; the edit only changes how mapping entries are traversed.

**Validation:** Commit pushed to mei-mei; the embedded MicroPython CI smoke test has been triggered by the source change and is the required confirmation. No successful runtime result or APK integration is claimed until that run completes.


### Follow-up: remove dynamic mapping iteration from route dispatch

The first conservative-loop edit did not clear the embedded parser failure. The router dispatch is now explicit for each supported action and event category, avoiding dynamic dictionary iteration entirely while preserving the same category-specific decision order. This is a diagnostic narrowing step as well as a portability simplification. The latest MicroPython runtime CI result is still pending; no pass is claimed yet.


### Latest router validation — 2026-12-06

The explicit router simplification initially exposed a regression in conceptual questions (for example, “What is SMS?” was being treated as a device-data query). The conceptual-marker check and full action phrase groups were restored. The latest CI run confirms the CPython orchestration suite passes again (15 tests); the embedded MicroPython runtime step is still running and remains the release gate. The native host runtime compilation is not itself sufficient evidence that the Python source executes successfully.


### Parser failure remains open — 2026-12-06

A diagnostic experiment temporarily reduced _route to a constant fallback to determine whether the function body caused the parser error. That intentionally broke local routing tests and was immediately reverted; the full routing behavior is restored in the current branch. The earlier embedded test still reports SyntaxError while isolating the _route block, and the exact parser trigger has not yet been established. The current source must not be treated as MicroPython-compatible or APK-integrated. Next debugging action is to improve the host harness so it reports the actual offending token/line rather than repeatedly reporting only the top-level block start.


## MicroPython parser compatibility fix — 2026-12-06

### Root cause identified

Enabling source-line diagnostics exposed the actual parser locations instead of the misleading top-level function start. The router failed on an alias slice expression (`aliases[1:]`). After removing that expression, the parser advanced and exposed conditional expressions in `_plan` as the next incompatible construct. The minimum-ROM embed configuration is stricter than the default `mpy-cross` diagnostic compiler, so a successful default `mpy-cross` compile alone was not sufficient.

### Changes

- The router now passes the complete alias tuple to `_contains`; the canonical plural aliases are included rather than sliced away.
- Replaced conditional expressions in follow-up and device-data plan construction with ordinary `if` blocks.
- Replaced generator-based follow-up lookup with a simple loop.
- Enabled MicroPython source-line metadata in the embedded port and corrected the host diagnostic printer so it reports the exact failing source block.

### Validation

- CPython orchestration tests passed in the latest workflow before the embedded-runtime gate.
- The previous embedded-runtime run confirmed the parser advanced past `_route` and then failed at the first conditional expression in `_plan`.
- The updated engine with those expressions removed is currently undergoing the actual pinned MicroPython host-runtime smoke test. No successful runtime result or APK integration is claimed until that run completes.


## Embedded MicroPython runtime smoke passes — 2026-12-06

### Additional compatibility fixes

- The minimal MicroPython profile rejects or omits several APIs/syntax forms used by the CPython prototype. Removed slice expressions and conditional expressions, replaced generator-based follow-up lookup, and replaced `str.isalnum()` with explicit Unicode-safe codepoint boundary checks.
- Enabled single-precision float support because the plan schema carries numeric confidence scores; linked `libm` for both host and Android targets.
- Removed the engine's dependency on regular-expression behavior for normalization, time-hint extraction, and actor extraction. These are now handled by bounded string parsing, avoiding regex dialect incompatibilities in the embedded `re1.5` module.
- The host diagnostic harness now reports the exact failing source block and source-line locations.

### Validation result

- CPython orchestration tests: passed in the same workflow.
- Pinned MicroPython 1.24.1 host runtime: engine loaded and all MicroPython smoke assertions passed, including English, Hindi, Punjabi, conceptual AI fallback, confirmation-gated action planning, and contextual time follow-up.
- Kotlin compile and unit-test compilation are still running in workflow `47665816825`: https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/47665816825
- This is a host-runtime pass, not yet an ARMv7a APK build or a physical Android 11 device test. Those gates remain open.


## Embedded MicroPython gate passed; Android SDK setup corrected — 2026-12-06

### Verified progress

- The pinned MicroPython 1.24.1 host runtime now executes the full PocketMind engine and its MicroPython test script successfully in CI. The compile job also completed Kotlin compilation and JVM unit-test compilation successfully on commit `35098213acb55a1e4a5cc4600a13064c74be471e`.
- The Android build job then stopped before NDK setup or APK assembly because `android-actions/setup-android@v3` requested the obsolete SDK package `tools`. Google's current SDK repository no longer contains that package; `sdkmanager` reported `Failed to find package 'tools'` and exited with code 1.

### Fix committed

- Replaced the legacy Android setup action with explicit SDK provisioning using the runner's preinstalled command-line tools.
- CI now accepts licenses and installs `platform-tools`, `platforms;android-35`, `build-tools;35.0.0`, pinned NDK `27.2.12479018`, and CMake `3.22.1`. This removes the deleted `tools` package from the installation request.

### Remaining validation

- The new workflow run must confirm SDK installation, ARMv7a native compilation, APK packaging, and APK contents (including `lib/armeabi-v7a/libpocketmind_micropython.so` and `assets/pocketmind_engine.py`).
- No new APK is claimed until those checks complete. No physical ARMv7a Android 11 device test has been performed.


## Android SDK manager path correction — 2026-12-07

### Finding
- The Python engine tests and the actual pinned MicroPython 1.24.1 host-runtime smoke test passed in CI run [47666467632](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/47666467632).
- Kotlin compilation and Kotlin unit-test compilation also passed.
- The Android build job failed before native compilation because the runner did not expose `sdkmanager` on PATH. The previous workflow assumed the executable was directly available.

### Change
- The Android SDK setup now locates `sdkmanager` under `$ANDROID_HOME/cmdline-tools/*/bin/`, prints the resolved path, and invokes that executable directly.
- The step fails with a diagnostic listing if the SDK manager cannot be found. It then installs the same pinned Android platform, build-tools, NDK, and CMake versions.

### Validation still required
- A fresh CI run must confirm SDK installation, ARMv7a native compilation, debug/release APK packaging, and APK contents.
- MicroPython has passed on the host runtime; it is not yet verified inside an APK.
- No physical ARMv7a Android 11 device test has been performed.


## ARMv7a MicroPython APK build verified — 2026-12-07

### CI result
- Branch: `mei-mei`
- Commit: `cfd30f5a558f21eabd161485682322b8710b03a4`
- Workflow: [Build and test run 47845846823](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/47845846823)
- Compile job: **success**. CPython tests, pinned MicroPython 1.24.1 host-runtime smoke tests, Kotlin compilation, and Kotlin test compilation all passed.
- Android build job: **success**. SDK manager discovery, SDK/NDK/CMake installation, debug/release APK assembly, JVM tests, and APK content verification all passed.
- Emulator job: **skipped** (no emulator validation was run).

### Retrieved artifact inspection
- Downloaded the exact `pocketmind-step1` artifact from run 47845846823 and inspected both APK archives directly.
- Debug APK: 24,851,225 bytes; SHA-256 `35895551a0fad6b5afd5f1541a8c0db010b2bb4dd775db3d1ee8fd23c901f653`.
- Unsigned release APK: SHA-256 `8fba5e5661866a3f84daedb8598611a9532d7884b545e2f2f21dbf43485ca076`.
- Both APKs contain `lib/armeabi-v7a/libpocketmind_micropython.so` and `assets/pocketmind_engine.py`.
- The only packaged native library ABI entry is `armeabi-v7a`; the APK contains the expected MicroPython library, not an unrelated native dependency.
- JVM report: 84 tests discovered, 0 failures, 0 errors, 4 skipped.

### What this proves
- The pinned MicroPython engine executes in the host-compiled MicroPython 1.24.1 runtime under the CI smoke suite.
- Android successfully compiles and packages the ARMv7a MicroPython native library and Python intelligence script into both APK variants.
- Kotlin chat routing calls the embedded runtime first, validates its JSON plans, and uses existing Kotlin/Room execution for supported device-data plans.

### Remaining functional and device gates
- The Python action plans currently identify reminder/alarm/timer action IDs and require confirmation, but do not yet carry complete validated title/time/minute slots. Kotlin currently routes these action plans to AI fallback rather than executing them locally. Do not describe local Python-driven reminder/alarm/timer execution as complete.
- No emulator run or physical ARMv7a Android 11 device installation/runtime test has been performed. APK packaging is verified; on-device JNI startup, lifecycle, performance, and Android 11 behavior remain unverified.
- The release APK is unsigned; it is not a store-installable signed release artifact.

### Next engineering step
Inspect and extend the Python action slot schema and Kotlin validator/executor together. Keep action parameters typed and bounded, resolve natural-language times through the existing Kotlin time parser, and require explicit user confirmation before calling the existing reminder/alarm/timer ToolRegistry actions. Add CPython, actual MicroPython host-runtime, and Kotlin tests before rebuilding the APK.


## Python-planned local actions — implementation added, validation pending — 2026-12-07

### Changes on `mei-mei`
- Python now extracts bounded parameters for English reminder, alarm, and timer requests:
  - Reminder: title plus a natural-language `when` expression.
  - Alarm: label plus a natural-language `when` expression.
  - Timer: explicit duration converted to minutes, bounded to 1–10,080.
- Incomplete or out-of-range action requests return AI fallback rather than creating an incomplete action plan.
- Kotlin's MicroPython plan validator now accepts only the three allowlisted action IDs, requires the confirmation flag, checks JSON value types, enforces parameter allowlists and length limits, and creates typed ToolRegistry arguments.
- ChatViewModel now presents the existing confirmation prompt. Only after approval does it call the existing `set_reminder`, `set_alarm`, or `set_timer` ToolRegistry operation with `confirmed=true`. Rejection creates no scheduled item.
- Extended the existing Kotlin `LocalTimeParser` to resolve explicit 12-hour clock expressions such as `7 am`, `7 pm`, and `tomorrow at 7 pm` in the device timezone. A time-only expression chooses the next future occurrence.
- Added CPython action-slot tests, MicroPython host-smoke assertions, Kotlin validator tests, and a ToolRegistry test for future clock-time scheduling.

### Source review
- Inspected the existing Python intent engine, Kotlin plan validator, ChatViewModel confirmation flow, ToolRegistry write tools, scheduler callbacks, and existing LocalTimeParser before changing them.
- Existing Room entities and scheduling callbacks remain the persistence/execution path; no SQL or Android APIs were added to Python.

### Validation status
- Changes are committed on `mei-mei`; current branch HEAD at report time is `62480a57a06715ef738ce0430a690c206ae70844`.
- Automated CPython, actual MicroPython host-runtime, Kotlin compile/JVM tests, and rebuilt APK are **pending**. The GitHub connection has not returned a workflow run for these commits yet.
- No claim is made that the new action flow has passed tests or runs on a physical Android 11 device.
- The explicit clock parser accepts only its supported date/time phrases; unsupported natural-language forms fail safely through ToolRegistry validation and do not create a schedule.

### Next gate
Run the full build workflow and resolve any Python, MicroPython, Kotlin, or Robolectric failures. Then inspect the rebuilt APK and test confirmation/decline plus reminder/alarm/timer execution on API 30 ARMv7a.


### Follow-up CI finding and correction — 2026-12-07
- The first push-triggered run for the action implementation (run 47865340773) passed all 19 CPython tests, but the actual MicroPython 1.24.1 host runtime rejected Python list-slice expressions inside `_extract_action`.
- Replaced those slice expressions with explicit list-building loops to preserve compatibility with the pinned MicroPython runtime. This keeps the planner's slot extraction entirely in Python without adding interpreter features or moving intelligence into Kotlin.
- Correction commit: `0b5f27bc606ea603114b2c349dfbb86218eb6164`.
- The correction's push workflow has not yet appeared in GitHub Actions at the time of this report update. MicroPython, Kotlin, and APK validation remain pending for the corrected commit.


### Second MicroPython compatibility correction — 2026-12-07
- The next CI run (47866504053) confirmed the list-slice syntax issue was fixed, but the restricted MicroPython build also omits the `enumerate` builtin. The new action extractor used it in its word scans.
- Replaced both uses with explicit index-based loops, consistent with the minimal runtime configuration.
- Correction commit: `e2a68899bfa9c90110feecb8b81268742cfe4aac`.
- Awaiting the next host-runtime smoke test and subsequent Kotlin/APK stages.


## Catalog foundation audit and first database corrections — 2026-12-09

### Branch audit findings
- Re-read the current `mei-mei` database, chat-message entity, ChatViewModel, settings screen, chat screen, Gradle configuration, and build workflow before editing.
- The task catalog runtime, asset, catalog router, matcher, slot extractor, fixed-query runner, and catalog UI are still absent. This update does not claim the catalog feature is complete.
- Room was still schema v4, chat rows had no source marker, and there was no app decision log, learned-example table, events view, or raw-query entry point.

### Changes committed
- Bumped Room to schema v5 and added the 4-to-5 migration without destructive migration.
- Added `app_log` with timestamp/route indexes and `task_examples` with task lookup and normalized-example indexes.
- Added the read-query DAO entry point and distinct event source/actor lookups.
- Added the shared `events` SQL view for notifications, SMS, calls, reminders, and alarms. It is created during migration and on fresh database creation/open.
- Added `ChatMessageEntity.source` with a provider default; existing constructor call compatibility is preserved.
- Marked the current on-device ChatViewModel message inserts as local/user rather than provider-originated.

### Validation
- Source-level review completed for the edited database and message entity after each edit.
- CI compilation, Room schema validation, migration tests, and APK build are pending. No passing build or device test is claimed.
- The exact event-view contract still needs comparison against the supplied canonical `events_view.sql` and catalog test fixtures before the catalog query layer is wired.

### Remaining catalog work
- Restore/verify the 32-task catalog asset and its generator/checker inputs from the repository/library.
- Implement the matcher, slot parser, fixed SQL templates and safe parameter binding, answer renderer, router, feedback and task settings UI.
- Add migration/fresh-install tests, catalog oracle/reference reports, and CI catalog gates.
- Remove release/emulator/screenshot jobs per the debug-only validation scope after the catalog CI gate is in place.


## CI correction and debug-only build scope — 2026-12-09

### First catalog-foundation CI failure
- Run [48271142434](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48271142434) passed all 30 CPython tests and the pinned MicroPython host-runtime smoke test.
- Kotlin KSP then rejected the initial catalog DAO shape: it attempted to validate the new `events` view as a compile-time Room table and could not map a suspend Cursor return.
- Corrected the DAO: the raw-query Cursor entry point is synchronous (callers must invoke it off the main thread), and distinct source/actor lookups use Room-verifiable base-table SQL instead of referring to the runtime-created view.
- The migration/fresh-install tests for v4-to-v5 and the events view were added before the failed run. The next CI run is the gate for both compilation and those tests.

### Debug-only workflow correction
- Removed the release workflow file from `mei-mei`.
- Removed release APK assembly/verification/artifact upload, v* tag triggers, emulator job, and screenshot-placeholder upload from the branch build workflow.
- The branch build now validates and uploads only `app-debug.apk` plus test/build reports.
- Android `versionCode` now uses `GITHUB_RUN_NUMBER` in CI, with the existing local fallback retained.

### Validation state
- Latest branch head: `ed5cec361bf2511d7644087d4f2cd80709d4c353`.
- CI run [48272213743](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48272213743) is running. No passing APK is claimed yet.
- A fixed checked-in debug keystore has not been added; CI still uses Gradle's default debug signing until a stable key can be safely installed. Therefore update-install continuity across separate hosted runners is not yet guaranteed.


### Debug APK CI verification — 2026-12-09

- Source commit built: `8d35ab3172d3d0643b53773f13887916749c2d4f`.
- Workflow [48272299475](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48272299475): **success** (compile and build jobs).
- CPython orchestration tests: **30 passed**; pinned MicroPython 1.24.1 host smoke tests: **passed**.
- JVM tests: **118 discovered, 0 failures, 0 errors, 4 skipped**.
- The new v4-to-v5 migration test, fresh-database events-view test, v2-to-v3 migration test, and v3-to-v4 migration test all passed.
- Artifact: `pocketmind-step1`; APK entry: `app/build/outputs/apk/debug/app-debug.apk`; size **24,854,097 bytes**; SHA-256 `b4527f515b13072c76b233798d47ee0c2216a95e86a2029c52df069488cf61c0`.
- APK archive check confirms `lib/armeabi-v7a/libpocketmind_micropython.so` and `assets/pocketmind_engine.py`, with only the intended ARMv7a native library.
- Skipped by explicit `@Ignore`: `ReminderAlarmRobolectricTest.reminderReceiverCompletesRoomRowAndPostsNotification`, `MainActivityComposeRobolectricTest.emptyChatShowsPromptAndSuggestions`, and `MainActivityComposeRobolectricTest.setupNavigationSelectsSaveableDestinationFour`. The fourth skip is the credential-gated `LiveProviderSmokeTest.eachConfiguredProviderCompletesChatAndReturnsAFunctionCall` (provider secrets are absent in ordinary push CI).
- This is a debug APK build and automated host/JVM validation only. No physical Android 11 ARMv7a phone install has been performed.

### Catalog implementation status — updated 2026-12-09

The preceding "not yet implemented" list is historical and is superseded by the catalog implementation section below. The 32-task catalog, generator/checker/SQL inputs, Android asset, Kotlin runtime/router, Room v5 tables/migration/events view, ChatViewModel routing, feedback, settings, activity export, reference corpus, and CI catalog validation are now present on `mei-mei`.

Outstanding items are now limited to:
- Compound SQL requests and persistent task/time/actor follow-ups are implemented; supported follow-up chips are wired to the answer they belong to. Recent changes added unread/missed-call filters and prioritize filter intent over asking for an entity slot.
- Unknown-task "Search web / Ask AI / Teach me" choices are not yet exposed as a dedicated UI; low-confidence requests continue through the existing MicroPython/Kotlin/provider fallback.
- Catalog empty-result diagnostics now distinguish missing SMS/call/notification capture access, no imported records, and a real filter mismatch; new Room/Robolectric tests cover the permission guidance.
- The Room schema is configured to export under `app/schemas` and CI archives it; the generated v5 JSON still needs to be retrieved from a successful CI artifact and committed.
- CI now cache-persists the Android debug keystore at a fixed cache key so subsequent runners can reuse the signing identity. The first successful cache save and a later cache hit still need verification; no signing key is committed to the repository.
- No physical Android 11 ARMv7a phone installation/runtime check has been performed.

## Catalog runtime integration and matcher CI repair — 2026-12-09

### Branch source review and implementation

- Continued from the current `mei-mei` branch, not from pasted snippets. Re-read the current catalog runtime, Room v5 DAO/migration, ChatViewModel, ChatScreen, SettingsViewModel/Screen, ActivityScreen, catalog JSON, Python builder/checker, fresh test corpus, event-view SQL, CI workflow, and the existing Room integration/migration tests.
- The branch now contains the 32-task catalog in `scripts/catalog/task_catalog.json` and the Android asset, a Kotlin matcher/slot extractor/fixed-query runner/answer renderer/router, ChatViewModel routing, local answer source tagging, decision logging, feedback UI, task enable/disable and example import/export settings, and redacted Activity log export.
- Added Room DAO methods for example feedback and bounded audit-log retention, plus a Room test that executes all 24 SQL catalog tasks against the in-memory events view and checks the seeded call/SMS/notification counts.
- CI now validates that the generated Android asset is committed and synchronized, uploads `catalog-report.md`, and carries that report into the debug APK artifact.

### CI failures investigated and corrected

- Run [48280873761](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48280873761) failed in the catalog check because importing `fresh_test.py` executed its standalone diagnostic code and attempted to read a non-existent `slots` result field. Converted it to a side-effect-free test-data module.
- The next check exposed that the committed matcher reference corpus did not contain the exact same test sets as the checker. Rebuilt it to include 96 catalog examples, 6 held-out phrases, 30 fresh phrases, and both 20-item chat/advice sets.
- A subsequent check exposed JSON numeric serialization mismatches for clamped scores. Corrected the committed reference representation to match Python's generated JSON values and added stale-reference line diagnostics.
- The checker reports: 32 tasks (24 SQL, 6 tool, 2 web); all 24 SQL templates and their count queries execute; built-in examples 96/96; held-out 6/6; fresh phrases 29/30; chat/advice false auto-runs 0/40. The one fresh miss is intentionally retained as a non-auto suggestion (score 0.614286), within the required 85% fresh threshold. No input phrase was edited to improve the score.
- The latest correction is commit `759978bb2fecd35933e3e1cb7e435d683b29f8d0`. Workflow [48282907389](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48282907389) is the current validation gate; its result is not yet recorded here.

### Remaining verification and known gaps

- Do not claim catalog completion until the current CI run passes the Python checker, actual MicroPython host smoke, Kotlin/KSP compilation, JVM/Room tests, and ARMv7a debug APK archive check.
- Follow-up/compound catalog requests, persistent catalog conversation state, clickable task follow-up buttons, actionable unknown-task choices, and fully contextual empty-result explanations still need implementation/review.
- The exported Room schema JSON is not yet checked into the repository tree.
- No physical Android 11 ARMv7a phone installation or runtime test has been performed. No APK is claimed from the current catalog commits.

### Kotlin compiler correction — 2026-12-09

- Workflow [48282907389](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48282907389) passed the Python catalog checker (24/24 SQL templates, 96/96 built-in examples, 6/6 held-out, 29/30 fresh, 0/40 chat false auto-runs) and the pinned MicroPython 1.24.1 host smoke test.
- Kotlin compilation then found one type error in the new matcher: the group-weight total indexed a CatalogGroup as though it were an integer. Corrected the aggregation to sum each group's weight directly.
- Fix commit: 976f9e98faa013a7c2c11fb8f239c4453aeb1c14. A new CI run is required before claiming Kotlin compile, Room/KSP, JVM tests, or APK success.

### Matcher sequence return correction — 2026-12-09

- Follow-up workflow [48283503773](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48283503773) confirmed the group-weight type correction, then found a second compile error: TaskMatcher returned a Kotlin Sequence where its declared API requires List. Materialized the sorted, bounded sequence with toList(); this preserves ordering and the requested result limit.
- Fix commit: 41e16227144dad0ddb6a9fce9327fca0e291e0a6. Kotlin/KSP, JVM tests and APK validation remain pending the new run.

### First complete green catalog build — 2026-12-09

- Workflow [48283975219](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48283975219) passed end-to-end at commit 41e16227144dad0ddb6a9fce9327fca0e291e0a6. The same source was revalidated successfully by [48284026568](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48284026568) after the progress-report-only commit.
- Passed: Python engine tests; catalog SQLite checks and reference freshness; pinned MicroPython host runtime smoke; Kotlin/KSP compile; Room and JVM tests; debug APK assembly; ARMv7a native-library and APK asset checks.
- JVM result parsed from the uploaded XML reports: 123 tests, 119 passed, 0 failures, 0 errors, 4 skipped.
- Three existing @Ignore tests remain explicitly documented for Android 11 hardware verification: MainActivityComposeRobolectricTest.emptyChatShowsPromptAndSuggestions; MainActivityComposeRobolectricTest.setupNavigationSelectsSaveableDestinationFour; ReminderAlarmRobolectricTest.reminderReceiverCompletesRoomRowAndPostsNotification. LiveProviderSmokeTest was skipped because repository provider secrets are not configured in ordinary CI; it is only run manually.
- Catalog report: 32 tasks (24 SQL, 6 tool, 2 web); 24/24 SQL templates and count queries execute; 96/96 built-in examples; 6/6 held-out; 29/30 fresh data/tool; 0/40 chat/advice false auto-runs; committed reference current. The one fresh phrase remains an ask/suggestion at 0.614286 and is within the required 85% threshold.
- Debug APK artifact: `pocketmind-step1`; APK path inside artifact: `app/build/outputs/apk/debug/app-debug.apk`. Artifact: https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48283975219/artifacts/16271929563
- No emulator run and no physical Android 11 ARMv7a phone installation have been performed.


### Continued code audit and fixes — 2026-12-09

- Re-read the current branch code for `ChatViewModel.kt`, `ChatScreen.kt`, `CatalogCore.kt`, `CoreTools.kt`, `PocketMindDatabase.kt`, catalog tests, Room migration tests, Settings screens/view model, Activity export, Gradle, CI workflow, the runtime catalog asset, and the canonical event-view SQL. No unrelated branch was changed.
- Extended `LocalTimeParser` to resolve `last year` to the previous calendar-year interval and added a fixed-clock regression test.
- Added tappable app/contact candidates when a catalog query cannot resolve an ACTOR or SOURCE slot. Selecting a candidate reruns the same catalog task with the corrected entity.
- Configured Room KSP schema output to `app/schemas`; CI now archives the generated schema and includes it with the debug APK/report artifact so the exact generated v5 schema can be checked in rather than hand-authored.
- Commits: `1b76db2476121fb55ccbf9b4307ca868ec04d49d`, `20196c898a49678a6d594248219029aeb997ffea`, `a64dab9f3d9558f0a4ec06df73014b31e6421e8d`, `ff01d317d53165289822f5647da368b8872aa93f`, `39a3448540c3a358021674c89ce069120e3aa871`, `aceb084f2f65b3869d886d525604b2907b18bc1e`.
- CI for the time parsing, selectable entity candidates, and schema-export changes has been triggered. Do not treat those latest commits as verified until their runs finish.


### Continued catalog behavior and audit fixes — 2026-12-09

- Reviewed the new tool argument parser, confirmation gate, persisted follow-up resolver, compound splitter, ChatViewModel routing, and the associated matcher/Room tests on the current branch.
- Follow-up resolver now prioritizes filter actions before treating short replies as missing actor/app names. It preserves the prior actor and time filter for "only missed", supports "only unread", "per app", "total talk time", "count only", "show them", and "only today", and has regression coverage for missing-slot cases.
- Follow-up chips are bound to the exact answer/message they were rendered under rather than whichever task happened to be the most recent in shared preferences. Clearing chat also clears the persisted catalog follow-up context.
- Catalog SQL/router failures now create a redacted `app_log` error record. Completed catalog web lookups are logged as `answerSource=web`; the earlier generic fallback log is no longer emitted as a duplicate for successful tool/web routes.
- Additional commits: `63a10ca178d469f1c05a7ef93e0043f6b8072375`, `a2fd6dae71860b365d7b0d3ea442d34fead1f0ea`, `2a8039fd483029c591450f23409a78a37c575851`, `a655f9fa0aa7f191dd71d3e7d062e1729a29d770`, `cdbd448e405800d5be4133a30c25b880addb952e`.
- Validation for the latest changes is still running in [workflow 48288791815](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48288791815); no green result is claimed for these latest commits yet.

## Catalog tool and follow-up completion pass — 2026-12-09

- Catalog tool tasks now execute through the existing ToolRegistry. The parser is a plain Kotlin component, arguments are bounded to tool schemas, and LOCAL_WRITE tools always use the existing explicit confirmation UI.
- Added JVM regression coverage for calculator normalization/percent, timer seconds, reminder title/weekday extraction, alarm AM/PM and tomorrow handling, memory save/recall, and missing required details.
- Extended LocalTimeParser to accept future delays in hours for reminders.
- Persistent follow-up context is wired through SharedPreferences. Supported follow-ups include relative time replacement, changing the actor/source, missed-call and unread filters, per-app grouping, talk-time totals, and count/list toggles.
- Compound SQL requests route each recognized clause and inherit a shared time window; subqueries are separately logged. Regression tests cover the supplied notification-plus-missed-call phrase.
- Chat answer cards expose catalog task follow-up chips and tappable ACTOR/SOURCE candidates. Selecting a candidate reruns the same task with the resolved entity.
- CI now verifies that `assets/task_catalog.json` is packaged in the ARMv7a debug APK. Router/SQL failures are written to the redacted app decision log.
- Latest source changes are committed on `mei-mei`; current CI remains the verification gate. The dedicated low-confidence unknown-task UI, contextual SQL empty-result explanations, committed Room v5 schema JSON, stable debug signing, and physical phone validation remain outstanding.

### CI regression diagnosis and correction — 2026-12-09

- Workflow [48288016933](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48288016933) reached JVM tests and exposed an alarm argument normalization mismatch: the parser returned `at 6:30 am` rather than `6:30 am`, while the date-qualified form must remain `tomorrow at 6:30 am`. Updated `CatalogToolArguments` to parse optional day and clock separately and compose the canonical value. Fix: `b3448ff34182d4e1b1e6485a148dcfec06e9c26a`.
- Workflows [48288674143](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48288674143), [48288791815](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48288791815), and [48289112502](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48289112502) caught a Kotlin scope error after fallback decision logging was moved outside the catalog-routing block. Moved that log call back inside the routing scope. Fix: `41ff89ea519eac579bf128a74384b429383428f7`.
- Workflow [48289219310](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48289219310) is validating the corrected branch head. Its result is pending; no green claim is made yet.

### Empty-result diagnostics and build continuity — 2026-12-09

- Added `CatalogEmptyResultDiagnoser` to the SQL router. It checks notification-listener state, SMS/call permissions, and whether the corresponding local data store has any rows. Answers now give the relevant Setup/Inbox fix for missing access or import, and distinguish a real filter mismatch when records exist.
- Added Robolectric coverage for missing SMS, call-log, and notification access. Audit-log exception text is now redacted through the same privacy path as the question and slot values.
- CI now restores/caches `~/.android/debug.keystore` under the fixed key `pocketmind-debug-signing-v1`; this is intended to preserve debug APK update compatibility between runners without committing a keystore. Verify the first successful save and a subsequent cache hit before relying on it.
- The validation workflow for these changes is still in progress. Do not treat compilation/tests/APK as green until the latest head run completes.


### Device-aware empty-result diagnostics and signing continuity — 2026-12-09

- Added `CatalogEmptyResultDiagnoser` for the SMS, call-history, and notification domains. If other rows exist, the answer explains that the requested filter had no matches; if the domain is empty, it checks the relevant runtime permission/import state and gives the matching Setup/Inbox fix.
- Wired the diagnoser into `CatalogRouter` and added Robolectric coverage for missing SMS, call-log, and notification access.
- Redacted catalog exception details before storing them in `app_log.error`.
- CI now restores/caches `~/.android/debug.keystore` with stable key `pocketmind-debug-signing-v1`, so later hosted builds can retain the same debug signing identity. It is not a committed keystore file; the cache must first be populated successfully.
- Commits: `760d9a5a4538dc3a546701fe0dfebe384af3dd6d`, `ba6d7557a6cb97d75fb5afd63b556a0e5c948072`, `2e708e6b0d02a64127c363dc42224bbaf31a39a5`, `669a5a89fac51ab6986aa98b297a4f3d60c570b5`, `bc18b6a73071b975a3bfc4d7dc60888e476fb804`.
- Workflow [48289846817](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48289846817) is the current validation run; it has not yet completed.

### Room view declaration and migration hardening — 2026-12-09

- Declared the canonical `events` SQL as a Room `@DatabaseView`, with typed columns matching the catalog event contract. The existing create/open callback remains as an idempotent safety path.
- Because adding a Room view changes the generated schema identity hash, kept the already established v4→v5 catalog migration intact and added an additive v5→v6 migration. The database is now schema version 6; the new migration recreates the view without deleting data. Added a v5→v6 preservation test.
- CI had exposed two additional runtime-test issues: the `Only missed` chip text was not accepted by the follow-up resolver, and substring matching treated the `on ` inside the word `notification` as a source prefix. The resolver now accepts the button label; actor/app extraction now requires a true word-boundary prefix.
- Made capture-permission tests deterministic by explicitly denying SMS and call-log permissions in Robolectric.
- Commits: `bbf595c478ac19a12c7c0e2660f1c4589cc078a5`, `5c058849036bb5bdb3989f543912a6e58b50c29f`, `ed1cfdabaf4ba806cfbaa0f10de27746c9664aaf`, `8377aac676e250e8ab0978514ccbb6f500bd677f`, `f3aabbefc73cffc1cc85ffd84bdef713959f9828`.
- The latest validation run is [48291950449](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48291950449). Its result is pending; the generated schema v6 JSON still needs to be captured from the successful run and committed under `app/schemas/com.pocketmind.data.PocketMindDatabase/6.json`.

### Permission-test compile correction — 2026-12-09

- Workflow [48291587825](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48291587825) caught that the pinned Robolectric version does not expose `Shadows.shadowOf(application).denyPermissions`. Replaced that test-only call with a small `ContextWrapper` that deterministically returns `PERMISSION_DENIED` for the permission checks. No production permission behavior was changed.
- Fix commit: `93f7fec8dc6128fe54f8ec465cf92836d3c8387c`. The current validation run is [48292186748](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48292186748); result pending.

### ARMv7 MicroPython JSON transport hardening — 2026-12-09

- Rechecked the MicroPython JNI boundary and found that Kotlin was passing raw Unicode JSON into `GetStringUTFChars`, despite the branch requirement that the native request be ASCII-safe.
- Kotlin now escapes every non-ASCII UTF-16 code unit as a JSON `\\uXXXX` escape before `nativePlan`; supplementary characters become a valid surrogate-pair escape sequence.
- The embedded Python line protocol now guarantees ASCII-only JSON output, including error responses, before JNI returns through `NewStringUTF`.
- Added JVM coverage for Devanagari and supplementary Unicode escaping and Python coverage for ASCII-only output from a Unicode request.
- Commits: `d40661be92ec2183ec3da906b18d2818d7572841`, `f33006b407c2214dac9497c41590c36fb9dda2c5`, `ef779db2d319cf092111e2359d99a91be0012759`, `4877241ab46fc855c21d2f9e0cd67cab9b7ac474`, `d71a8c6605713786337048598ff9f246b063d45d`.
- CI run [48293002116](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48293002116) passed for code commit `d71a8c6605713786337048598ff9f246b063d45d`: compile, debug APK assembly, JVM unit tests, ARMv7a native-library verification, and Python asset verification all succeeded. The generated Room v6 schema was committed as `6a47a28871525a5bb0eaf8acaa06b8369f9f78af` at `app/schemas/com.pocketmind.data.PocketMindDatabase/6.json`.

### Validation results and follow-up corrections — 2026-12-09

- The passing catalog report from run `48292256090` was a historical baseline at 29/30 fresh cases. The remaining case was later traced to an incorrect `how many` negative cue on `sms_by_person`, even though that task has a sender-filtered `count_sql`; the task metadata was corrected without changing the test sentence.
- The successful debug build artifact from run `48293002116` is `pocketmind-step1`. Its test XML totals 137 tests, 0 failures, 0 errors, and 4 skipped. Three skips are existing `@Ignore` cases: `ReminderAlarmRobolectricTest.reminderReceiverCompletesRoomRowAndPostsNotification`, `MainActivityComposeRobolectricTest.emptyChatShowsPromptAndSuggestions`, and `MainActivityComposeRobolectricTest.setupNavigationSelectsSaveableDestinationFour`. `LiveProviderSmokeTest.eachConfiguredProviderCompletesChatAndReturnsAFunctionCall` is assumption-skipped because provider secrets are absent in ordinary push CI.
- The first Unicode-transport test run exposed an incorrectly escaped expected literal in the test; corrected the expected representation. The latest successful build above includes the corrected test.
- The catalog reference JSON generated by a later workflow initially differed only because Python serialized integer zero as `0` in the committed file while the checker emits float `0.0`. Updated the committed reference rows in `907d7822aef5bd1bc2695c74abcadc6d01c8f1cf`. A concurrent `DataSync.kt` catch-chain syntax error was corrected in `1986a963b67c5b9eb543aa99c5dd1c16299ec0cb` after inspecting the exact source and compiler output.
- Current branch head at the time of this update is `1986a963b67c5b9eb543aa99c5dd1c16299ec0cb`; validation run [48294374949](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48294374949) is still running. Do not mark that latest head green until it finishes.

### Green Android 11 / ARMv7a debug build and generated schema — 2026-12-09

- Workflow [48293061047](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48293061047) passed after the Room v6 schema, permission diagnostics, and ASCII-only MicroPython JSON transport changes: compile, KSP, Python/MicroPython validation, JVM/Room tests, debug APK assembly, and ARMv7a packaging all passed.
- Test XML: 137 tests, 133 passed, 0 failures, 0 errors, 4 skipped. Three are the documented @Ignore hardware/Robolectric tests; the fourth is the live-provider credential assumption in ordinary CI.
- The catalog report remains: 32 tasks (24 SQL, 6 tool, 2 web); 24/24 SQL templates and count queries execute; 96/96 built-in examples; 6/6 held-out; 29/30 fresh; 0/40 chat/advice false auto-runs; reference corpus current.
- The exact generated Room v6 schema is now committed at `app/schemas/com.pocketmind.data.PocketMindDatabase/6.json` (identity hash `c9bfb299f5f1fe18306d2f85f460201f`). CI commits regenerated schema only when the current `mei-mei` SHA is still the workflow SHA.
- APK artifact from the green baseline: `pocketmind-step1`, run [48293061047](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48293061047), artifact ID `16279748263`. This baseline predates the later coroutine-cancellation propagation fixes.
- Later cancellation fixes are under validation in [48293833054](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48293833054); do not use the baseline APK as the final artifact until a green run includes those commits.

### Cancellation propagation and catalog source/asset parity — 2026-12-09

- Propagated coroutine cancellation through `ToolRegistry.execute`, web provider fallback, SMS/call import, and Inbox manual import instead of converting cancellation into an ordinary failure.
- CI found a duplicated closing brace in the new DataSync cancellation catch chain; corrected it in `1986a963b67c5b9eb543aa99c5dd1c16299ec0cb`.
- Catalog validation then caught a stale Android runtime asset after source catalog count-query updates. Synced `app/src/main/assets/task_catalog.json` to the canonical source, added an explicit builder check that every SQL task has `count_sql`, and made the checker report/execute all 24 count queries.
- Commits: `246b19af97a329345d56ece29d450acedf9e16af`, `9c1fee10d3da2f14bf84c43c1131fd4d6ac49e5b`, `b8e307e717148048a9af82fb925aff27363669ee`, `1e5d19445e3bafb3e13f0ed88d544b4be4ca7934`, `9de5b1cabc2894966f42c66bca8654f701e84669`, `95c6856c4645deda0be366013af20580d874414f`, `ccda90046adf161da76d86b4a6169e6eb78ce599`.
- Current validation is [48294505149](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48294505149); status pending.

### Tool-log privacy hardening — 2026-12-09

- Local tool activity records now store argument key names only and bounded result metadata, not raw memory values, SMS/call/notification bodies, web-fetch content, or search-query values. The on-device tools still return their normal result to the caller; only the audit copy is reduced.
- Added a regression test proving a recalled private memory value and its key are absent from stored tool logs.
- The previous four cancellation-propagation commits remain in validation; the latest run is [48294900161](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48294900161), pending.
- Tool-log privacy commits: `0ba7ac8c585773c80a4d77f861801276fbc97a40`, `6defc8cde446cda757412978ba52c7f65b5918df`, `d5d0ba06ea250cb7b76b1a5895ed7a626ea3d341`.

### Runtime catalog schema enforcement — 2026-12-09

- Kotlin `TaskCatalog.fromJson` now enforces the full 32-task shape (24 SQL, 6 tool, 2 web), exactly three examples per task, a non-empty tool name for every tool task, a non-empty fixed SQL and count SQL for every SQL task, and the required 0.80/0.50 thresholds.
- Added regression tests proving missing count SQL and missing tool names are rejected at runtime, in addition to the Python builder/SQLite checker gates.
- Commits: `a1c20c6e1319886404724d6bec99bc1718ceccad`, `8fb400a3c9f0144bb3b94854d64934df95f15d9d`. CI validation pending.

### Sender-filtered counts, complete SQL count coverage, and audit-log privacy — 2026-12-09

- Fixed the fresh matcher miss for `how many messages came from mom yesterday`: `sms_by_person` already has a sender-filtered `count_sql`, so count intent must not be a negative cue for that task. The input phrase was not changed. The updated catalog checker measured 30/30 fresh cases, 96/96 built-in examples, 6/6 held-out, and 0/40 chat/advice false auto-runs.
- Added `count_sql` to all 13 SQL tasks that previously lacked it. Every one of the 24 SQL tasks now has both a main query and an exact count query. `build_catalog.py` rejects SQL tasks without count queries; the Kotlin catalog test asserts 24/24; `catalog_check.py` executes and reports 24 main + 24 count templates.
- Refreshed `catalog_reference.jsonl` after the matcher metadata correction and fixed serialization parity with Python for unknown-task scores (`0.0`). The intermediate CI failures were caused by stale source/asset parity and reference serialization; both were corrected before the current validation.
- Simplified DataSync provider exception handling while explicitly rethrowing `CancellationException`; this avoids the parser/KSP errors seen during the earlier catch-chain edits. Current implementation commit: `d1da6706d51ad4f0e889a81ff3e2a06b93610c60`.
- Tool-log privacy now stores argument key names and bounded result metadata only; raw argument values and returned message/memory/web content are not persisted in the audit log. Regression tests cover private memory values.
- The latest branch-head CI run has now passed; see the final validation entry below.

### Fixed debug signing identity — 2026-12-09

- Added the fixed debug keystore at `signing/pocketmind-debug.jks.b64`; debug builds now use alias `androiddebugkey` and the checked-in debug-only key. The workflow decodes it before assembly and verifies the APK certificate SHA-256 fingerprint `ed2b6ab9800876e3ec693a44928c19c41bebd9beda28d4aab09d671860d3c79f`.
- Removed the runner-generated debug-keystore cache. `versionCode` remains `GITHUB_RUN_NUMBER`, so after the one-time signature transition, subsequent debug APKs install as updates.
- Because existing installs were signed with the old Android-generated debug key, uninstall PocketMind once before installing the first APK signed with this fixed key. Later updates should install without uninstalling.
- Fixed-key implementation commit: `d8fc50070f1f37fe533293ea5f400edbe3869236`. The current-head build verified the fixed signing certificate and produced the installable debug APK.

### Entity-slot scoring correction — 2026-12-09

- Corrected matcher semantics so a time cue cannot satisfy an ACTOR/SOURCE/TEXT keyword group. Slot-marked groups now receive weight only when their corresponding entity slot is present; required entity slots remain penalized when unresolved.
- Mirrored the same scoring rule in `catalog_check.py`; added Kotlin regression coverage for calls without/from a person and notifications without/from an app.
- Refreshed the 172-row reference corpus for the new scoring behavior. The first validation of the refreshed matcher reported 30/30 fresh cases and 0 SQL failures; its reference check only failed on Python's `0.0` serialization for unknown cases, which has now been corrected in the committed JSONL.
- Matcher/checker/test commits: `fa707e348dbd8b5300d2d94d49abd5bb35ce0f4f`, `bc926deb6a17d9edd026d9bfea51898b5285a52a`, `2e855212b91559752370ae96117e2565a0e7782b`, `5705b919f19267be2239d70201fd0193cbc31f71`, `c6f2ab17b6b02e4d8d743db42786dbc40504a3ec`.
- Current-head validation: [48295900197](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48295900197), pending.

### Entity-specific slot-group scoring — 2026-12-09

- Found a matcher correctness gap during the final code audit: any resolved slot (for example TIME) could previously satisfy a slot keyword group intended for ACTOR or SOURCE. Kotlin and Python now associate each slot group with the task's required ACTOR/SOURCE/TEXT slot and only count that group when the corresponding entity cue resolves.
- Added tests for calls/notifications with a time filter but no actor/app, and with the corresponding actor/app. The 172-line reference corpus was regenerated; existing reference decisions and score bands remained unchanged, while the new targeted assertions cover the formerly untested case.
- Runtime catalog validation now rejects missing SQL count queries or missing tool names; all 24 SQL tasks are required to have a count query.
- Additional commits: `fa707e348dbd8b5300d2d94d49abd5bb35ce0f4f`, `bc926deb6a17d9edd026d9bfea51898b5285a52a`, `2e855212b91559752370ae96117e2565a0e7782b`, `fef8c62dde47cb6276176d23386f9fa0de2b0e51`.
- Latest CI after the slot-scoring and tool-log changes is pending; no green claim is made for the latest head yet.

### Runtime/test catalog parity and private-log test updates — 2026-12-09

- A debug test run exposed that `app/src/test/resources/task_catalog.json` was an older 32-task fixture without strict count-query metadata. Synced it from the canonical `scripts/catalog/task_catalog.json`; `build_catalog.py` now regenerates both the runtime asset and test fixture, and CI fails if either generated file is stale.
- Updated LocalAnswerEngine tests to assert that audit metadata contains only argument key names (`limit`, `app`, `unread`, `q`) rather than expecting raw values. The actual tool result still receives the full arguments and returns its normal answer.
- Relevant commits: `69850876f9b20bb828c6c14533432c3e795f6aac`, `23480e29b30873c8b9767352321269ce0811b449`, `43feafb5e94f1b082a7d5d63f31551607c9e9bb0`, `09effbf9017651ff48b662fe11d87355c22a2945`.
- Latest validation run [48296752408](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48296752408) is pending; await the JVM test/APK job before declaring the current head complete.

### Branch-head validation passed — 2026-12-09

- Validated branch `mei-mei` at commit `7b15b3bdb9665c8247b4169a27cfa0ef1abb3639`. GitHub Actions run [48298446487](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48298446487) completed successfully: catalog/Python checks, MicroPython host and embedded-runtime checks, Kotlin compile, debug APK assembly, JVM unit tests, ARMv7a APK verification, fixed debug certificate verification, and artifact upload all passed.
- The catalog report for this run: 32 tasks (24 SQL, 6 tools, 2 web); 24/24 count queries; 48/48 SQL templates executed with zero errors; 96/96 built-in examples; 6/6 held-out examples; 30/30 fresh cases; 0/40 chat/advice false auto-runs; reference file current; no per-task, SQL, or reference failures.
- Debug APK artifact: `pocketmind-step1` (contains `app/build/outputs/apk/debug/app-debug.apk`). Download from the successful run's Artifacts section: https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48298446487
- Current JVM suite passed. The source tree has three explicitly ignored Robolectric tests, each annotated with its required device-verification reason:
  - `MainActivityComposeRobolectricTest.emptyChatShowsPromptAndSuggestions` — verify setup Continue on Android 11.
  - `MainActivityComposeRobolectricTest.setupNavigationSelectsSaveableDestinationFour` — verify Settings-to-Setup navigation on device.
  - `ReminderAlarmRobolectricTest.reminderReceiverCompletesRoomRowAndPostsNotification` — verify reminder delivery on Android 11 hardware.
- No emulator or physical-phone verification was performed by CI. For first install using the fixed debug signing identity, uninstall the previous PocketMind build once; then install `app-debug.apk`. For later updates, install the newer APK directly. Grant the requested capture permissions, open Inbox and tap Import now, then test calls/messages/notifications and reminders on the Android 11 ARMv7a phone.
- The single failed slot-group assertion from earlier intermediate runs was fixed by making slot-marked groups depend only on their corresponding ACTOR/SOURCE/TEXT slot; the successful current-head run includes this regression test.

### Contact/app disambiguation and provider-history boundary — 2026-12-09

- Fixed a slot-extraction edge case: a notification app name that is one edit away from a contact (for example, exact source name `Alive` versus contact `Alice`) must not be fuzzy-resolved as that contact. ACTOR extraction now consults distinct captured app sources and refuses an exact source-name collision; added a regression test for exact-source versus near-spelling behavior.
- Added an explicit `source != "local"` guard while constructing provider conversation history. The DAO query already filters history to `user`/`provider` sources; the view-model guard now protects against future DAO/query changes too.
- Changes: `2979b32de5a082a9ae2fd6679da035a34dc7aa56`, `e7e91cf5b373198a135cc2b9376667470d00ad10`, `7c055c3b3f34b7a3e11185957ba8204ecddc155c`.
- Latest full green baseline before these defensive changes is [run 48298446487](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48298446487) at commit `7b15b3bdb9665c8247b4169a27cfa0ef1abb3639): Kotlin/unit tests and debug APK build passed; catalog metrics were 24/24 count queries, 48/48 SQL templates, 96/96 built-in, 6/6 held-out, 30/30 fresh, 0/40 false auto-runs, reference current. Current branch-head validation [run 48299914926](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48299914926) is pending.

### Final catalog routing, feedback, audit metadata, and CI validation — 2026-12-09

- Unknown catalog requests now offer **Search web**, **Ask AI** only when a primary provider key/model is configured, and **Teach me** to select a task. Explicit Teach me selection works below matcher thresholds, but disabled tasks are neither listed nor executable through that path.
- Local SQL, tool, and web answers expose feedback and a **How?** panel. Incorrect feedback accepts an optional note (max 500 characters), redacts it before storing in the local decision log, and increments the learned example's failure count. At three incorrect verdicts the example remains stored/exportable but is excluded from matching.
- Tool/web decisions now log argument and result counts. A later provider fallback updates the matching catalog decision's `answerSource` to `provider`; this is covered by a DAO regression test.
- Added Room migration coverage for 3→4→5, preserving chat/SMS rows and checking the migrated `events` view. The full Room schema is version 6, with non-destructive migrations and fresh-install view creation.
- Final validated branch head: `aabf7837b589044a4a614d357a8cd6c7c3273479`. CI run [48303194452](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48303194452) passed both compile and debug APK/JVM test jobs. Catalog report: 24/24 SQL tasks have count queries; 48/48 main+count SQL templates executed with 0 failures; 96/96 built-in examples auto-matched; 6/6 held-out; 30/30 fresh; 0/40 chat/advice false auto-runs; reference corpus current.
- APK artifact: `pocketmind-step1` (contains `app-debug.apk`); report artifact: `catalog-validation` (contains `catalog-report.md`). APK verification checks the fixed debug certificate, `armeabi-v7a/libpocketmind_micropython.so`, `assets/pocketmind_engine.py`, and `assets/task_catalog.json`, with no unexpected native libraries.
- Explicitly ignored Robolectric tests that still require phone verification:
  - `MainActivityComposeRobolectricTest.emptyChatShowsPromptAndSuggestions`
  - `MainActivityComposeRobolectricTest.setupNavigationSelectsSaveableDestinationFour`
  - `ReminderAlarmRobolectricTest.reminderReceiverCompletesRoomRowAndPostsNotification`
- Phone verification on the single Android 11 ARMv7a device: uninstall the old PocketMind once because the debug signer changed; install `app-debug.apk` from `pocketmind-step1`; launch PocketMind and grant SMS, call-log, contacts, and notification-listener access in Setup; open Inbox and tap **Import now**; verify a local calls/SMS/notification query, unknown-request actions, and a reminder/timer write confirmation. Later APKs use the same fixed debug signer and increasing `versionCode`, so install them as normal updates.

## Current branch-head status — 2026-12-09

- Branch: `mei-mei`; validated code commit: `aabf7837b589044a4a614d357a8cd6c7c3273479`.
- Current-head GitHub Actions run [48303194452](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48303194452) completed successfully. Both compile and build jobs passed, including Kotlin/KSP, JVM unit tests, pinned MicroPython runtime, ARMv7a APK verification, fixed debug certificate verification, and artifact upload.
- Catalog report: 32 tasks (24 SQL, 6 tools, 2 web); count SQL 24/24; main and count SQL 48/48 executed without errors; built-in examples 96/96; held-out 6/6; fresh data/tool cases 30/30; chat/advice false auto-runs 0/40; reference file current with no differences or per-task/SQL failures.
- APK artifact: `pocketmind-step1`, containing `app/build/outputs/apk/debug/app-debug.apk`. Download from the run's Artifacts section: https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48303194452/artifacts/16283663601
- The unknown-task UI now exposes Search web, Ask AI only when a provider key/model exists, and Teach me. Explicit Teach me selection can route below the matcher threshold but cannot override disabled tasks. Catalog SQL, tool, and web answers expose feedback and How details; incorrect feedback supports an optional redacted note, and three incorrect verdicts disable (but retain/export) the example.
- Tool/web audit entries now include argument and result counts; provider fallback updates the decision's answer source to `provider`. Catalog web prompts/answers are tagged local and excluded from provider history.
- Room now includes the tested 3→4→5 migration chain in addition to 4→5 and 5→6; the fresh in-memory Room database test exercises the events view and all SQL tasks.
- Three Robolectric tests remain explicitly ignored for phone verification:
  - `MainActivityComposeRobolectricTest.emptyChatShowsPromptAndSuggestions` — setup Continue action.
  - `MainActivityComposeRobolectricTest.setupNavigationSelectsSaveableDestinationFour` — Settings-to-Setup navigation.
  - `ReminderAlarmRobolectricTest.reminderReceiverCompletesRoomRowAndPostsNotification` — reminder delivery.
- CI does not test on a physical phone. First install: uninstall the old PocketMind build once because the fixed debug signing key differs from the prior runner-generated key. Then install `app-debug.apk`, grant the requested SMS/call/contacts/notification permissions, open Inbox and tap **Import now**, and test recent calls/SMS/notifications, app/contact/time filters, compound queries, follow-ups, reminder/alarm/timer confirmations, Teach me, and provider fallback. Later APK updates signed with the fixed key should install over the existing app.
- CI is debug-only: no release workflow, release assembly, emulator job, screenshot placeholder, or tag-triggered release remains. Physical-device validation is the remaining verification step.


### Task Catalog Layer — branch-head verification — 2026-12-09

Checklist (implementation and CI evidence at the branch head):
- [x] Canonical 32-task catalog packaged as an APK asset; source, runtime asset, and test fixture are generated/checked for parity (24 SQL, 6 tool, 2 web).
- [x] Kotlin catalog loader validates task shape, three examples per task, SQL/count SQL, tool identifiers, and confidence thresholds.
- [x] Kotlin matcher ports normalization, phrase/typo matching, weighted groups, task-specific slot cues, negative groups, learned examples, and the 0.80/0.50 bands.
- [x] Slot extraction covers TIME, ACTOR, SOURCE, and TEXT, including unresolved-slot prompts and candidate selection.
- [x] SQL execution uses fixed catalog SQL, bound parameters, read-only query validation, and bounded result rendering; all 24 main and 24 count templates execute in the Python SQLite fixture.
- [x] Room schema v6 includes the catalog tables, decision log, chat source boundary, events view, read-only query access, and non-destructive migrations; fresh install and migration tests pass.
- [x] Compound queries, inherited time windows, persistent follow-up state, and actor/source follow-up chips are implemented and covered by tests.
- [x] Catalog-first routing is integrated with existing Kotlin tools, web tools, MicroPython fallback, and provider fallback; local answers are excluded from provider history.
- [x] Unknown-task actions, Teach me, feedback, How details, task enable/disable, example import/export, and redacted activity logging are implemented.
- [x] Python catalog builder/checker and committed Kotlin reference corpus are enforced in CI.
- [x] Debug-only CI verifies the ARMv7a native library, MicroPython asset, catalog asset, fixed debug signing certificate, JVM tests, and APK artifact; release/emulator/screenshot requirements are absent.
- [x] Latest branch-head validation passed on `mei-mei` at `2827894dd201ec102aaa9816d6905e6c7db65688`: [workflow 48304428487](https://github.com/richardbrownmiami-commits/PocketMind/actions/runs/48304428487).
- [x] Catalog report from that run: 32 tasks (24 SQL, 6 tools, 2 web); 24/24 count queries; 48/48 SQL templates; 96/96 built-in examples; 6/6 held-out; 30/30 fresh; 0/40 chat/advice false auto-runs; reference corpus current; zero SQL, matcher-example, or reference failures.
- [x] JVM report from that run: 147 tests, 143 passed, 0 failures, 0 errors, 4 skipped (three explicit `@Ignore` device-verification tests and one provider-credential assumption skip).
- [x] Debug APK artifact `pocketmind-step1` (artifact ID `16286300545`) and catalog report artifact `catalog-validation` (artifact ID `16284173150`) were uploaded by the same successful run.

CI failure corrections remain recorded individually in the earlier dated entries above; this branch-head run has no failing CI job or test.

Remaining physical-device verification (not performed by CI):
- [ ] On the Android 11 ARMv7a phone, uninstall the old app once because the fixed debug signer differs from the earlier runner-generated signer; install `app-debug.apk` from artifact `pocketmind-step1`.
- [ ] Grant SMS, call-log, contacts, and notification-listener access in Setup; open Inbox and tap **Import now**.
- [ ] Verify local calls/SMS/notifications, source/contact/time filters, the compound notification-plus-missed-call request, follow-ups, unknown-task actions, Teach me, and provider fallback.
- [ ] Verify reminder, alarm, and timer write confirmations and delivery on-device.

Explicit Robolectric skips requiring device verification:
- `MainActivityComposeRobolectricTest.emptyChatShowsPromptAndSuggestions` — setup Continue to Chat.
- `MainActivityComposeRobolectricTest.setupNavigationSelectsSaveableDestinationFour` — Settings-to-Setup navigation.
- `ReminderAlarmRobolectricTest.reminderReceiverCompletesRoomRowAndPostsNotification` — reminder delivery.
- `LiveProviderSmokeTest.eachConfiguredProviderCompletesChatAndReturnsAFunctionCall` — assumption-skipped when provider credentials are not configured in ordinary push CI.
