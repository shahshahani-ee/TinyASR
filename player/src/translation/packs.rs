//! The parts of the model on this PC: fetching them, and making a translator of them.

use std::path::PathBuf;
use std::sync::atomic::AtomicBool;
use std::sync::{Arc, Mutex};

use speech::download::Download;
use speech::engine::threads;
use speech::error::{Error, Result, lock};
use tinytranslate::{SharedCore, TranslateOptions, Translator, ctrl_mask_for_locale};

use super::catalog::{CATALOG, Language, Pack};

/// Where a translation leads: a language and the way it is written.
#[derive(Clone, Copy)]
pub struct Target {
    pub language: &'static Language,
    variant: u16,
}

impl Target {
    pub fn of(code: &str) -> Result<Target> {
        let language = CATALOG
            .language(code)
            .ok_or_else(|| Error::UnknownModel(code.into()))?;
        Ok(Target {
            language,
            variant: ctrl_mask_for_locale(code),
        })
    }
}

/// A loaded pair of languages.
pub struct Pair {
    from: &'static str,
    to: &'static str,
    /// Used by one job at a time; one that was stopped may still finish its sentence.
    translator: Mutex<Translator>,
}

impl Pair {
    pub fn translate(&self, text: &str, target: Target) -> String {
        let options = TranslateOptions {
            ctrl_mask: target.variant,
            ..TranslateOptions::default()
        };
        lock(&self.translator).translate_with_options(text, options)
    }
}

pub struct Packs {
    dir: PathBuf,
    base_url: String,
    /// Held while something is fetched, so that no two write to one file.
    fetching: Mutex<()>,
    /// The pair used last.
    loaded: Mutex<Option<Arc<Pair>>>,
}

fn total(packs: &[&Pack]) -> u64 {
    packs.iter().map(|p| p.bytes).sum()
}

impl Packs {
    pub fn new(data_dir: PathBuf) -> Packs {
        let base_url = format!(
            "https://raw.githubusercontent.com/dkaraush/tinytranslate/{}/models",
            CATALOG.commit
        );
        Packs {
            dir: data_dir.join("translation"),
            base_url,
            fetching: Mutex::default(),
            loaded: Mutex::default(),
        }
    }

    fn path(&self, pack: &Pack) -> PathBuf {
        self.dir.join(format!("{}.ttpack", pack.id))
    }

    fn missing<'a>(&self, packs: impl IntoIterator<Item = &'a Pack>) -> Vec<&'a Pack> {
        packs
            .into_iter()
            .filter(|p| !self.path(p).is_file())
            .collect()
    }

    /// What must be downloaded (bytes) to translate into `to`, not counting what the language it is from needs.
    pub fn missing_for(&self, to: &Language) -> u64 {
        total(&self.missing([&CATALOG.core, &to.words, &to.writes]))
    }

    fn missing_between(
        &self,
        from: &'static Language,
        to: &'static Language,
    ) -> Vec<&'static Pack> {
        self.missing([
            &CATALOG.core,
            &from.words,
            &from.reads,
            &to.words,
            &to.writes,
        ])
    }

    pub fn missing_bytes(&self, from: &'static Language, to: &'static Language) -> u64 {
        total(&self.missing_between(from, to))
    }

    /// Downloads what is missing; `progress` gets the bytes of it that are there so far.
    pub fn fetch(
        &self,
        from: &'static Language,
        to: &'static Language,
        cancel: &AtomicBool,
        mut progress: impl FnMut(u64),
    ) -> Result<()> {
        let _fetching = lock(&self.fetching);
        let mut before = 0;
        for pack in self.missing_between(from, to) {
            let url = format!("{}/{}.ttpack.gz", self.base_url, pack.id);
            let download = Download {
                url: &url,
                bytes: pack.bytes,
                blob: &pack.blob,
            };
            download.run(&self.path(pack), cancel, |bytes| progress(before + bytes))?;
            before += pack.bytes;
        }
        Ok(())
    }

    pub fn load(&self, from: &'static Language, to: &'static Language) -> Result<Arc<Pair>> {
        let mut loaded = lock(&self.loaded);
        if let Some(pair) = &*loaded
            && (pair.from, pair.to) == (from.code.as_str(), to.code.as_str())
        {
            return Ok(pair.clone());
        }
        let bad = |e: String| {
            Error::Recognizer(format!(
                "The translator for these languages couldn't be loaded ({e})."
            ))
        };
        let core = match &*loaded {
            Some(pair) => lock(&pair.translator).core.clone(),
            None => Arc::new(SharedCore::from_file(self.path(&CATALOG.core)).map_err(bad)?),
        };
        let mut translator = Translator::load_with_core(
            core,
            self.path(&from.words),
            self.path(&from.reads),
            self.path(&to.words),
            self.path(&to.writes),
        )
        .map_err(bad)?;
        translator.set_threads(threads());
        let pair = Arc::new(Pair {
            from: &from.code,
            to: &to.code,
            translator: Mutex::new(translator),
        });
        *loaded = Some(pair.clone());
        Ok(pair)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_what_is_not_there_is_downloaded() {
        let dir = tempfile::tempdir().unwrap();
        let packs = Packs::new(dir.path().into());
        let [en, de, fr] = ["en", "de", "fr"].map(|c| CATALOG.language(c).unwrap());
        assert_eq!(packs.missing_between(en, de).len(), 5);
        std::fs::create_dir_all(dir.path().join("translation")).unwrap();
        for pack in packs.missing_between(en, de) {
            std::fs::write(packs.path(pack), "x").unwrap();
        }
        assert_eq!(packs.missing_bytes(en, de), 0);
        assert_eq!(
            packs.missing_bytes(en, fr),
            fr.words.bytes + fr.writes.bytes
        );
        // its words are there already, from having been translated from
        assert_eq!(packs.missing_for(en), en.writes.bytes);
        assert_eq!(packs.missing_for(de), 0);
    }

    #[test]
    fn unusable_parts_are_an_error() {
        let dir = tempfile::tempdir().unwrap();
        let packs = Packs::new(dir.path().into());
        let [en, de] = ["en", "de"].map(|c| CATALOG.language(c).unwrap());
        assert!(packs.load(en, de).is_err());
    }

    #[test]
    fn a_target_may_name_a_way_of_writing() {
        assert_eq!(Target::of("zh").unwrap().variant, 0);
        let traditional = Target::of("zh-Hant").unwrap();
        assert_eq!(traditional.language.code, "zh");
        assert_ne!(traditional.variant, 0);
        assert!(Target::of("tlh").is_err());
        // each that is offered is known to tinytranslate
        for language in &CATALOG.languages {
            for (i, v) in language.variants.iter().enumerate() {
                let target = Target::of(&v.code).unwrap();
                assert_eq!(target.language.code, language.code);
                assert_eq!(target.variant == 0, i == 0, "{}", v.code);
            }
        }
    }
}
