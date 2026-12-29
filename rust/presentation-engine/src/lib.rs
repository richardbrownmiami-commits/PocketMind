//! Standalone language presentation library.
//! This crate never generates replies, calls providers, accesses Android APIs,
//! or changes PocketMind data/actions. Unknown free-form text is preserved.

use serde::Deserialize;
use std::collections::{BTreeMap, HashMap};
use std::fmt;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::OnceLock;

static VARIANT_CURSOR: AtomicUsize = AtomicUsize::new(0);
static PACKS: OnceLock<HashMap<Language, Pack>> = OnceLock::new();

#[derive(Clone, Copy, Debug, Eq, Hash, PartialEq)]
pub enum Language {
    English,
    Hindi,
    Hinglish,
}

impl Language {
    pub const ALL: [Language; 3] = [Language::English, Language::Hindi, Language::Hinglish];

    pub fn code(self) -> &'static str {
        match self {
            Self::English => "en",
            Self::Hindi => "hi",
            Self::Hinglish => "hinglish",
        }
    }

    fn embedded_json(self) -> &'static str {
        match self {
            Self::English => include_str!("../packs/en.json"),
            Self::Hindi => include_str!("../packs/hi.json"),
            Self::Hinglish => include_str!("../packs/hinglish.json"),
        }
    }
}

impl std::str::FromStr for Language {
    type Err = PackError;

    fn from_str(value: &str) -> Result<Self, Self::Err> {
        match value.trim().to_ascii_lowercase().as_str() {
            "en" | "english" => Ok(Self::English),
            "hi" | "hindi" => Ok(Self::Hindi),
            "hinglish" | "hi-en" => Ok(Self::Hinglish),
            _ => Err(PackError::UnknownLanguage(value.to_owned())),
        }
    }
}

#[derive(Debug, Clone, Eq, PartialEq)]
pub enum PackError {
    UnknownLanguage(String),
    InvalidJson(String),
    UnsupportedSchema(u32),
    EmptySection(&'static str),
    EmptyVariants(String),
    InvalidTemplate(String),
}

impl fmt::Display for PackError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::UnknownLanguage(value) => write!(f, "unsupported language: {value}"),
            Self::InvalidJson(message) => write!(f, "invalid language pack JSON: {message}"),
            Self::UnsupportedSchema(version) => write!(f, "unsupported language pack schema: {version}"),
            Self::EmptySection(section) => write!(f, "language pack section is empty: {section}"),
            Self::EmptyVariants(key) => write!(f, "language pack entry has no variants: {key}"),
            Self::InvalidTemplate(key) => write!(f, "invalid template: {key}"),
        }
    }
}

impl std::error::Error for PackError {}

#[derive(Debug, Deserialize)]
struct Pack {
    schema_version: u32,
    phrases: BTreeMap<String, Vec<String>>,
    vocabulary: BTreeMap<String, Vec<String>>,
    templates: BTreeMap<String, Vec<String>>,
}

fn parse_pack(raw: &str) -> Result<Pack, PackError> {
    let mut pack: Pack = serde_json::from_str(raw)
        .map_err(|error| PackError::InvalidJson(error.to_string()))?;
    let mut normalized_phrases = BTreeMap::new();
    for (key, variants) in std::mem::take(&mut pack.phrases) {
        let normalized = normalize_phrase(&key);
        if normalized.is_empty() || normalized_phrases.insert(normalized.clone(), variants).is_some() {
            return Err(PackError::InvalidJson(format!("empty or duplicate normalized phrase key: {normalized}")));
        }
    }
    pack.phrases = normalized_phrases;
    if pack.schema_version != 1 {
        return Err(PackError::UnsupportedSchema(pack.schema_version));
    }
    if pack.phrases.is_empty() {
        return Err(PackError::EmptySection("phrases"));
    }
    if pack.vocabulary.is_empty() {
        return Err(PackError::EmptySection("vocabulary"));
    }
    if pack.templates.is_empty() {
        return Err(PackError::EmptySection("templates"));
    }
    for (key, variants) in pack.phrases.iter()
        .chain(pack.vocabulary.iter())
        .chain(pack.templates.iter())
    {
        if variants.is_empty() || variants.iter().any(|value| value.trim().is_empty()) {
            return Err(PackError::EmptyVariants(key.clone()));
        }
    }
    for (key, variants) in &pack.templates {
        for template in variants {
            validate_template(key, template)?;
        }
    }
    Ok(pack)
}

