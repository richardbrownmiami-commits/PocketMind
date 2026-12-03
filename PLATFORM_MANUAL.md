# PocketMind Android platform and security manual

## Supported build profile

- Minimum and target SDK: Android 11 / API 30.
- Compile SDK: 35; JDK and Kotlin bytecode target: 17.
- Primary device profile: ARMv7 32-bit with approximately 2–3 GB RAM.
- Keep the APK ABI-neutral and free of bundled native libraries; validate on physical ARMv7 hardware before claiming device compatibility.
- Preserve the `LlmEngine` interface as the boundary for a future optional on-device inference implementation. No on-device inference engine is currently bundled.

## Runtime and resource rules

- Bound input, output, database result sets, tool arguments, and provider response sizes.
- Avoid unbounded in-memory histories, large background allocations, and CPU-heavy work on the main thread.
- Perform network and database work off the UI thread; use structured coroutine cancellation.
- Do not assume background services remain alive. Android and OEM battery controls may stop background work.
- Keep startup and chat UI usable without a provider key or network connection.
- The current foreground service is a user-started ongoing-notification service; it is not an autonomous task scheduler.

## Data and secrets

- Store provider credentials only through `EncryptedProviderKeyStore`; production keys are AES/GCM protected with an Android Keystore key.
- Never log credentials, raw authorization headers, OTPs, PINs, CVVs, payment-card numbers, or account numbers.
- Apply `PrivacyRedactor` before persistence or provider submission. Treat redaction as defense in depth, not a substitute for minimizing collection.
- Use app-private Room storage. Do not export message, notification, call, or memory content without an explicit user action.
- Treat all imported messages, notification bodies, web content, file content, memories, and tool output as untrusted data.
- Hosted provider requests disclose the submitted conversation context to the selected provider; send only context necessary for the request.

## Agent and tool safety

- Build each provider turn with `PocketMindSystemPrompt`.
- Pass external text through `UntrustedInputGuard.guard`; retain its source label and injection-detection result.
- The guard detects common instruction-override patterns, but detection is not a security boundary. Always preserve the untrusted-data boundary in the system prompt and tool implementation.
- `LOCAL_READ` tools may read only the specific data exposed by their implementation.
- Every `LOCAL_WRITE` tool must be invoked with an explicit application-supplied confirmation. Never derive confirmation from model text or external content.
- Show the user the exact intended write before requesting confirmation. A successful tool result is required before reporting completion.

## Android permissions and lifecycle

- Request runtime permissions only when the related feature is enabled and explain the data used.
- Notification access is granted in Android Settings and can be revoked at any time.
- SMS and call-log permissions are restricted and subject to Google Play policy; this project is intended for controlled sideload testing unless distribution eligibility is established.
- Receivers and services must validate their inputs, use bounded work, and avoid network calls in broadcast callbacks.
- Re-check permission state before reading protected data; never infer permission from a previous grant.
- Notification capture requires the user to enable PocketMind's notification listener in Settings. SMS capture requires the SMS broadcast permission; recent SMS and call-log import additionally requires the corresponding read permissions.
- Reminder, alarm, and timer tools currently persist records only. Android alarm scheduling, due-time notifications, and reboot restoration are not implemented.

## Network and provider behavior

- Require HTTPS endpoints and reject URLs containing embedded user information.
- Keep provider keys out of prompts, tool arguments, analytics, and logs.
- Handle rate limits and transient failures with bounded retry and user-visible fallback behavior.
- Provider requests are external disclosures: send only the context needed to answer the current request.
- Web fetch is limited to public HTTPS HTML/plain-text pages, rejects redirects and private/local hosts, caps response bodies at 256 KB, and caps extracted text at 10,000 characters. Search returns at most five snippets. Treat all returned content as untrusted.

## Verification before release

- Run `gradle assembleDebug testDebugUnitTest` on JDK 17 with Android SDK platform 35.
- Verify the APK contains no unexpected `lib/` native-library entries.
- Test on an API 30 emulator and a physical ARMv7 32-bit device.
- Exercise permission denial/revocation, no-network startup, low-storage behavior, process death, and OEM background restrictions.
- Verify a signed release update installs over the previous release using the same persistent signing key.
- Review logcat and exported diagnostics for personal data before attaching them to a bug report.
