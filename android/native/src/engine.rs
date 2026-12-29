//! The loaded recognizer. Only the model used last is kept in memory.

use std::io::Read;
use std::path::Path;
use std::sync::{Arc, Mutex, PoisonError};

use flate2::read::GzDecoder;
use tinyasr::{Files, Models};

// Small, needed for every language, and so part of the library.
const VAD: &[u8] = include_bytes!("../../../speech/assets/silero_vad.onnx.gz");
const PARAGRAPHS: &[u8] = include_bytes!("../../../speech/assets/tinypar.tpar.gz");

/// More threads than this don't make tinyasr faster (see its `tinyasr_set_threads`).
const MAX_THREADS: usize = 4;

static LOADED: Mutex<Option<(String, Arc<Models>)>> = Mutex::new(None);

pub fn models(path: &str) -> Result<Arc<Models>, String> {
    let mut slot = LOADED.lock().unwrap_or_else(PoisonError::into_inner);
    if let Some((loaded, models)) = &*slot
        && loaded == path
    {
        return Ok(models.clone());
    }
    *slot = None; // frees the old one first, unless something still uses it
    let asr = std::fs::read(Path::new(path)).map_err(|e| format!("model file: {e}"))?;
    let mut models = Models::load(Files { asr: &asr, vad: &unzip(VAD)? })?;
    models.set_para(Some(&unzip(PARAGRAPHS)?))?;
    models.set_threads(threads());
    let models = Arc::new(models);
    *slot = Some((path.into(), models.clone()));
    Ok(models)
}

/// Frees the model as soon as nothing uses it any more.
pub fn unload() {
    *LOADED.lock().unwrap_or_else(PoisonError::into_inner) = None;
}

fn unzip(gz: &[u8]) -> Result<Vec<u8>, String> {
    let mut out = Vec::new();
    GzDecoder::new(gz).read_to_end(&mut out).map_err(|e| e.to_string())?;
    Ok(out)
}

/// Half the cores: on phones the other half are the slow ones.
pub fn threads() -> usize {
    let cores = std::thread::available_parallelism().map_or(1, |n| n.get());
    (cores / 2).clamp(1, MAX_THREADS)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_missing_or_broken_model_is_an_error() {
        assert!(models("no/such/file.tzf").is_err());
        assert!(models(concat!(env!("CARGO_MANIFEST_DIR"), "/Cargo.toml")).is_err());
    }

    #[test]
    fn the_built_in_models_unpack() {
        assert!(!unzip(VAD).unwrap().is_empty() && !unzip(PARAGRAPHS).unwrap().is_empty());
    }
}
