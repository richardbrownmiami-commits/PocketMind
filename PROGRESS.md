# PocketMind implementation progress

Updated: 2026-12-02. A milestone is complete only when its implementation, tests, and GitHub Actions run are green.

- [ ] M1 — CI green for JVM 17; debug APK artifact verified. **Implementation present:** Gradle 8.10.2 is pinned; CI runs assembleDebug + testDebugUnitTest with --stacktrace and always uploads APK/reports/full Gradle output. Awaiting a green CI run and APK verification.
- [ ] M2 — Room database + FTS + in-memory tests. **Implementation pushed:** all four FTS4 tables use external content entities; Room-managed triggers synchronize writes; DAO provides joined full-text searches and bounded SMS/call/notification filters; Robolectric tests cover FTS lifecycle and filters. Latest T2 CI run 46829723225 was still running when this progress update was prepared.
- [ ] M3 — Tool registry and calculator/parse_time/memory/reminder/alarm/timer tools with tests. **T3 foundation work pushed:** safe parser supports percentages, “of”, exponentiation, square roots and bounded inputs; redaction covers contextual OTP/PIN/CVV codes and spaced/dashed payment cards. Awaiting CI validation.
- [ ] M4 — OpenRouter/Gemini/Groq/custom provider, encrypted keys, 429 backoff/fallback, tool parser, connection test and MockWebServer tests. **Pending.**
- [ ] M5 — System prompt/platform manual, injection guard, redaction and confirmation enforcement. **Pending.**
- [ ] M6 — NotificationListenerService, SMS receiver/import, call import, foreground service and onboarding. **Pending.**
- [ ] M7 — notification/SMS/call tools, inbox summary and tool-log UI. **Pending.**
- [ ] M8 — chat UI and complete agent loop. **Pending.**
- [ ] M9 — API30 emulator permission/injection tests and mock-agent E2E injection test, including MainActivity Compose launch. **Pending.**
- [ ] M10 — web search/fetch tools. **Pending.**
- [ ] M11 — native-library APK gate, screenshots/logcat, release tag, manual live-key test job. **Partially present:** native gate and diagnostic artifact upload exist.
- [ ] M12 — final README, TESTING.md, manual phone checklist. **Pending.**

## Known problems
- Not yet a complete agent.
- No live provider keys are available in CI; manual provider test will require a secret.
- OEM background limits, real permission flows, and ARMv7 low-memory performance require physical-device testing.
