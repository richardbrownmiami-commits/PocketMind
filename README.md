# PocketMind

Pure Kotlin Android 11 (API 30) agent foundation. No ABI filters or native libraries; one APK is intended for ARMv7 devices and x86_64 CI.

## Build
Use JDK 17 and run `./gradlew assembleDebug testDebugUnitTest`.

## Install on phone
Download `app-debug.apk` from the latest successful GitHub Actions run, transfer it to the Android 11 device, allow installs from the file manager, then install. This initial milestone is a UI/build foundation, not yet a functional AI assistant.

## Roadmap
Database, local tools, permission-gated ingestion, provider settings/client, chat and safety are separate milestones.
