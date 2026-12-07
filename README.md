# PocketMind

PocketMind is an Android assistant with a Compose chat UI, hosted LLM providers, bounded local tools, opt-in device-data capture, and local reminder scheduling. Background execution still depends on Android and device-vendor policy.

## Android and build profile

| Setting | Value |
|---|---|
| Minimum Android | Android 11 (API 30) |
| Target Android | API 30 |
| Compile SDK | 35 |
| Java/Kotlin bytecode | 17 |
| Android Gradle Plugin | 8.7.3 |
| Gradle used by CI | 8.10.2 |
| Primary device goal | ARMv7 32-bit, 2–3 GB RAM |
| Native libraries | Pinned MicroPython runtime for `armeabi-v7a` |

The Android execution, UI, storage, permissions, and safety layers are Kotlin. The local intent planner is Python executed by a pinned MicroPython 1.24.1 runtime embedded as `lib/armeabi-v7a/libpocketmind_micropython.so`. APK packaging checks verify that this is the only native library ABI payload and that `pocketmind_engine.py` is present. **Successful packaging does not replace runtime testing on a physical 32-bit ARMv7 device.**

### Prerequisites

- JDK 17 (Temurin 17 is used in CI).
- Android SDK with platform 35 and the Android build tools installed.
- Gradle 8.10.2 available on PATH.

There is no Gradle wrapper in this repository. From the repository root:

```bash
gradle --version
gradle assembleDebug testDebugUnitTest
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Current functionality

- Compose chat interface and bounded multi-step tool-call loop.
- Hosted OpenRouter, Gemini, Groq, OpenAI, and custom OpenAI-compatible provider support through chat completions.
- Provider API keys encrypted at rest with AES/GCM and Android Keystore.
- Calculator, local-time parsing, local memory, and persisted reminder/alarm/timer records.
- User-confirmed local-write tools; tool activity is stored with redaction and size limits.
- Free DuckDuckGo HTML search by default, optional Brave/Tavily fallbacks, and public HTTPS page fetch. Web results are untrusted input.
- A unified DataSync pipeline imports up to 300 recent SMS and call-log rows, resolves contact names, deduplicates records, and reports permissions/errors.
- Live SMS/call provider observers trigger debounced incremental imports; the foreground service can keep observers active while enabled.
- Notification access onboarding, active-notification ingestion, deduplication, and an Inbox diagnostics report.
- Room-backed Inbox flows show up to 50 newest notifications, SMS messages, and calls with status and import controls.
- User-started foreground service with an ongoing notification.

### Important limitations

- Reminder records are scheduled with AlarmManager and delivered through a local notification; pending reminders and enabled alarm/timer records are rescheduled after BOOT_COMPLETED. Alarm and timer requests are also handed to the installed Clock app when supported. Exact-alarm permissions, notification behavior, and OEM battery restrictions must be validated on the target phone.
- The foreground service is a simple user-started service; it is not an autonomous scheduler or guaranteed persistent agent.
- Chat conversation history is persisted locally in Room; relevant context is sent to the selected hosted provider when you chat.
- Device capture depends on explicit Android permissions/settings access. The user must separately enable Notification access. SMS and call-log access is restricted by Android and distribution policies; verify real provider behavior on the target handset.
- No on-device LLM inference is included. The embedded Python/MicroPython engine performs bounded deterministic intent planning; it is not a generative LLM. Open-ended chat uses the configured hosted provider.
- OEM process-kill behavior, real-world ARMv7 performance, and 2–3 GB low-memory behavior still require physical-device validation.

## Configure and use

1. Install the debug APK on an Android 11 or newer test device.
2. Open PocketMind and choose a provider (`OPENROUTER`, `GEMINI`, `GROQ`, `OPENAI`, or `CUSTOM`), enter its model ID and API key, and save settings.
3. Open Setup and grant SMS, RECEIVE_SMS, call-log, and contacts access as desired. Open Notification access settings and enable PocketMind.
4. Allow unrestricted battery use if reliable background imports are desired. Tap **Import now** and confirm the Inbox status card reports the expected counts.
5. Optionally choose `BRAVE` or `TAVILY` and enter its search API key.
6. Select **Save provider settings**. Provider keys are encrypted using Android Keystore on the device.
7. Use Chat. Try “any missed calls today?”, “read my latest SMS”, “what notifications did I get?”, “remind me in 2 minutes”, and “what is 15% of 2400?”. Use Inbox → **Copy diagnostics** if any count remains 0. Notification access is enabled separately in Android Settings.

Provider requests send the conversation context needed for the request to the selected third-party provider. Review that provider's terms and privacy policy before using personal data. Never commit API keys or signing credentials.

## CI and release APKs

The required `Build and test` workflow runs CPython tests, the pinned MicroPython 1.24.1 host-runtime smoke test, Kotlin compilation, JVM/Robolectric tests, and debug/unsigned-release APK assembly. It verifies that both APKs contain `lib/armeabi-v7a/libpocketmind_micropython.so` and `assets/pocketmind_engine.py`, with no unexpected native libraries. APKs, build logs, and test reports are uploaded. The `ui-screenshots` artifact contains a deferral note, not images; Robolectric screenshot capture was removed after three failed attempts.

A manually dispatched run also attempts the optional Android 11 API 30 x86_64 emulator instrumentation job. That job is marked continue-on-error and is not a required build gate; it uploads instrumentation reports, a screenshot, and logcat diagnostics.

A tag matching `v*` triggers the release workflow. It installs the pinned Android SDK/NDK/CMake toolchain, prepares the pinned MicroPython sources, and verifies the ARMv7a runtime library and Python asset in the resulting APK. With signing secrets configured, it builds a minified release APK, verifies the signature, and attaches the APK to a GitHub Release. If any signing secret is missing, it lists the missing names and uploads a verified debug APK artifact instead. Configure these repository Actions secrets to publish a signed release:

- `ANDROID_SIGNING_KEYSTORE_BASE64`
- `ANDROID_SIGNING_STORE_PASSWORD`
- `ANDROID_SIGNING_KEY_ALIAS`
- `ANDROID_SIGNING_KEY_PASSWORD`

Keep the same release keystore and key alias backed up securely for every update. **Do not generate a replacement keystore for an existing app identity**: Android will reject an update signed by a different key. The release workflow publishes a debug APK artifact when signing secrets are missing.

See [TESTING.md](TESTING.md), [PHONE-CHECKLIST.md](PHONE-CHECKLIST.md), and [PLATFORM_MANUAL.md](PLATFORM_MANUAL.md) for verification and security details.
