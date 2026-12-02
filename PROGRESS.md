# PocketMind implementation progress

Updated: 2026-12-02. A milestone is complete only when its implementation, tests, and GitHub Actions run are green.

- [x] M1 — CI green for JVM 17; debug APK artifact verified. Build pipeline green: run 46830921477 built the debug APK, passed unit tests, and passed the no-native-libraries APK gate. Artifact: pocketmind-step1 (run 46830921477).
- [x] M2 — Room database + FTS + in-memory tests. CI verified: run 46830921477 passes database CRUD, FTS lifecycle, and bounded-filter tests.
- [x] M3 — Tool registry and calculator/parse_time/memory/reminder/alarm/timer tools with tests. CI verified: run 46837746899 passed provider encryption, HTTPS retry/fallback, parser, unit-test, APK, and no-native-library gates.
- [x] M4 — OpenRouter/Gemini/Groq/custom provider, encrypted keys, 429 backoff/fallback, tool parser, connection test and MockWebServer tests. CI fixes moved Android Keystore key creation to a private helper while retaining injectable JVM test keys.
- [x] M5 — System prompt/platform manual, injection guard, redaction and confirmation enforcement. CI verified: run 46843036697 passed all unit tests and built the debug APK.
- [x] M6 — NotificationListenerService, SMS receiver/import, call import, foreground service and onboarding. CI verified: run 46847208747 passed after blank-text sanitization and whitespace regression coverage.
- [x] M7 — notification/SMS/call tools, inbox summary and tool-log UI. CI verified: run 46856758045 passed unit tests and debug APK build.
- [x] M8 — chat UI and complete agent loop. CI verified: run 46862074140 passed Kotlin compilation, AgentRunner tests, debug APK build, and no-native-library APK gate.
- [ ] M9 — Robolectric/JVM replacement tests implemented; awaiting required build CI validation. Added API 30 Robolectric Compose MainActivity launch test, shadow SMS/CallLog ContentProvider importer test, direct NotificationIngestor-to-Room test (notification callback now extracts fields before delegating), five MockWebServer agent flows (missed calls, latest SMS, calculator, reminder, notifications), per-request system-prompt assertions, unknown model tool-call rejection, and hostile-SMS follow-on-tool blocking. AgentRunner now halts tool chaining when retrieved content is flagged as prompt injection. API30 instrumentation tests remain in androidTest for optional manual workflow_dispatch only; required build job is emulator-free. Initial JVM validation now compiles, but the latest run exposed two runtime test failures: the notification test previously depended on constructing a framework StatusBarNotification, and the Compose launch test failed under Robolectric. Notification persistence is now tested through the plain NotificationIngestor function, without any StatusBarNotification in tests. The Compose failure is being evaluated separately; do not mark M9 complete until the required build job is green.
- [ ] M10 — web search/fetch tools. Pending.
- [ ] M11 — native library APK gate, screenshots/logcat, release tag, manual live-key test job. Native gate is part of the required build job; release and provider jobs pending.
- [ ] M12 — final README, TESTING.md, manual phone checklist. Pending.

## Known problems
- Not yet a complete agent.
- No live provider keys are available in CI; manual provider test will require a secret.
- OEM background limits, real permission flows, and ARMv7 low-memory performance require physical-device testing.
