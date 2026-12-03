# Testing and CI

## Local build and test
Requirements: JDK 17, Android SDK platform 35/build tools, and Gradle 8.10.2. The repository does not include a Gradle wrapper.

From the repository root:

```bash
gradle --version
gradle --stacktrace assembleDebug testDebugUnitTest
```

Expected debug APK: `app/build/outputs/apk/debug/app-debug.apk`.

The JVM suite covers parser/redaction, provider requests and retries, agent/tool safety, Room persistence, web search/fetch, and Robolectric API 30 coverage for Compose launch/navigation and device-data capture.

## Required GitHub Actions gate
The **Build and test** workflow runs `assembleDebug testDebugUnitTest`, checks the debug APK has no native-library entries, and uploads the APK, Gradle log, test results, and reports. A green required build job is the CI gate for normal changes. The emulator job is optional and non-blocking.

## Optional emulator run
Use Actions → Build and test → Run workflow to request the Android 11 / API 30 x86_64 emulator job. This does not replace physical ARMv7 validation.

## Manual live-provider smoke tests
The separate manual workflow requires `OPENROUTER_API_KEY`, `GEMINI_API_KEY`, and `GROQ_API_KEY`. It sends chat and function-call requests and may incur provider usage charges. These credentials are not needed for normal CI.

## Physical Android 11 / ARMv7 verification
Follow [PHONE-CHECKLIST.md](PHONE-CHECKLIST.md) on the intended 32-bit ARMv7 handset, especially permission flows, upgrade signing, memory pressure, and OEM battery controls.

## Known test boundaries
- Live provider calls are skipped in ordinary CI when secrets are absent.
- Setup-to-chat and Settings-to-Setup Robolectric transition tests are ignored after repeated failures; verify those flows manually on Android 11. The reminder receiver Robolectric test is also ignored after repeated asynchronous receiver/Room failures; the AlarmManager registration and boot-reschedule tests remain enabled. Verify actual notification delivery on Android 11 hardware.
- A green build does not prove SMS/call-log distribution-policy eligibility, OEM notification-listener behavior, or background survival.
- Reminder delivery uses AlarmManager and local notifications; alarm/timer requests are also handed off to the installed Clock app when supported. Verify exact-alarm permission behavior, notification delivery, Clock handoff, reboot restoration, and OEM battery behavior on the target handset.
- No test can substitute for physical ARMv7 and 2–3 GB RAM validation.

## Setup permission checklist
First launch lists SMS, call-history, and contacts access independently. Grant selected permissions and verify Android 11 prompts; grant or deny each and confirm status refreshes. Contacts access is declared as `android.permission.READ_CONTACTS`. Continue to Chat remains available if permissions are skipped or denied.

## Inbox and Activity tabs
Inbox loads up to 20 recent notifications, SMS messages, and calls from Room. Activity loads up to 50 recent tool-log entries. Empty and load-error states are shown independently; notification/SMS/call content depends on the corresponding listener/import permission being enabled.

## Outbound AI privacy checks
Enable **Private data: don’t send to online AI** and send a test message containing an email address and phone number. Verify outbound payloads contain redaction markers. With optional privacy switches disabled, mandatory OTP/PIN/card/account redaction must still apply.

## Chat screen and conversation storage
The chat UI uses a lifecycle-scoped ChatViewModel and Room chat_messages table. Existing v1 databases are upgraded with the Room 1-to-2 migration. Provider requests require a saved encrypted primary key and valid provider/model settings.

## Reminder, alarm, and timer delivery
Reminders are scheduled with AlarmManager and delivered through a notification channel. Pending reminders and enabled alarm/timer records are restored after BOOT_COMPLETED. Alarm and timer tools also hand off to the installed Clock app using ACTION_SET_ALARM / ACTION_SET_TIMER when supported; PocketMind retains its own scheduled notification as a fallback. On Android 13+, grant notification permission; verify delivery, reboot restoration, and OEM battery behavior on the target handset.

## Robolectric UI screenshots
The intended screenshot set is six UI states in both system themes (12 PNGs): Setup, Empty Chat, Chat with a seeded sample conversation, Inbox, Activity, and Settings. Robolectric API 30 Compose capture was attempted in three required CI runs (#101–#103) but continued to fail during Compose semantics/window synchronization. Per the three-attempt limit, both theme screenshot tests are @Ignore'd; the `ui-screenshots` artifact uploader remains in the required build job with `if: always()` and uploads any partial captures. Full 12-image capture and visual review are deferred to Android 11 ARMv7 device validation.
