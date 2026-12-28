# Personal Attention & Memory System — Implementation Plan

**Status:** SMS/notification capture, payment extraction, overdue alarm/reminder follow-up, and explicit chat-to-task capture added; current CI validation pending.
**Target:** PocketMind on Android 11 (API 30), 32-bit ARMv7a (armeabi-v7a).  
**Operating principle:** The subsystem must work locally without an AI provider. Chat may query its data, but AI is not responsible for collection, classification, scheduling, or follow-up decisions.

## 1. Decisions confirmed by the user

### 1.1 Past reminders and alarms

- Do **not** copy upcoming reminders or alarms into the Attention Center. They already have their existing scheduler and should remain there until their scheduled time passes.
- After a reminder/alarm is past due by **two hours**, treat it as a missed-event candidate and ask the user for confirmation.
- This must also be checked when PocketMind is opened/resumed after being away, and after the device has been shut down and later restarted. The app must reconcile persisted records; it must not depend only on an in-memory timer or a callback that may have been missed.
- Ask whether the user completed the item:
  - **Done:** mark the associated reminder/task as completed and record when the user confirmed it.
  - **Not done:** ask for a new date/time and reschedule only after the user confirms the new schedule.
  - **Later:** defer the next prompt by one hour.
- An alarm having rung is **not** proof that its associated task was completed. Keep “alarm fired” and “task completed” as distinct states.
- Do not silently alter a fixed due date or create a duplicate reminder.

### 1.2 SMS and notifications

- SMS and notification content may be scanned with deterministic local rules for possible actionable items, such as electricity, water, mobile/SIM recharge, Wi-Fi/internet, insurance, loan, subscription, and payment due notices.
- A detected date, amount, or payment phrase is only a **candidate**, not an instruction to create a task.
- Always show a review/confirmation card before creating an Attention Center item from an SMS or notification.
- This confirmation step is required because promotional, misleading, fake, and irrelevant messages can mention bills, dates, or payment terms.
- Preserve a reference to the original SMS/notification record so the user can open the source. Avoid copying full message content into the new subsystem unless required for a short preview.

### 1.3 Personal information and existing memory

- Leave PocketMind's current personal-memory behavior and schema unchanged for this version.
- Do not introduce automatic conversion of personal information into structured facts or relationships in this implementation.
- Do not silently infer or save personal facts from SMS, calls, or notifications.
- Any future fact/relationship model is deferred to a separately approved design.

## 2. Product goal and boundaries

Create a separate **Attention Center** page and a locally operating attention/follow-up subsystem. It brings together items that genuinely need user attention without replacing existing Inbox, reminder, alarm, call-log, notification, or personal-memory features.

The subsystem should:
- Work with no network connection and no configured AI provider.
- Run deterministic keyword, regex, sender/contact, timestamp, and status rules.
- Keep chat responsive by performing reconciliation and classification off the main thread.
- Provide a human-visible list and clear confirmation controls.
- Retain source references and avoid duplicate copies of existing records.
- Keep existing features and databases compatible; implementation must be additive and migration-safe.

**Database decision confirmed:** Use the existing `pocketmind.db` Room/SQLite database. Do not create a second database file. Add dedicated Attention tables, DAO methods and repositories while keeping the new Kotlin code isolated under `attention/`. Existing source tables remain authoritative; Attention rows store source type and source row ID rather than duplicating the source record. Use additive, migration-safe schema changes.

## 3. Attention Center contents

Suggested sections/tabs:

1. **Needs attention** — overdue reminders/alarms awaiting confirmation, approved tasks, and follow-ups.
2. **Bills & services** — only SMS/notification candidates that the user explicitly approved.
3. **Calls & messages** — missed calls and approved message follow-ups.
4. **Completed** — user-confirmed completed items and their history.

Personal Memory remains the existing Saved Items / Memories experience in this version. Do not move or rewrite it.

Suggested item states:
- CANDIDATE_REVIEW — detected from a message/notification; not yet a task.
- PENDING — user approved or explicitly created the item.
- OVERDUE — approved item passed its due time.
- WAITING_FOR_CONFIRMATION — past reminder/alarm or missed-call follow-up needs an answer.
- SNOOZED — user chose Later.
- RESCHEDULED — user confirmed a new date/time.
- COMPLETED — user explicitly marked it done.
- DISMISSED — user rejected or dismissed a candidate; dismissal must not be treated as completion.

