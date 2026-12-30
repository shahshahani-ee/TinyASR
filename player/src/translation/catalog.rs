//! What tinytranslate can translate, and the parts it needs for it.

use std::sync::LazyLock;

use serde::{Deserialize, Serialize};

#[derive(Debug, Deserialize)]
pub struct Catalog {
    /// The commit of the tinytranslate repository the parts are taken from.
    pub commit: String,
    /// Needed for every language.
    pub core: Pack,
    pub languages: Vec<Language>,
}

/// A part of the model.
#[derive(Clone, Debug, Deserialize)]
pub struct Pack {
    pub id: String,
    /// Size of the download (gzip).
    pub bytes: u64,
    /// Git blob hash of the download.
    pub blob: String,
}

#[derive(Debug, Deserialize)]
pub struct Language {
    pub code: String,
    pub name: String,
    pub native: String,
    /// Other codes for it.
    pub aliases: Vec<String>,
    /// Ways to write it, of which the first is the usual one. Empty if there is only one.
    pub variants: Vec<Variant>,
    /// Needed to read it and to write it.
    pub words: Pack,
    pub reads: Pack,
    pub writes: Pack,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
pub struct Variant {
    pub code: String,
    pub name: String,
}

pub static CATALOG: LazyLock<Catalog> = LazyLock::new(|| {
    serde_json::from_str(include_str!("../../assets/translation.json"))
        .expect("assets/translation.json is valid")
});

impl Catalog {
    /// The language of "de", "ger", "de-AT", "sr_latn"…
    pub fn language(&self, code: &str) -> Option<&Language> {
        let base = code.split(['-', '_']).next()?.to_ascii_lowercase();
        self.languages
            .iter()
            .find(|l| l.code == base || l.aliases.contains(&base))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn catalog_is_complete() {
        assert_eq!(CATALOG.languages.len(), 82);
        assert_eq!(CATALOG.commit.len(), 40);
        let packs = CATALOG
            .languages
            .iter()
            .flat_map(|l| [&l.words, &l.reads, &l.writes]);
        for p in packs.chain([&CATALOG.core]) {
            assert!(p.bytes > 1_000_000, "{}", p.id);
            assert!(
                p.blob.len() == 40 && p.blob.bytes().all(|b| b.is_ascii_hexdigit()),
                "{}",
                p.id
            );
        }
    }

    #[test]
    fn languages_are_found_by_any_of_their_codes() {
        let code = |c| CATALOG.language(c).map(|l| l.code.as_str());
        for (given, found) in [
            ("en", "en"),
            ("ger", "de"),
            ("DEU", "de"),
            ("pt-BR", "pt"),
            ("sr_latn", "sr"),
            ("zh-Hant", "zh"),
            ("fas", "fa"),
            ("no-Bokmål", "no"),
        ] {
            assert_eq!(code(given), Some(found), "{given}");
        }
        assert_eq!(code("und"), None);
        assert_eq!(code(""), None);
    }

    #[test]
    fn every_language_that_is_recognized_can_be_translated() {
        for model in &speech::catalog::CATALOG.models {
            for lang in &model.langs {
                assert!(CATALOG.language(&lang.code).is_some(), "{}", lang.code);
            }
        }
    }
}
