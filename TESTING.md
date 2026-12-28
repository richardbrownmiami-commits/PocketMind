# Testing and CI

## Build and test locally
The repository uses JDK 17, Android SDK platform 35, and Gradle 8.10.2 (no wrapper is committed).

```bash
gradle --stacktrace compileDebugKotlin compileDebugUnitTestKotlin
gradle --continue --stacktrace assembleDebug testDebugUnitTest assembleRelease
```

## Required GitHub Actions gate
The required **Build and test** workflow first runs a dedicated compile job for `compileDebugKotlin` and `compileDebugUnitTestKotlin`. The dependent build job runs `assembleDebug`, the JVM/Robolectric suite with Gradle `--continue`, and `assembleRelease`. It rejects `lib/*` native payloads in every debug and release APK, writes failed test names/messages to the Actions step summary, and uploads APKs, Gradle logs, reports, and test XML with `if: always()`.

The `ui-screenshots` artifact currently contains a README notice rather than PNGs. Robolectric Compose screenshot capture failed three CI attempts (#101–#103); per the three-attempt rule the screenshot test was removed. The artifact is retained so the deferral is visible. Do not interpret this as successful screenshot capture.

## What CI proves and cannot prove
CI proves Kotlin compilation, enabled JVM/Robolectric tests, Room persistence, DAO queries, and the version-2-to-3 index migration exercised by tests, debug and unsigned release APK assembly, and the no-native-library APK gate. It does **not** prove:
- Real Android 11 permission dialogs or user grant/revoke behavior.
- Access to the handset's actual SMS and call-log providers, carrier-specific message behavior, or real contact matching.
- Notification-listener access on a particular OEM, or all active-notification payload formats.
- Background service survival, ContentObserver delivery under process death, battery optimization behavior, or OEM task-killer policies.
- Exact alarm delivery, notification display, Clock app handoff, or reboot behavior on physical hardware.
- 32-bit ARMv7 runtime performance, low-memory stability, or device-specific compatibility.
- Live provider availability or account quota. Live-key tests require their separate manual workflow and secrets.

## Physical Android 11 / ARMv7 phone checklist
1. Install the latest debug APK on the intended Android 11 32-bit ARMv7 handset.
2. In PocketMind Setup, tap **Allow** for SMS (READ_SMS + RECEIVE_SMS), Call history, and Contacts. Android may deny or restrict sensitive permissions depending on distribution policy.
3. Open **Notification access settings**, find PocketMind, and turn it on. Return to PocketMind and verify the card says Enabled.
4. Open Battery optimization and tap **Allow unrestricted battery** if the device offers the setting.
5. Enable the Background service switch only if you want the persistent service notification and observer registration while PocketMind is not foregrounded.
6. Tap **Import now**. Wait for the result and verify the Inbox status card row counts and last-import line.
7. Check Messages, Calls, and Notifications rows. Names should be shown when Android can resolve the number; message text remains sanitized.
8. Ask the assistant: “any missed calls today?”, “read my latest SMS”, “what notifications did I get?”, “remind me in 2 minutes”, and “what is 15% of 2400”.
9. Use **Inbox → Copy diagnostics** and share the plain-text report if any expected count is still 0. The report intentionally excludes message bodies, phone numbers, and API keys.

## DataSync JVM/Robolectric coverage
The fake content-source tests cover bounded provider queries, SMS/call imports, duplicate suppression, contact lookup, permission-denied errors, null cursors, missing required columns, and safe handling without throwing. Notification ingestion tests cover blank-content rejection, redaction, and duplicate active/post notifications. A dedicated SQLite-backed migration test verifies the compound SMS/call indexes and preservation of existing rows. Existing tests cover agent safety, provider requests, Room persistence, reminder scheduling, and tool confirmation.

## Ignored tests — verify on phone
- `MainActivityComposeRobolectricTest.emptyChatShowsPromptAndSuggestions` — ignored after three Robolectric setup-to-chat transition failures; verify Continue to Chat on Android 11.
- `MainActivityComposeRobolectricTest.setupNavigationSelectsSaveableDestinationFour` — ignored after repeated Compose destination/navigation failures; verify Settings → Permissions and setup on Android 11.
- `ReminderAlarmRobolectricTest.reminderReceiverCompletesRoomRowAndPostsNotification` — ignored after repeated asynchronous Robolectric receiver/Room notification failures; verify actual reminder notification delivery on Android 11. Scheduler registration and boot-reschedule tests remain enabled.

## Reminder, alarm, and timer checks
Reminders use `AlarmManager.setExactAndAllowWhileIdle` with an inexact fallback on `SecurityException`, a notification channel and receiver, and Room completion. Pending reminders and enabled alarms/timers are restored after BOOT_COMPLETED. Alarm/timer requests are also handed to the installed Clock app using declared package queries. Verify exact-alarm access, notifications, Clock handoff, and reboot restoration on the handset.

## Provider and privacy checks
Provider keys are encrypted with Android Keystore. Network chat sends the context required by the configured provider. With **Private data** enabled, phone numbers and email addresses are masked before online requests; turning it off allows those identifiers to be sent. OTP/PIN/CVV/card/account redaction remains mandatory regardless of the switch. Notification, SMS, and web content remains untrusted input and local-write tools require a confirmation tap.

## Release signing
A tag matching `v*` runs the release workflow. Configure `ANDROID_SIGNING_KEYSTORE_BASE64`, `ANDROID_SIGNING_STORE_PASSWORD`, `ANDROID_SIGNING_KEY_ALIAS`, and `ANDROID_SIGNING_KEY_PASSWORD` to publish a signed release APK. If any are missing, the workflow lists the missing secret names in the job summary and uploads a debug APK artifact instead; it does not publish an unsigned release.
