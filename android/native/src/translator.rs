//! The loaded translator. The part all languages share stays when another pair of languages is used.

use std::path::Path;
use std::sync::{Mutex, PoisonError};

use tinytranslate::{SharedCore, TranslateOptions, Translator, ctrl_mask_for_locale};

struct Loaded {
    folder: String,
    from: String,
    to: String,
    translator: Translator,
}

static LOADED: Mutex<Option<Loaded>> = Mutex::new(None);

/// Translates `text` with the packs in `folder`. `locale` says how the language of the pack `to` is written ("zh-Hant").
pub fn translate(folder: &str, from: &str, to: &str, locale: &str, text: &str) -> Result<String, String> {
    // held to the end: one translation at a time, as each uses several cores
    let mut slot = LOADED.lock().unwrap_or_else(PoisonError::into_inner);
    let loaded = match slot.take() {
        Some(l) if l.folder == folder && l.from == from && l.to == to => l,
        other => load(folder, from, to, other)?,
    };
    let options = TranslateOptions { ctrl_mask: ctrl_mask_for_locale(locale), ..TranslateOptions::default() };
    let translated = loaded.translator.translate_with_options(text, options);
    *slot = Some(loaded);
    Ok(translated)
}

pub fn unload() {
    *LOADED.lock().unwrap_or_else(PoisonError::into_inner) = None;
}

fn load(folder: &str, from: &str, to: &str, before: Option<Loaded>) -> Result<Loaded, String> {
    let pack = |name: &str| Path::new(folder).join(format!("{name}.ttpack"));
    let core = match before {
        Some(l) if l.folder == folder => l.translator.core.clone(),
        _ => SharedCore::from_file(&pack("core"))?.into(),
    };
    let mut translator = Translator::load_with_core(core, pack(from), pack(&format!("{from}_in")), pack(to), pack(&format!("{to}_out")))?;
    translator.set_threads(crate::engine::threads());
    Ok(Loaded { folder: folder.into(), from: from.into(), to: to.into(), translator })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn missing_or_broken_packs_are_an_error() {
        assert!(translate("no/such/folder", "de", "en", "en", "Hallo").is_err());
        let folder = std::env::temp_dir().join("tinynotes-broken-packs");
        std::fs::create_dir_all(&folder).unwrap();
        for name in ["core", "de", "de_in", "en", "en_out"] {
            std::fs::write(folder.join(format!("{name}.ttpack")), b"TTPACK03 and nothing that belongs there").unwrap();
        }
        assert!(translate(folder.to_str().unwrap(), "de", "en", "en", "Hallo").is_err());
    }

    /// Needs core, en, de and fa (unpacked): TINYTRANSLATE_PACKS=<folder> cargo test -- --ignored
    #[test]
    #[ignore = "needs packs"]
    fn translates_between_languages() {
        let folder = std::env::var("TINYTRANSLATE_PACKS").unwrap();
        let to = |from: &str, to: &str, text: &str| translate(&folder, from, to, to, text).unwrap();
        assert!(to("de", "en", "Das Buch war gut.").to_lowercase().contains("book"));
        assert!(to("en", "de", "The book was good.").contains("Buch"));
        assert!(to("en", "fa", "The book was good.").contains("کتاب"));
        assert_eq!(to("en", "de", "  "), "");
        unload();
        assert!(to("fa", "de", "کتاب خوب بود.").contains("Buch"));
    }
}
