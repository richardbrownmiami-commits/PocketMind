# PocketMind Rust Presentation Dictionary

A standalone, offline Rust library for language presentation only. It does not replace PocketMind reply generation, AI providers, Kotlin/Android code, the database, tools, scheduling, permissions, or action handling.

## Current behavior

- Independent, versioned English (en), Hindi (hi), and Hinglish packs.
- Phrase dictionary with multiple alternatives for common greetings, status replies, cancellation, and conversation responses.
- Phrase matching ignores case, repeated whitespace, and punctuation differences. Only a complete known phrase is replaced.
- Vocabulary groups for greetings, attention, notifications, alarms, reminders, calls, SMS, inbox, search, permissions, tasks, privacy, and errors.
- Named templates include the existing reusable pack entries plus a source-derived catalogue of PocketMind's current chat replies and user-facing management statuses: greetings and social chat, local calls/SMS/notifications/Inbox/calculations, alarm and reminder prompts/confirmations, deck deletion flows, make-notes responses, online search, YMusic controls, and agent safety/provider fallback messages, automation editor validation and lifecycle statuses, provider/settings/storage/model-discovery statuses, and task notification labels, reminder/alarm management outcomes, saved-memory management outcomes, and scheduled-item notification fallback text, attention/task empty and confirmation states, activity timeline loading/error/empty states, management empty states, and Inbox permission-aware empty states, and agent tool progress/completion/failure statuses.
- The current catalogue contains 379 template IDs across English, Hindi, and Hinglish. Entries were built by inspecting existing Kotlin chat/reply, local lookup, notification, automation, attention, Inbox, management, settings, setup, and screen-presentation paths. English entries preserve source wording where applicable; translated packs retain matching IDs and placeholder names.
- Template placeholders such as {task}, {time}, {period}, {count}, and {fix} are substituted literally. Their values are not rewritten.
- Unknown/free-form text is returned byte-for-byte unchanged. This is not a general-purpose translator and does not invent translations.
- Local activity list/no-result templates do not append overall captured totals or capture-history date coverage. Explicit count templates and the Inbox summary template retain counts when the user requests those summaries; callers should pass an empty period for an implicit default window and a period only when the user asked for that date range.
- Candidate pack JSON can be validated before review. Validation does not install or persist a candidate.
- No network access, AI calls, Android dependencies, JNI bridge, or APK integration.

## Build and test

Run from this directory with Rust 1.75 or newer:

    cargo test
    cargo build --release

The library emits Rust (rlib) and shared-library (cdylib) artifacts. It is not wired into the Android APK; a separate, explicitly reviewed integration would be required to call it from PocketMind.

## Public API

- Language parsing: en, hi, hinglish
- present_text(language, text): replaces a complete known phrase; unknown text is unchanged.
- render_template(language, key, values): renders a selected template or returns None if required values are missing.
- vocabulary(language, group): reads a vocabulary group.
- vocabulary_groups(language): lists vocabulary group IDs.
- phrase_keys(language): lists exact phrase keys.
- template_keys(language): lists template IDs.
- validate_pack_json(language, json): validates candidate pack structure before human review.

## Language pack shape

Each JSON pack uses schema version 1 and contains three maps: phrases, vocabulary, and templates. The three bundled languages are intended to keep matching keys so the same presentation identifiers are available in each language. Each entry has one or more non-empty variants. All three packs currently contain 379 template IDs with matching keys. Coverage also includes manual automation outcomes, automation editor validation and lifecycle statuses, automation schedule notifications, Daily Briefing notification summaries and failure states, provider connection and model-discovery statuses, storage/cache outcomes, task notification labels, and on-device caller-purpose classification/evidence labels. Additional entries cover unread-only SMS and notification counts, Inbox permission guidance, alarm confirmation fallback, localized deck item kinds, scheduled/task/background notifications, automation editor and execution states, Attention Center actions and empty states, Inbox status and import feedback, management dialogs, settings/provider feedback, setup guidance, and chat card/status copy.

## Future pack updates

An AI/API updater can propose new pack JSON, then pass it through validate_pack_json. The host updater should keep candidate packs separate from active packs, require review/approval, version every accepted update, and retain rollback copies. This crate deliberately contains no updater or network client.
