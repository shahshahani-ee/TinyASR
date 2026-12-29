//! The languages on this PC: which there are, fetching and removing them, and the engine that uses them.

use std::collections::HashMap;
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};

use serde::{Deserialize, Serialize};

use crate::catalog::{CATALOG, Model};
use crate::engine::{Detected, Engine};
use crate::error::{Error, Result, lock};
use crate::store::Store;

/// Below this, a detected language is as likely wrong as right (measured by tinyasr's authors).
const SURE: f32 = 0.4;
/// Progress reports of a download come at least this many bytes apart.
const PROGRESS_STEP: u64 = 256 << 10;

#[derive(Clone, Debug, Deserialize, PartialEq, Serialize)]
pub struct Language {
    pub model: String,
    pub code: String,
}

#[derive(Serialize)]
pub struct LibraryModel {
    #[serde(flatten)]
    model: &'static Model,
    installed: bool,
}

#[derive(Clone, Serialize)]
#[serde(tag = "type", rename_all = "lowercase")]
pub enum DownloadEvent {
    Progress { model: String, bytes: u64 },
    Done { model: String },
    Cancelled { model: String },
    Failed { model: String, message: String },
}

pub struct Library {
    pub store: Store,
    pub engine: Engine,
    downloads: Mutex<HashMap<String, Arc<AtomicBool>>>,
}

pub fn known(id: &str) -> Result<&'static Model> {
    CATALOG.model(id).ok_or_else(|| Error::UnknownModel(id.into()))
}

impl Library {
    pub fn new(store: Store) -> Library {
        Library { store, engine: Engine::default(), downloads: Mutex::default() }
    }

    pub fn list(&self) -> Vec<LibraryModel> {
        CATALOG.models.iter().map(|model| LibraryModel { model, installed: self.store.installed(&model.id) }).collect()
    }

    /// Downloads a model on a thread of its own, unless that is already going on.
    pub fn download(self: &Arc<Self>, id: &str, report: impl Fn(DownloadEvent) + Send + 'static) -> Result<()> {
        let model = known(id)?;
        let cancel = Arc::new(AtomicBool::new(false));
        {
            let mut downloads = lock(&self.downloads);
            match downloads.get(&model.id) {
                Some(cancelled) if cancelled.load(Ordering::Relaxed) => return Err(Error::Cancelling),
                Some(_) => return Ok(()),
                None => {}
            }
            downloads.insert(model.id.clone(), cancel.clone());
        }
        let library = self.clone();
        std::thread::spawn(move || {
            let id = || model.id.clone();
            let mut reported = None;
            let result = guarded(|| {
                library.store.download(model, &cancel, |bytes| {
                    if reported.is_none_or(|r| bytes >= r + PROGRESS_STEP) || bytes == model.bytes {
                        reported = Some(bytes);
                        report(DownloadEvent::Progress { model: id(), bytes });
                    }
                })
            });
            lock(&library.downloads).remove(&model.id);
            report(match result {
                Ok(()) => DownloadEvent::Done { model: id() },
                Err(Error::Cancelled) => DownloadEvent::Cancelled { model: id() },
                Err(e) => DownloadEvent::Failed { model: id(), message: e.to_string() },
            });
        });
        Ok(())
    }

    pub fn cancel_download(&self, id: &str) {
        if let Some(cancel) = lock(&self.downloads).get(id) {
            cancel.store(true, Ordering::Relaxed);
        }
    }

    pub fn remove(&self, id: &str) -> Result<()> {
        let model = known(id)?;
        self.engine.unload(&model.id);
        self.store.remove(&model.id)
    }

    /// The language to use for what was detected, if that is sure enough.
    pub fn choose(&self, found: Detected) -> Option<Language> {
        let sure = found.confidence >= SURE;
        let model = CATALOG.model_for(&found.code, |id| self.store.installed(id)).filter(|_| sure)?;
        Some(Language { model: model.id.clone(), code: found.code })
    }
}

/// A panic must not leave the window waiting for an end that never comes.
pub fn guarded(work: impl FnOnce() -> Result<()>) -> Result<()> {
    catch_unwind(AssertUnwindSafe(work))
        .unwrap_or_else(|_| Err(Error::Recognizer("Something went wrong inside the app. Try again.".into())))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn an_unsure_language_is_not_used() {
        let dir = tempfile::tempdir().unwrap();
        let library = Library::new(Store::new(dir.path().into()));
        let found = |code: &str, confidence| Detected { code: code.into(), confidence };
        assert_eq!(library.choose(found("fr", 0.2)), None);
        assert_eq!(library.choose(found("fr", 0.9)), Some(Language { model: "fr-de".into(), code: "fr".into() }));
    }

    #[test]
    fn a_panic_becomes_an_error() {
        assert!(guarded(|| panic!("boom")).is_err());
    }
}