## 4. Data sources and handling

| Source | Detection/handling | Creation rule |
|---|---|---|
| Existing reminders | Reconcile persisted reminders whose scheduled time is at least two hours in the past | Ask whether completed; link to the existing reminder |
| Existing alarms | Reconcile past scheduled alarms, including alarms whose delivery may have been missed during shutdown | Ask whether the associated task/action was completed; alarm-fired state alone is insufficient |
| SMS | Local scan for bill/service/payment/action phrases, dates and amounts | Candidate card; user confirmation required |
| Notifications | Local scan for actionable account/payment/delivery/service notices; distinguish promotional/informational content | Candidate card; user confirmation required |
| Calls | Identify missed calls and resolve known contacts using existing contact data | Ask whether the user returned/contacted the known caller; never assume a call-back occurred |
| User-created notes/tasks | Parse explicit user requests with deterministic local patterns | Show the extracted title/date/time for confirmation before saving when the request is ambiguous; after saving, follow up for completion |

For SMS, notifications, and calls, retain source row IDs and source type. Do not duplicate full source records. If a source record is deleted or unavailable, the Attention item should remain understandable and show that its original source is no longer available.

## 5. Follow-up behavior

- A past reminder/alarm becomes eligible for a confirmation prompt after the two-hour grace period.
- **Later** schedules another prompt one hour later.
- **Not done** asks the user for a new date/time. Do not guess or silently choose a new due date.
- If the user supplies a new time, show the proposed schedule and obtain confirmation before rescheduling.
- A random-time prompt may be used only for a user-approved follow-up/check-in window, with bounded frequency and quiet hours. Never randomize the original fixed deadline or repeatedly notify without a limit.
- Dismissing a popup, swiping a notification away, or not responding must not mark an item complete.
- Prevent duplicate prompts across app restarts/reboots using persisted follow-up state and stable item/source identifiers.
- Provide a visible Attention Center list so the workflow does not depend on a popup being noticed.

## 6. Deterministic local engine

No AI calls are required for:
- Keyword dictionaries and phrase matching.
- Regex extraction of dates, times, currency amounts, account/service terms, and sender identifiers.
- Basic message classification into actionable candidate vs informational/promotional.
- Contact matching for missed calls.
- Due-time reconciliation and follow-up scheduling.
- Deduplication, status transitions, and chat intent routing.

Classification must be conservative. A keyword match alone must not create an approved task. Ambiguous dates, missing context, uncertain sender identity, and possible promotional content should remain review candidates or be ignored rather than asserted as facts.

## 7. Chat question/command support

Add a small deterministic local intent/keyword route so users can ask about the Attention Center without requiring an AI provider. Initial supported intents should include:

- “What needs my attention?”
- “Show overdue reminders.”
- “Which past alarms need confirmation?”
- “Show pending tasks.”
- “Show bills and services I approved.”
- “Any missed calls I have not followed up?”
- “Show message candidates waiting for confirmation.”
- “Mark [task] done.”
- “Remind me later.”
- “Reschedule [task] to [date/time].”

Only perform state-changing commands after resolving the target item and applying the app's existing local-write confirmation/safety pattern. If the target is ambiguous, ask the user to choose; do not update multiple items by guesswork.

## 8. Proposed implementation structure

Names below are conceptual and must be reconciled with the actual source tree before coding.

- Attention domain models and explicit state-transition rules.
- Attention repository for reads/writes and source references.
- Deterministic classifier/parser for SMS and notification candidates.
- Reconciliation worker for past reminders/alarms and missed follow-ups.
- Follow-up scheduler/notification presenter.
- Attention Center Compose screen and ViewModel.
- Local chat intent parser/answer integration.
- Unit, Room, migration, scheduler, and UI regression tests.

Potential tables if the existing schema review supports them:
- attention_items
- attention_sources
- attention_followups
- attention_history
- attention_rules (only if configurable rules are needed)

Do not add personal fact/relationship tables in this version. Do not copy the existing reminder/alarm tables into a second source of truth.

