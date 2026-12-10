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
| Python runtime | Chaquopy 16.0.0 / Python 3.11 |
| ABI | `armeabi-v7a` only |

Chaquopy 16.0.0 embeds CPython 3.11 for the `armeabi-v7a` target. The Settings screen contains a live Doctor and an isolated SQLite compatibility self-test. **A successful build is not proof that the APK works on the physical Android 11 ARMv7 phone.**

### Prerequisites

- JDK 17 (Temurin 17 is used in CI).
- Android SDK with platform 35 and the Android build tools installed.
- Gradle 8.10.2 available on PATH.

There is no Gradle wrapper in this repository. From the repository root:

```bash
gradle --version
gradle assembleDebug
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
- No on-device generative LLM is included. The Python brain migration is in progress; this branch's Doctor currently verifies the Python/SQLite foundation, while remaining routing and storage migration work is tracked in PROGRESS_BRAIN.md.
- OEM process-kill behavior, real-world ARMv7 performance, and 2–3 GB low-memory behavior still require physical-device validation.

## Configure and use

1. Install the debug APK on an Android 11 or newer test device.
2. **No AI provider key is required.** Open PocketMind and use Chat for supported local questions, calculations, reminders, and captured phone-data queries immediately.
3. Open Setup and grant SMS, RECEIVE_SMS, call-log, and contacts access as desired. Open Notification access settings and enable PocketMind.
4. Allow unrestricted battery use if reliable background imports are desired. Tap **Import now** and confirm the Inbox status card reports the expected counts.
5. Optionally configure an AI provider and key only if you want hosted open-ended generative chat. Web search uses DuckDuckGo by default and does not require a key; Brave/Tavily keys are optional fallbacks.
6. Select **Save settings** if you changed any options. Any provider keys are encrypted using Android Keystore on the device.
7. Use Chat. Try “any missed calls today?”, “read my latest SMS”, “what notifications did I get?”, “remind me in 2 minutes”, and “what is 15% of 2400?”. Use Inbox → **Copy diagnostics** if any count remains 0. Notification access is enabled separately in Android Settings.

Provider requests send the conversation context needed for the request to the selected third-party provider. Review that provider's terms and privacy policy before using personal data. Never commit API keys or signing credentials.

## Build

The single `Build debug APK` workflow only assembles `app-debug.apk` and uploads it as `pocketmind-python-brain-debug`. It does not run tests, emulator jobs, screenshots, release builds, APK inspections, or publishing steps. CI uses Java 17, Python 3.11, Gradle 8.10.2, and the committed personal-use debug key. `versionCode` is set from `GITHUB_RUN_NUMBER`.

The first install of this branch requires uninstalling the previous PocketMind build once because the signing key changes. Android Keystore-encrypted optional provider settings are removed by uninstall; you may reconfigure them if you use hosted AI, but **local chat and local features continue to work without any provider key**. Subsequent CI APKs use the same debug key and can update in place.