fn validate_template(key: &str, template: &str) -> Result<(), PackError> {
    let mut rest = template;
    while let Some(open) = rest.find('{') {
        let after_open = &rest[open + 1..];
        let close = after_open.find('}').ok_or_else(|| PackError::InvalidTemplate(key.to_owned()))?;
        let name = &after_open[..close];
        if name.is_empty() || !name.chars().all(|c| c.is_ascii_alphanumeric() || c == '_') {
            return Err(PackError::InvalidTemplate(key.to_owned()));
        }
        rest = &after_open[close + 1..];
    }
    if rest.contains('}') {
        return Err(PackError::InvalidTemplate(key.to_owned()));
    }
    Ok(())
}

fn embedded_packs() -> &'static HashMap<Language, Pack> {
    PACKS.get_or_init(|| {
        Language::ALL.into_iter().map(|language| {
            let pack = parse_pack(language.embedded_json())
                .expect("bundled PocketMind language pack must be valid");
            (language, pack)
        }).collect()
    })
}

/// Validate a candidate pack before an updater or maintainer reviews it.
/// Validation never installs or persists the candidate.
pub fn validate_pack_json(_language: Language, raw_json: &str) -> Result<(), PackError> {
    parse_pack(raw_json).map(|_| ())
}

/// Translate only a complete known phrase. Matching is case-insensitive and
/// trims surrounding whitespace. Punctuation remains part of the dictionary key.
/// Unknown text is returned byte-for-byte unchanged.
pub fn present_text(language: Language, source_text: &str) -> String {
    let normalized = normalize_phrase(source_text);
    let Some(variants) = embedded_packs().get(&language)
        .and_then(|pack| pack.phrases.get(&normalized))
    else {
        return source_text.to_owned();
    };
    choose_variant(variants).clone()
}

/// Render a named template with caller-supplied values.
/// Returns None for unknown keys or missing/malformed placeholders.
pub fn render_template(
    language: Language,
    key: &str,
    values: &BTreeMap<String, String>,
) -> Option<String> {
    let variants = embedded_packs().get(&language)?.templates.get(key)?;
    substitute(choose_variant(variants), values)
}

/// Read one vocabulary group. Bundled data has process lifetime.
pub fn vocabulary(language: Language, group: &str) -> Option<&'static [String]> {
    embedded_packs().get(&language)?.vocabulary.get(group).map(Vec::as_slice)
}

/// List exact-phrase keys for previews and pack-review tooling.
pub fn phrase_keys(language: Language) -> Vec<&'static str> {
    embedded_packs().get(&language)
        .map(|pack| pack.phrases.keys().map(String::as_str).collect())
        .unwrap_or_default()
}

/// List vocabulary group names for previews and pack-review tooling.
pub fn vocabulary_groups(language: Language) -> Vec<&'static str> {
    embedded_packs().get(&language)
        .map(|pack| pack.vocabulary.keys().map(String::as_str).collect())
        .unwrap_or_default()
}

/// List template keys for previews and pack-review tooling.
pub fn template_keys(language: Language) -> Vec<&'static str> {
    embedded_packs().get(&language)
        .map(|pack| pack.templates.keys().map(String::as_str).collect())
        .unwrap_or_default()
}

