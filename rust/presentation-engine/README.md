# PocketMind Rust Presentation Dictionary

A standalone, offline Rust library for language presentation only. It does not replace PocketMind reply generation, AI providers, Kotlin/Android code, the database, tools, scheduling, permissions, or action handling.

## Current behavior

- Independent, versioned English (en), Hindi (hi), and Hinglish packs.
- Phrase dictionary with multiple alternatives for common greetings, status replies, cancellation, and conversation responses.
- Phrase matching ignores case, repeated whitespace, and punctuation differences. Only a complete known phrase is replaced.
- Vocabulary groups for greetings, attention, notifications, alarms, reminders, calls, SMS, inbox, search, permissions, tasks, privacy, and errors.
- Named templates for alarms, reminders, inbox summaries, calls, SMS, notifications, permission guidance, search results, deletion confirmations, calculations, provider errors, and other common reply types.
- Template placeholders such as {task}, {time}, {period}, {count}, and {fix} are substituted literally. Their values are not rewritten.
- Unknown/free-form text is returned byte-for-byte unchanged. This is not a general-purpose translator and does not invent translations.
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

Each JSON pack uses schema version 1 and contains three maps: phrases, vocabulary, and templates. The three bundled languages are tested for matching keys so the same reply identifiers are available in each language. Each entry has one or more non-empty variants.

## Future pack updates

An AI/API updater can propose new pack JSON, then pass it through validate_pack_json. The host updater should keep candidate packs separate from active packs, require review/approval, version every accepted update, and retain rollback copies. This crate deliberately contains no updater or network client.
