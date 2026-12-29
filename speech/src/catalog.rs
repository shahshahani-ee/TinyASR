//! The models tinyasr publishes: which languages each has, and what its download must look like.

use std::sync::LazyLock;

use serde::{Deserialize, Serialize};

#[derive(Debug, Deserialize)]
pub struct Catalog {
    /// The commit of the tinyasr repository the models are taken from.
    pub commit: String,
    pub models: Vec<Model>,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
pub struct Model {
    pub id: String,
    /// Size of the download (gzip).
    pub bytes: u64,
    /// Git blob hash of the download.
    #[serde(skip_serializing)]
    pub blob: String,
    pub langs: Vec<Lang>,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
pub struct Lang {
    pub code: String,
    pub name: String,
    pub native: String,
    pub variant: Option<String>,
}

pub static CATALOG: LazyLock<Catalog> =
    LazyLock::new(|| serde_json::from_str(include_str!("../assets/catalog.json")).expect("assets/catalog.json is valid"));

/// "uz-Cyrl", "sr_latn" → "uz", "sr"
fn base(code: &str) -> &str {
    code.split(['-', '_']).next().unwrap_or(code)
}

impl Catalog {
    pub fn model(&self, id: &str) -> Option<&Model> {
        self.models.iter().find(|m| m.id == id)
    }

    /// One code for each spoken language. Spelling variants sound the same, so only the first can be detected.
    pub fn detectable(&self) -> Vec<&str> {
        let mut codes: Vec<&str> = Vec::new();
        for lang in self.models.iter().flat_map(|m| &m.langs) {
            if !codes.iter().any(|c| base(c) == base(&lang.code)) {
                codes.push(&lang.code);
            }
        }
        codes
    }

    /// The model to recognize `code` with: an installed one if possible, else the one most dedicated to it.
    pub fn model_for(&self, code: &str, installed: impl Fn(&str) -> bool) -> Option<&Model> {
        self.models
            .iter()
            .filter(|m| m.langs.iter().any(|l| l.code == code))
            .min_by_key(|m| (!installed(&m.id), m.langs.len()))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn catalog_is_complete() {
        assert!(CATALOG.models.len() >= 37);
        for m in &CATALOG.models {
            assert!(!m.langs.is_empty() && m.bytes > 1_000_000, "{}", m.id);
            assert!(m.blob.len() == 40 && m.blob.bytes().all(|b| b.is_ascii_hexdigit()), "{}", m.id);
        }
        assert_eq!(CATALOG.commit.len(), 40);
    }

    #[test]
    fn detects_each_spoken_language_once() {
        let codes = CATALOG.detectable();
        assert!(codes.contains(&"en") && codes.contains(&"uz-Latn") && codes.contains(&"sr"));
        assert!(!codes.contains(&"uz-Cyrl") && !codes.contains(&"sr_latn") && !codes.contains(&"ar-EG"));
        assert_eq!(codes.iter().filter(|c| **c == "bn").count(), 1);
    }

    #[test]
    fn prefers_an_installed_model_then_the_dedicated_one() {
        assert_eq!(CATALOG.model_for("bn", |_| false).unwrap().id, "bn");
        assert_eq!(CATALOG.model_for("bn", |id| id.starts_with("gu-")).unwrap().id, "gu-bn-pa-si-or-as");
        assert!(CATALOG.model_for("tlh", |_| true).is_none());
    }
}