## 9. Android 11 / ARMv7a engineering constraints

- Keep the implementation compatible with API 30 and the existing armeabi-v7a build target.
- Verify exact-alarm permission and Android 11 alarm behavior against the current manifest and scheduler before choosing a scheduling strategy.
- Use persisted reconciliation on app start/resume and boot recovery; do not rely on WorkManager or AlarmManager callbacks alone to prove an event was delivered.
- WorkManager is suitable for deferrable reconciliation, but it is not an exact-time alarm mechanism.
- Keep notification channels, runtime permissions, battery restrictions, and reboot behavior explicit.
- Use background dispatchers for database scans; never scan large message tables on the Compose/main thread.
- Preserve all existing reminder, alarm, Inbox, chat, and memory behavior.

## 10. Implementation phases and acceptance criteria

### Phase 0 — Source audit (completed before first code change)
Inspected the existing Room entities/DAO and version-7 migrations, notification listener and SMS receiver, SMS/call provider import, Inbox UI/ViewModel, MainActivity navigation, manifest permissions, and Robolectric regression tests. Existing capture paths already store notifications, SMS and calls in `pocketmind.db`; call import resolves contacts where permission is available. The app currently has no Attention-specific persistence or UI.

### Phase 1 — Data model and state transitions (foundation added; validation pending)
Added `attention_items` to the existing Room database with a unique source-type/source-ID index, review/approved/dismissed/completed states, and migration 7→8. Added a deterministic local classifier and source-linked candidate recorder. Initial review UI and approval/dismissal/completion actions are in place. Migration and full CI validation remain required before calling this phase complete.

### Phase 2 — Past reminder/alarm reconciliation (implemented; CI validation pending)
- Reconcile persisted, incomplete reminders and eligible one-shot alarms at app launch and resume.
- Only surface records at least two hours past their scheduled time; upcoming items stay in their existing scheduler.
- Preserve alarm/reminder notes and show them in the Attention card.
- Firing a reminder no longer marks its task completed. Firing an alarm records a separate fired timestamp before disabling its one-shot schedule.
- Provide Done, Not done/reschedule (explicit date/time confirmation), and Later (+1 hour) actions. Done is the only action that marks the linked reminder complete.
- Additive Room migration 9→10 stores fired timestamps and Attention source notes/defer times; existing personal-memory schema remains untouched.

### Phase 3 — SMS/notification review candidates
- Capture incoming SMS from saved contacts as review-only contact-message candidates, retaining the original SMS row as the source of truth.
- Resolve notification conversation titles against the user's saved contacts and capture matching contact notifications as review-only candidates.
- For payment/bill/action candidates, extract a contextual due date, explicit currency amount, and explicit HTTP(S) payment URL when present.
- Display sender, received date, message preview, due date, amount, and payment link in Attention Center. Links are opened only when the user taps them.
- Deduplicate the same SMS mirrored by the messaging app notification: compare normalized full message bodies across SMS/notification sources within a three-minute delivery window, while retaining distinct messages and the original source reference.
- Extend the existing Room database additively with nullable extraction fields; keep the original SMS/notification rows authoritative.
- Verify that promotional messages do not become payment tasks, extracted values remain candidates pending user approval, no inferred payment URL/date/amount is fabricated, and a mirrored SMS/notification creates only one Attention candidate.

### Phase 4 — Missed-call follow-up
Use existing call/contact data to identify missed calls from known contacts. Ask whether the user followed up. Unknown callers must remain explicitly unknown. Do not infer call-back completion.

### Phase 5 — Attention Center UI and chat intents
- The existing Attention Center displays pending user-created checklist tasks and lets the user tick them complete.
- Added a dedicated Tasks page with pending and completed sections and persistent checkboxes.
- Added the `attention_tasks` table in the existing `pocketmind.db` using additive Room migration 10→11. Task completion timestamps and prompt-count fields are persisted; the existing memory schema and reminder/alarm tables are unchanged.
- Chat recognizes only messages beginning with "make notes" or "make a note". It extracts text immediately after "for", splits conjunction/comma/semicolon-separated tasks, and stores each locally as a "Need to ..." checklist item.
- This command is deterministic and works without a DB session or AI provider. It does not create a timed reminder or a personal-memory fact.
- Random task check-ins are approved for 09:00–22:00 local device time. Each pending task receives two independently randomized notification prompts per day. Every task has its own notification with its full title, a dedicated Done action, and Android TextToSpeech read-aloud. Tapping the notification body opens the Tasks page; tapping Done completes only that task. Ignoring or dismissing a notification leaves its task pending. Completing a task cancels its remaining scheduled prompts; unchecking it schedules prompts again. Per-task alarms are rebuilt on app start, reboot, and time/time-zone changes.

