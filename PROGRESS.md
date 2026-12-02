# PocketMind implementation progress

Updated: 2026-12-02. A milestone is done only after implementation, tests, and green Actions.

- [ ] M1 — CI green for JVM 17 fix; debug/release APK artifacts verified. **In progress:** run 46824571662 failed at release lint because targetSdk 30 is deliberately required; logs also identified Compose's optional native libandroidx.graphics.path.so. This commit disables that one Play Store-only lint check and excludes the optional native dependency.
- [ ] M2 — Room DB (notifications, SMS, calls, reminders, alarms, calc_history, memory, tool_log, FTS) and in-memory tests. **In progress:** entities, DAO, four FTS4 tables and Robolectric in-memory tests committed; CI run 46825073808 pending. Room testing and AndroidX test-core dependencies added.
- [ ] M3 — Tool registry, calculator, parse_time, memory, reminder, alarm/timer and unit tests. **Pending.**
- [ ] M4 — OpenRouter/Gemini/Groq/custom client, encrypted key settings, backoff/fallback, tool parser, connection test, MockWebServer tests. **Pending.**
- [ ] M5 — System prompt/platform manual, injection guard, redaction and confirmation policy. **Pending.**
- [ ] M6 — NotificationListenerService, SMS receiver/import, call log import, foreground service, onboarding. **Pending.**
- [ ] M7 — Notification/SMS/call tools, inbox summary and tool-log UI. **Pending.**
- [ ] M8 — Full agent-loop chat UI. **Pending.**
- [ ] M9 — API 30 emulator permission/injection and mock-agent E2E tests. **Pending.**
- [ ] M10 — Web search and fetch tools. **Pending.**
- [ ] M11 — Native APK gate, screenshots/logcat, tag release and manual live-key job. **Partially present:** existing native-library check and APK artifact upload.
- [ ] M12 — Final README, TESTING.md and phone-test checklist. **Pending.**

## Known problems
- Not yet a complete assistant.
- Provider secrets are not present in CI; live provider test must be manual.
- OEM background restrictions, real SMS/call permissions, and ARMv7 performance require physical-device validation.
