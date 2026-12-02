# PocketMind

Android 11 (API 30) foundation for a privacy-first assistant, targeting low-memory ARMv7 devices while remaining ABI-neutral for x86_64 emulators. This is an early foundation milestone, not yet a complete AI agent.

## Requirements and build
Use JDK 17 and an Android SDK with platform 35 installed. Run `gradle assembleDebug assembleRelease testDebugUnitTest` from the repository root. CI publishes debug and minified release APKs only after compilation, unit tests, and the no-native-library check pass.

## Implemented
- Stable `LlmEngine` boundary for future on-device inference.
- Deterministic arithmetic parser (no eval), explicit ISO local date/time parser, and OTP/card/account redaction helper.
- Android API 30 min/target; Java/Kotlin bytecode target 17; no NDK, ABI filters, or bundled native libraries.

## Not yet implemented
Room/FTS persistence, provider settings/client, tool-call routing and confirmation policy, permission-gated notification/SMS/call ingestion, reminders/alarms, chat ViewModel, and emulator integration tests.
