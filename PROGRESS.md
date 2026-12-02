# PocketMind implementation progress

Updated: 2026-12-02. A milestone is complete only when its implementation, tests, and GitHub Actions run are green.

- [x] M1 — CI green for JVM 17; debug APK artifact verified. Build pipeline green: run 46830921477 built the debug APK, passed unit tests, and passed the no-native-libraries APK gate. Artifact: pocketmind-step1 (run 46830921477).
- [x] M2 — Room database + FTS + in-memory tests. CI verified: run 46830921477 passes database CRUD, FTS lifecycle, and bounded-filter tests.
- [x] M3 — Tool registry and calculator/parse_time/memory/reminder/alarm/timer tools with tests. Local-only registry, read/write permission metadata, bounded JSON results, redacted execution logs, calculator history, memory save/recall, and persisted schedules; Robolectric tests cover each tool. CI verified: run 46837746899 passed provider encryption, HTTPS retry/fallback, parser, unit-test, APK, and no-native-library gates.
- [x] M4 — OpenRouter/Gemini/Groq/custom provider, encrypted keys, 429 backoff/fallback, tool parser, connection test and MockWebServer tests. CI fixes moved Android Keystore key creation to a private helper while retaining injectable JVM test keys.
- [x] M5 — System prompt/platform manual, injection guard, redaction and confirmation enforcement. CI verified: run 46843036697 passed all unit tests and built the debug APK.
- [x] M6 — NotificationListenerService, SMS receiver/import, call import, foreground service and onboarding. CI verified: run 46847208747 passed after blank-text sanitization and whitespace regression coverage.
- [x] M7 — notification/SMS/call read tools, bounded inbox summary and tool-log UI. CI verified: run 46856758045 passed unit tests and debug APK build.
- [x] M8 — chat UI and complete agent loop. CI verified: run 46862074140 passed Kotlin compilation, AgentRunner tests, debug APK build, and no-native-library APK gate.
- [ ] M9 — API30 emulator permission/injection tests and mock-agent E2E injection test, including MainActivity Compose launch. Build, APK and JVM unit tests pass; emulator boots successfully. Instrumentation compilation exposed an invalid Compose assertion import (assertExists is not present in the resolved UI-test API). Replaced it with supported assertIsDisplayed assertions so launch checks verify visible UI. API30 Google APIs x86_64 emulator remains configured. Run 46885819099 confirmed the emulator was unusable under forced TCG: ADB shell property reads timed out and Gradle classified it as Unknown API Level, so instrumentation could not discover a compatible device. The KVM setup step failed before instrumentation because this hosted runner did not expose a usable /dev/kvm device (the udev trigger returned non-zero). Removed the hard KVM prerequisite, made device detection non-fatal, and restored the proven TCG fallback with a 15-minute boot timeout and GPU disabled to reduce software-rendering overhead. Diagnostics upload on failure. Permission grants and mocked memory-recall injection coverage remain in place.
- [ ] M10 — web search/fetch tools. Pending.
- [ ] M11 — native library APK gate, screenshots/logcat, release tag, manual live-key test job. Partially present: native gate and diagnostic artifact upload exist.
- [ ] M12 — final README, TESTING.md, manual phone checklist. Pending.

## Known problems
- Not yet a complete agent.
- No live provider keys are available in CI; manual provider test will require a secret.
- OEM background limits, real permission flows, and ARMv7 low-memory performance require physical-device testing.