fn normalize_phrase(value: &str) -> String {
    value
        .chars()
        .flat_map(char::to_lowercase)
        .map(|character| {
            if character.is_alphanumeric() { character } else { ' ' }
        })
        .collect::<String>()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

fn choose_variant(variants: &[String]) -> &String {
    let index = VARIANT_CURSOR.fetch_add(1, Ordering::Relaxed);
    &variants[index % variants.len()]
}

fn substitute(template: &str, values: &BTreeMap<String, String>) -> Option<String> {
    let mut output = String::with_capacity(template.len());
    let mut rest = template;
    while let Some(open) = rest.find('{') {
        output.push_str(&rest[..open]);
        let after_open = &rest[open + 1..];
        let close = after_open.find('}')?;
        let key = &after_open[..close];
        output.push_str(values.get(key)?);
        rest = &after_open[close + 1..];
    }
    if rest.contains('}') {
        return None;
    }
    output.push_str(rest);
    Some(output)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn all_embedded_packs_load_and_share_template_keys() {
        let expected_phrases = phrase_keys(Language::English);
        let expected_vocabulary = vocabulary_groups(Language::English);
        let expected_templates = template_keys(Language::English);
        assert!(!expected_phrases.is_empty());
        assert!(!expected_vocabulary.is_empty());
        assert!(!expected_templates.is_empty());
        for language in Language::ALL {
            let pack = embedded_packs().get(&language).unwrap();
            assert_eq!(pack.schema_version, 1);
            assert_eq!(phrase_keys(language), expected_phrases);
            assert_eq!(vocabulary_groups(language), expected_vocabulary);
            assert_eq!(template_keys(language), expected_templates);
            assert!(pack.phrases.values().all(|items| !items.is_empty()));
            assert!(pack.vocabulary.values().all(|items| !items.is_empty()));
        }
    }

    #[test]
    fn known_phrases_use_the_selected_language() {
        let hindi = present_text(Language::Hindi, "hello");
        assert!(["नमस्ते!", "नमस्कार!", "आपका स्वागत है!"].contains(&hindi.as_str()));
        let hinglish = present_text(Language::Hinglish, "hello");
        assert!(["Namaste!", "Hello ji!", "Hi! Kaise help kar sakta hoon?"].contains(&hinglish.as_str()));
        let english = present_text(Language::English, "hello");
        assert!(["Hello!", "Hi there!", "Good to see you!"].contains(&english.as_str()));
    }

    #[test]
    fn known_phrase_matching_ignores_case_punctuation_and_extra_spaces() {
        let output = present_text(Language::Hindi, "  HELLO!!!  ");
        assert!(["नमस्ते!", "नमस्कार!", "आपका स्वागत है!"].contains(&output.as_str()));
    }

    #[test]
    fn unknown_free_form_text_is_preserved_exactly() {
        let unknown = "A provider wrote a sentence not found in the dictionary.";
        assert_eq!(present_text(Language::Hindi, unknown), unknown);
    }

    #[test]
    fn templates_keep_dynamic_values_unchanged() {
        let values = BTreeMap::from([
            ("task".to_owned(), "Doctor appointment".to_owned()),
            ("time".to_owned(), "7:30 PM".to_owned()),
        ]);
        for language in Language::ALL {
            let rendered = render_template(language, "reminder.created", &values).unwrap();
            assert!(rendered.contains("Doctor appointment"));
            assert!(rendered.contains("7:30 PM"));
        }
    }

    #[test]
    fn missing_template_values_fail_closed() {
        assert!(render_template(Language::Hindi, "alarm.created", &BTreeMap::new()).is_none());
    }

    #[test]
    fn every_template_renders_with_the_documented_dynamic_fields() {
        let values = BTreeMap::from([
            ("task".to_owned(), "Example task".to_owned()),
            ("time".to_owned(), "8:15 PM".to_owned()),
            ("period".to_owned(), "today".to_owned()),
            ("coverage".to_owned(), "Some sources may be unavailable.".to_owned()),
            ("summary".to_owned(), "Inbox summary.".to_owned()),
            ("battery".to_owned(), "18".to_owned()),
            ("calls".to_owned(), "3".to_owned()),
            ("sms".to_owned(), "4".to_owned()),
            ("unread_sms".to_owned(), "2".to_owned()),
            ("notifications".to_owned(), "5".to_owned()),
            ("unread_notifications".to_owned(), "1".to_owned()),
            ("source".to_owned(), "SMS".to_owned()),
            ("fix".to_owned(), "Enable SMS access in Settings.".to_owned()),
            ("title".to_owned(), "Doctor visit".to_owned()),
            ("kind".to_owned(), "reminder".to_owned()),
            ("reason".to_owned(), "Please check the time.".to_owned()),
            ("answer".to_owned(), "42".to_owned()),
            ("count".to_owned(), "2".to_owned()),
            ("item".to_owned(), "calls".to_owned()),
            ("prefix".to_owned(), "No — ".to_owned()),
            ("count_label".to_owned(), "3 calls".to_owned()),
            ("breakdown".to_owned(), "Breakdown: [INCOMING] 2. ".to_owned()),
            ("latest".to_owned(), "Most recent: 10:30 AM. ".to_owned()),
            ("window".to_owned(), "Time range: today. ".to_owned()),
            ("suffix".to_owned(), " Showing 1 of 3 matching items.".to_owned()),
            ("action".to_owned(), "reminder".to_owned()),
            ("date".to_owned(), "tomorrow".to_owned()),
            ("action_title".to_owned(), "Reminder".to_owned()),
            ("task_line".to_owned(), "☐ Example task".to_owned()),
            ("when".to_owned(), "8:15 PM".to_owned()),
            ("notes_line".to_owned(), "Notes: example notes.\n".to_owned()),
            ("items".to_owned(), "1. Example item".to_owned()),
            ("tasks".to_owned(), "☐ Example task".to_owned()),
            ("service".to_owned(), "YMusicService".to_owned()),
            ("error_type".to_owned(), "IllegalStateException".to_owned()),
            ("controls".to_owned(), "play, pause".to_owned()),
            ("playback".to_owned(), "playing".to_owned()),
            ("artist_suffix".to_owned(), " by Example Artist.".to_owned()),
            ("sections".to_owned(), "Upcoming alarms & reminders".to_owned()),
            ("index".to_owned(), "1".to_owned()),
            ("icon".to_owned(), "⏰".to_owned()),
            ("sender".to_owned(), " · Example sender".to_owned()),
            ("state".to_owned(), "Needs attention".to_owned()),
            ("status".to_owned(), "completed".to_owned()),
            ("detail".to_owned(), " · example detail".to_owned()),
            ("preview".to_owned(), "\\n   Example preview".to_owned()),
            ("category".to_owned(), "Reminder".to_owned()),
            ("sources".to_owned(), "SMS, Calls".to_owned()),
            ("size".to_owned(), "1.2 MB".to_owned()),
            ("fixes".to_owned(), "Allow the required permissions.".to_owned()),
            ("tool".to_owned(), "recent calls".to_owned()),
        ]);
        for language in Language::ALL {
            for key in template_keys(language) {
                assert!(render_template(language, key, &values).is_some(), "template {key} failed for {}", language.code());
            }
        }
    }

    #[test]
    fn candidate_pack_validation_rejects_normalized_duplicate_phrase_keys() {
        let duplicate = r#"{"schema_version":1,"phrases":{"Hello!":["one"]," hello ":["two"]},"vocabulary":{"x":["x"]},"templates":{"x":["x"]}}"#;
        assert!(validate_pack_json(Language::English, duplicate).is_err());
    }

    #[test]
    fn candidate_pack_validation_rejects_bad_schema_and_empty_variants() {
        let bad_schema = r#"{"schema_version":2,"phrases":{"x":["x"]},"vocabulary":{"x":["x"]},"templates":{"x":["x"]}}"#;
        let empty_variants = r#"{"schema_version":1,"phrases":{"x":[]},"vocabulary":{"x":["x"]},"templates":{"x":["x"]}}"#;
        assert!(validate_pack_json(Language::English, bad_schema).is_err());
        assert!(validate_pack_json(Language::English, empty_variants).is_err());
    }
}