### Phase 6 — Regression and release validation
Run unit tests, Room migration tests, Kotlin compilation, debug/release APK builds, and the configured ARMv7a/native-library checks. Review CI artifacts and logs. Physical Android 11 32-bit device checks remain a separate acceptance step; do not claim device validation from emulator/JVM CI.

## 11. Required test scenarios

- Reminder scheduled for the past by more than two hours appears once and asks for completion.
- Reminder less than two hours overdue does not appear yet.
- Future reminder/alarm never appears in the past-event confirmation list.
- Device powered off across the due time; after reboot and app reconciliation the past item is found.
- App process killed across the due time; reopening finds the past item.
- Alarm fired but associated task is unfinished; PocketMind asks rather than auto-completing.
- Done marks complete only after explicit user action.
- Later prompts again after one hour and survives app restart.
- Not done requires a new date/time; confirmed reschedule updates the existing item without duplication.
- SMS/notification mentioning a due date creates only a review candidate.
- Promotional message containing payment/date keywords does not silently create a task.
- Rejecting a candidate leaves no approved task.
- Approving a candidate creates one linked item and preserves source navigation.
- Missed call from a known contact prompts for follow-up; unknown caller is not assigned an identity.
- Chat queries and approved state-changing commands work with AI/network disabled.
- "Make a note for to work on this and read a book" creates two separate pending checklist tasks in the Tasks page and Attention Center; checking either task persists completion.
- Existing Saved Items memories and memory_save / memory_recall behavior remain unchanged.

## Current implementation notes
- Notifications and incoming SMS are classified locally when new source rows are inserted. A match creates a `REVIEW` candidate only; it never creates an approved task.
- Incoming SMS from a saved contact is recorded as a review-only contact-message candidate even when it has no payment keywords. Notification titles are treated as contact senders only when they exactly match a saved contact name and Contacts permission is available.
- Payment candidates now attempt deterministic extraction of due dates (contextual numeric/named dates and today/tomorrow), currency/explicit amounts, and explicit HTTP(S) URLs. Missing values remain empty; the parser does not invent them.
- Attention items retain the source row reference and a short preview; the full original SMS/notification remains in its existing source table. Cross-channel matching suppresses a second candidate when the same normalized message body appears in both SMS and notification records within three minutes. Sender and extracted payment fields are stored additively in `attention_items` via migration 8→9.
- Promotional phrases veto generic payment/date matches, while explicit service interruption/payment failure language remains reviewable.
- Missed calls create a callback candidate only when a contact name is known and the call is recent (24-hour capture window). Unknown callers are not assigned identities.
- Attention candidates store source IDs and a short already-sanitized preview; original source rows remain authoritative.
- The Attention Center exposes review, approved and completed message/scheduled items, plus pending user-created checklist tasks. The dedicated Tasks page shows pending and completed tasks with persistent checkboxes. Chat make-notes parsing is local and explicit. Each pending task receives two individually randomized alerts per day within 09:00–22:00 local time; each alert is a separate task-specific notification and is read aloud using Android TextToSpeech. The notification body opens the Tasks page, its Done action completes only that task, and ignoring/dismissing it leaves the task pending. Opening original Inbox sources and broader Attention chat intents remain pending.
- Existing personal-memory entity, save/recall tools and behavior are unchanged.

## 12. Explicit non-goals for this version

- No automatic structured fact/relationship conversion for personal information.
- No changes to the existing personal-memory schema or behavior.
- No AI dependency for attention collection, classification, scheduling, or state changes.
- No automatic approval of bill/payment tasks from message text.
- No automatic marking of reminders/tasks complete because an alarm rang or a notification was dismissed.
- No replacement of existing reminder/alarm scheduling or Inbox capture.
