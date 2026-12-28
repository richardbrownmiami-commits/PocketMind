# PocketMind Rust Presentation Dictionary

A standalone, offline Rust library for language presentation only. It does not replace PocketMind reply generation, AI providers, Kotlin/Android code, the database, tools, scheduling, permissions, or action handling.

## Current behavior

- Independent, versioned English (en), Hindi (hi), and Hinglish packs.
- Vocabulary groups for greetings, attention, notifications, alarms, reminders, and reassurance.
- Exact-phrase dictionary lookup with wording variants.
- Named templates with literal placeholders such as {task} and {time}.
- Unknown/free-form text is returned unchanged. This is not a general-purpose translator.
- Candidate pack JSON can be validated before review. Validation does not install or persist a candidate.
- No network access, AI calls, Android dependencies, JNI bridge, or APK integration.

## Build and test

Run from this directory with Rust 1.75 or newer:

    cargo test
    cargo build --release

The library emits Rust (rlib) and shared-library (cdylib) artifacts. It is not wired into the Android APK; a separate, explicitly reviewed integration would be required to call it from PocketMind.

## Public API

- Language parsing: en, hi, hinglish
- present_text(language, text): translates only a complete, known phrase; unknown text is unchanged.
- render_template(language, key, values): renders a selected template or returns None if required values are missing.
- vocabulary(language, group): reads a vocabulary group.
- template_keys(language): lists available template IDs.
- validate_pack_json(language, json): validates candidate pack structure before human review.

Template placeholders are substituted literally. Dynamic values such as task names and times are not modified by the engine.

## Future pack updates

An AI/API updater can propose new pack JSON, then pass it through validate_pack_json. The host updater should keep candidate packs separate from active packs, require review/approval, version every accepted update, and retain rollback copies. This crate deliberately contains no updater or network client.
