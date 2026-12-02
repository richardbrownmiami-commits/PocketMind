# PocketMind implementation progress

Updated: 2026-12-02. Milestones count as done only after implementation, tests, and green Actions.

- [ ] M1 — CI green for JVM 17; debug/release APK artifacts verified. **In progress:** latest run 46825280110 failed in Room KSP: FTS4 queries selected * but SQLite FTS rowid was not mapped to entity rowId. Fixing by selecting rowid AS rowId explicitly. Earlier issues (JVM target mismatch, API30 lint, optional native Compose graphics-path dependency) addressed in preceding commits.
- [ ] M2 — Room database + FTS + in-memory tests. **In progress:** eight domain tables, four FTS4 indexes, DAO and Robolectric in-memory tests exist; fixing query projection discovered by KSP.
- [ ] M3 — Tool registry and calculator/parse_time/memory/reminder/alarm/timer tools with tests. **Pending.**
- [ ] M4 — OpenRouter/Gemini/Groq/custom provider, encrypted keys, 429 backoff/fallback, tool parser, connection test and MockWebServer tests. **Pending.**
- [ ] M5 — System prompt/platform manual, injection guard, redaction and confirmation enforcement. **Pending.**
- [ ] M6 — NotificationListenerService, SMS receiver/import, call import, foreground service and onboarding. **Pending.**
- [ ] M7 — notification/SMS/call tools, inbox summary and tool-log UI. **Pending.**
- [ ] M8 — chat UI and complete agent loop. **Pending.**
- [ ] M9 — API30 emulator permission/injection tests and mock-agent E2E injection test. **Pending.**
- [ ] M10 — web search/fetch tools. **Pending.**
- [ ] M11 — native-library APK gate, screenshots/logcat, tag release, manual live-key test job. **Partially present:** existing native gate and APK upload.
- [ ] M12 — final README, TESTING.md, manual phone checklist. **Pending.**

## Known problems
- Not yet a complete agent.
- No live provider keys are available in CI; manual provider test will require a secret.
- OEM background limits, real permission flows, and ARMv7 low-memory performance require physical-device testing.
