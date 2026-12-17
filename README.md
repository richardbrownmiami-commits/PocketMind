# PocketMind

PocketMind is an Android 11+ (API 30+) private assistant. It combines on-device device-data tools and a local MicroPython planner with optional remote AI providers. Remote AI requires a provider API key; local calculations, supported device-data queries, saved memory and reminder actions are designed to run on-device.

## Android target

- Minimum Android version: Android 11 (API 30)
- Compile SDK: 35
- Native ABI: `armeabi-v7a` (32-bit ARM)
- Application ID: `com.pocketmind`
- Java/Kotlin toolchain: Java 17, Kotlin 2.0.21
- Native runtime: embedded MicroPython built through CMake and JNI

## Features

- Chat UI with local intent routing, provider-backed conversations, tool execution status, retry and write-action confirmation.
- Device inbox for captured SMS, call history and notifications, with import status and read-state controls.
- Activity history for local tool execution.
- Provider settings for Gemini, Groq, OpenRouter, OpenAI and custom HTTPS-compatible endpoints, with encrypted API-key storage and optional fallback.
- Local calculator, saved memory, reminders, alarms and timers.
- Optional web search providers.
- Privacy controls for redacting sensitive identifiers before data is sent to an online provider.
- Setup UI for SMS/call/contact permissions, notification-listener access, app notifications, exact alarms, battery optimization and background service.

Device-data capture requires the corresponding Android permissions. Notification capture additionally requires enabling PocketMind in Android's Notification access settings. Android 13+ app notifications and Android 12+ exact-alarm access are controlled by separate system settings.

## Build

Prerequisites: Android SDK platform 35, Android NDK 27.2.12479018, CMake 3.22.1, Java 17, Gradle 8.10.2, Python 3.11 and a working Bash environment.

```bash
./scripts/prepare_micropython.sh
gradle --stacktrace assembleDebug
gradle --stacktrace testDebugUnitTest
```

The Gradle build invokes the MicroPython preparation task and packages the Python planner/ML assets. The Android application is configured to package only the `armeabi-v7a` native runtime.

## Validation

The GitHub Actions workflow checks Python syntax/tests, executes the planner and ML tests in the embedded MicroPython host runtime, compiles Kotlin, runs JVM tests, assembles debug and release APK variants, and checks that the APK contains:

- `lib/armeabi-v7a/libpocketmind_micropython.so`
- `assets/pocketmind_engine.py`
- `assets/pocketmind_ml.py`

An emulator job is available through manual workflow dispatch. CI build success is not a substitute for installing and testing on a physical 32-bit ARM Android 11 device.

## Privacy and permissions

PocketMind stores captured device data locally. SMS, call history, contacts and notification access are optional and should be granted only when their features are wanted. API keys are encrypted using Android Keystore-backed AES-GCM. Online AI requests require network access and are subject to the privacy settings configured in the app.

## Project layout

- `app/src/main/java`: Android application, agent, tools, data capture, persistence and Compose UI.
- `app/src/main/cpp`: MicroPython native runtime, JNI bridge and CMake build.
- `app/src/main/python`: on-device planner and ML helper assets packaged into the APK.
- `app/src/test`: JVM regression and provider tests.
- `scripts`: MicroPython preparation and runtime smoke/regression tests.
- `.github/workflows`: CI and release APK workflows.
