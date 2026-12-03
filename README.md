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
| Native libraries | None bundled; no NDK dependency |

The app is written in Kotlin/Java and its APK is ABI-neutral. The absence of bundled native libraries avoids an ABI-specific native payload, but **does not replace testing on a physical 32-bit ARMv7 device**.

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
- Hosted OpenRouter, Gemini, and Groq provider support through OpenAI-compatible chat completions.
- Provider API keys encrypted at rest with AES/GCM and Android Keystore.
- Calculator, local-time parsing, local memory, and persisted reminder/alarm/timer records.
- User-confirmed local-write tools; tool activity is stored with redaction and size limits.
- Optional Brave Search or Tavily search and public HTTPS page fetch. Web results are untrusted input.
- Opt-in notification capture, SMS broadcast capture, and bounded recent SMS/call-log import.
- User-started foreground service with an ongoing notification.

### Important limitations

- Reminder records are scheduled with AlarmManager and delivered through a local notification; pending reminders and enabled alarm/timer records are rescheduled after BOOT_COMPLETED. Alarm and timer requests are also handed to the installed Clock app when supported. Exact-alarm permissions, notification behavior, and OEM battery restrictions must be validated on the target phone.
- The foreground service is a simple user-started service; it is not an autonomous scheduler or guaranteed persistent agent.
- Chat conversation history in the current screen is held in UI memory and is not a durable chat archive.
- Device capture depends on explicit Android permissions/settings access. SMS and call-log access is restricted by Android and distribution policies.
- No on-device LLM inference is included. A future engine boundary exists, but current chat requests use a configured hosted provider.
- OEM process-kill behavior, real-world ARMv7 performance, and 2–3 GB low-memory behavior still require physical-device validation.

## Configure and use

1. Install the debug APK on an Android 11 or newer test device.
2. Open PocketMind and enter a supported provider name (`OPENROUTER`, `GEMINI`, or `GROQ`), model ID, and API key.
3. Optionally choose `BRAVE` or `TAVILY` and enter its search API key.
4. Select **Save provider settings**. Provider keys are encrypted using Android Keystore on the device.
5. Use Chat and grant only the device-data access you intend to test. Notification access is enabled separately in Android Settings.

Provider requests send the conversation context needed for the request to the selected third-party provider. Review that provider's terms and privacy policy before using personal data. Never commit API keys or signing credentials.

## CI and release APKs

The required `Build and test` workflow runs on pushes, pull requests, and manual dispatch. It compiles the debug APK, runs JVM unit tests, and rejects APKs containing a native `lib/` directory. Build logs, test reports, and the debug APK are uploaded as workflow artifacts.

A manually dispatched run also attempts the optional Android 11 API 30 x86_64 emulator instrumentation job. That job is marked continue-on-error and is not a required build gate; it uploads instrumentation reports, a screenshot, and logcat diagnostics.

A tag matching `v*` triggers the release workflow. It builds a minified release APK, rejects native libraries, verifies the APK signature, and attaches the APK to a GitHub Release. Configure these repository Actions secrets first:

- `ANDROID_SIGNING_KEYSTORE_BASE64`
- `ANDROID_SIGNING_STORE_PASSWORD`
- `ANDROID_SIGNING_KEY_ALIAS`
- `ANDROID_SIGNING_KEY_PASSWORD`

Keep the same release keystore and key alias backed up securely for every update. **Do not generate a replacement keystore for an existing app identity**: Android will reject an update signed by a different key. The release workflow fails when signing secrets are missing.

See [TESTING.md](TESTING.md), [PHONE-CHECKLIST.md](PHONE-CHECKLIST.md), and [PLATFORM_MANUAL.md](PLATFORM_MANUAL.md) for verification and security details.
