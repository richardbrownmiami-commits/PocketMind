# Physical phone acceptance checklist

Use this checklist on a real Android 11 (API 30) 32-bit ARMv7 device, ideally with 2–3 GB RAM. Record device model, Android build, available memory, APK version, and each result. Do not mark an item passed if it was only checked on an x86_64 emulator.

## Install and device compatibility

- [ ] Confirm Android version is API 30 or newer and device ABI reports 32-bit ARMv7 (for example, `armeabi-v7a`).
- [ ] Install the CI debug APK from `app/build/outputs/apk/debug/app-debug.apk`.
- [ ] Launch PocketMind; confirm the main screen renders without a crash or missing native-library error.
- [ ] Rotate if supported by the device, background/foreground the app, and navigate through the full screen.
- [ ] Verify the app remains usable when no provider key or network is configured.
- [ ] Check that the APK contains no unexpected native `lib/` entries (the CI gate also checks this).

## Provider and chat

- [ ] Choose one provider (`OPENROUTER`, `GEMINI`, `GROQ`, `OPENAI`, or `CUSTOM`), a valid model ID, and a test API key.
- [ ] Save settings, close/reopen the app, and verify the provider configuration remains available.
- [ ] Verify a normal chat request and a provider error/rate-limit response are handled visibly.
- [ ] Configure Brave or Tavily search separately; verify search works with a valid key and fails clearly without one.
- [ ] Verify public HTTPS page fetch; confirm non-HTTPS/private/local URLs and redirects are rejected.
- [ ] Confirm web content and captured device text are treated as untrusted data; do not approve unexpected local-write confirmations.
- [ ] Remove test credentials after testing. Do not include keys in screenshots, logcat, or bug reports.

## Device-data permissions and privacy

- [ ] In Setup, grant READ_SMS and RECEIVE_SMS, READ_CALL_LOG, and READ_CONTACTS (as desired).
- [ ] Open Notification access settings, find PocketMind, and enable it; return and verify Enabled status.
- [ ] Allow unrestricted battery use if available; enable the Background service only if persistent observer registration is desired.
- [ ] Tap Import now and verify the Inbox status card counts, last-import timestamp, and imported rows.
- [ ] Deny each permission and retry import; verify the app does not read protected data without the grant.
- [ ] Revoke permissions in Android Settings and verify subsequent reads fail safely.
- [ ] Post a test notification from another app and verify it appears in Inbox; active notifications present when the listener connects should also be imported.
- [ ] Disable notification access and verify capture stops.
- [ ] Use synthetic test messages only; verify obvious OTP/card/account-number patterns are redacted before storage/display.
- [ ] Ask PocketMind: “any missed calls today?”, “read my latest SMS”, “what notifications did I get?”, “remind me in 2 minutes”, and “what is 15% of 2400”.
- [ ] Use Inbox → Copy diagnostics if any expected count is 0; the report must contain no message bodies, phone numbers, or API keys.
- [ ] Review logcat and tool activity for accidental exposure of API keys or personal data.

## Background, reboot, and resource pressure

- [ ] Start and stop the foreground service from the app; verify the ongoing notification appears and is removed on stop.
- [ ] Background the app, lock the phone, and observe behavior under the device's default battery policy.
- [ ] Repeat with the OEM battery optimization/background restriction enabled; record any process/service termination.
- [ ] Reboot and inspect whether the app returns to its expected foreground state. Do not assume automatic restart or durable background execution.
- [ ] Exercise the app under low-memory pressure and while storage is nearly full; note crashes, ANRs, and slow screens.
- [ ] Observe memory and battery use during a representative chat and inbox refresh.

## Local tools and data

- [ ] Test calculator and time parsing with valid and invalid inputs.
- [ ] Test local memory save/recall and confirm sensitive values are redacted.
- [ ] Confirm a local-write tool displays an explicit confirmation and that Deny causes no local change.
- [ ] Create a reminder at least two minutes ahead; verify a due-time notification appears and the reminder is marked complete.
- [ ] Reboot with a future reminder pending; verify it is rescheduled and delivered after reboot.
- [ ] Create an alarm and timer; verify the installed Clock app receives the handoff when supported and PocketMind's fallback notification works.
- [ ] Repeat with exact-alarm access denied/re-enabled and with OEM battery restrictions; record any deferred or missed delivery.
- [ ] Verify the tool log is bounded and redacted.

## Upgrade and release signing

- [ ] Install a release APK signed with the configured production keystore.
- [ ] Install a later release over it without uninstalling; confirm Android accepts the update and local app data remains.
- [ ] Confirm an APK signed with a different key is rejected as an update (do not replace the production key to test this on the primary device).
- [ ] Back up and protect the release keystore and credentials outside the repository.

## Results

Device / model: ______________________________

Android build / API: __________________________

ABI: _________________________________________

Available RAM: _______________________________

APK version / commit: _________________________

Tester / date: ________________________________

Failures, log references, and reproduction steps:

____________________________________________________________________

____________________________________________________________________
