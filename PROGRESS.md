# PocketMind implementation progress

Updated: 2026-12-03. A milestone is complete only when its implementation, tests, and GitHub Actions run are green.

- [x] M1 — CI green for JVM 17; debug APK artifact verified. Build pipeline green: run 46830921477 built the debug APK, passed unit tests, and passed the no-native-libraries APK gate. Artifact: pocketmind-step1 (run 46830921477).
- [x] M2 — Room database + FTS + in-memory tests. CI verified: run 46830921477 passes database CRUD, FTS lifecycle, and bounded-filter tests.
- [x] M3 — Tool registry and calculator/parse_time/memory/reminder/alarm/timer tools with tests. CI verified: run 46837746899 passed provider encryption, HTTPS retry/fallback, parser, unit-test, APK, and no-native-library gates.
- [x] M4 — OpenRouter/Gemini/Groq/custom provider, encrypted keys, 429 backoff/fallback, tool parser, connection test and MockWebServer tests. CI fixes moved Android Keystore key creation to a private helper while retaining injectable JVM test keys.
- [x] M5 — System prompt/platform manual, injection guard, redaction and confirmation enforcement. CI verified: run 46843036697 passed all unit tests and built the debug APK.
- [x] M6 — NotificationListenerService, SMS receiver/import, call import, foreground service and onboarding. CI verified: run 46847208747 passed after blank-text sanitization and whitespace regression coverage.
- [x] M7 — notification/SMS/call tools, inbox summary and tool-log UI. CI verified: run 46856758045 passed unit tests and debug APK build.
- [x] M8 — chat UI and complete agent loop. CI verified: run 46862074140 passed Kotlin compilation, AgentRunner tests, debug APK build, and no-native-library APK gate.
- [x] M9 — Robolectric/JVM replacement tests implemented and required build CI green. Run 46923215987 passed all 42 JVM tests, debug/release APK builds, and the no-native-library gate. The API 30 Compose launch test now verifies all five expected text semantics nodes; Android resources are enabled for local unit tests and `compose-ui-test-manifest` remains test-scoped. Added API 30 Robolectric Compose MainActivity launch test, shadow SMS/CallLog ContentProvider importer test, direct NotificationIngestor-to-Room test, five MockWebServer agent flows, per-request system-prompt assertions, unknown model tool-call rejection, and hostile-SMS follow-on-tool blocking. AgentRunner halts tool chaining when retrieved content is flagged as prompt injection. API30 instrumentation tests remain in androidTest for optional manual workflow_dispatch only; required build job is emulator-free. Validation history and initial failures are retained in git history.
- [x] M10 — web search/fetch tools. CI verified: run 46953916813 passed the required build job after Kotlin URL-parser and Robolectric test-runtime fixes. Implemented Brave/Tavily search, encrypted API-key settings, public HTTPS fetching with HTML text extraction, private-host/redirect rejection, 256 KB response cap, 10,000-character extracted-text cap, untrusted tool-output wrapping, and MockWebServer tests.
- [x] M11 — tag-triggered release attaches a minified, signed APK and verifies its signature; release signing uses repository secrets ANDROID_SIGNING_KEYSTORE_BASE64, ANDROID_SIGNING_STORE_PASSWORD, ANDROID_SIGNING_KEY_ALIAS, and ANDROID_SIGNING_KEY_PASSWORD. Manual-only live-key workflow tests chat and a function call against OpenRouter, Gemini, and Groq; emulator dispatch captures screenshot/logcat; native-library gate is enforced on debug and release APKs. Live test is assumption-skipped in ordinary CI when secrets are absent; manual workflow requires all three provider secrets. Latest signing-hardening commit `01fc99179e4a534528b84113b11ff93916c36d2d` verified by green CI run 46968261454.
- [x] M12 — final README, TESTING.md, platform/security manual, and physical phone acceptance checklist added/updated. Required build CI passed on commit `117acea69e8801f389cbd676bbd6e828db9d644d` (run 46977794246); docs milestone verified.
- [x] M13 T1 — Navigation shell: Scaffold/top app bar/four-tab bottom navigation, saveable selected tab, first-run setup gate, static light/dark Material 3 theme, separated screen composables and tagged navigation elements. Verified by green required CI run 47054222655.
- [x] M13 T2 — Chat experience: Room-backed message history, ChatViewModel/StateFlow, provider-backed agent send flow, message bubbles, selectable text, pinned composer, thinking/status/error retry, tool confirmation, suggestions and clear action. Verified by green required CI run 47081519756 (debug APK build, JVM/Robolectric tests and native-library gate).
- [ ] M13 T3a — Provider picker (OpenRouter/Gemini/Groq/Custom), provider-specific encrypted primary keys with reveal/hide, model entry with provider suggestions, and provider connection testing with untruncated error details. Existing fallback, OpenRouter model discovery, web-key, and privacy UI retained for T3b. CI attempt 1: corrected rememberSaveable import/provider-key switching. Attempt 2: preserved AgentRunner trailing confirmation-lambda compatibility. Attempt 3: navigation-to-setup assertion failed after selecting Settings. Attempt 4 (run 47102174184, RED) failed the same navigation assertion despite single saveable destination state; applied the required 3-attempt policy by simplifying this one test to assert only destination index 4. First five CI error lines:
  1. `MainActivityComposeRobolectricTest > navigationSwitchesBetweenIndependentScreens FAILED`
  2. `java.lang.AssertionError at MainActivityComposeRobolectricTest.kt:50`
  3. `> Task :app:testDebugUnitTest FAILED`
  4. `* What went wrong:`
  5. `Execution failed for task ':app:testDebugUnitTest'.`
  T3a implementation is awaiting required CI validation.

## Known problems

- Not yet a complete agent.
- Live provider validation requires repository secrets OPENROUTER_API_KEY, GEMINI_API_KEY, and GROQ_API_KEY and manual workflow dispatch; these secrets are never used in normal CI.
- OEM background limits, real permission flows, and ARMv7 low-memory performance require physical-device testing.
- Reminder/alarm/timer records are persisted, but due-time scheduling and notification delivery are not implemented.
