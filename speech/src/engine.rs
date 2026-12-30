//! Speech to words: loads tinyasr's models and runs them over recordings and live audio.

use std::io::Read;
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Instant;

use flate2::read::GzDecoder;
use serde::{Deserialize, Serialize};
use tinyasr::{Event, Files, Models, Options, Session, Transcription, lid};

use crate::catalog::CATALOG;
use crate::conversation::Conversation;
use crate::decode::AudioFile;
use crate::error::{Error, Result, lock};
use crate::resample::RATE;
use crate::store::Store;

// Small, needed for every language, and so part of the program.
const VAD: &[u8] = include_bytes!("../assets/silero_vad.onnx.gz");
const PARAGRAPHS: &[u8] = include_bytes!("../assets/tinypar.tpar.gz");
const LANGUAGE_ID: &[u8] = include_bytes!("../assets/tinylid.bin.gz");

/// More threads than this don't make tinyasr faster (see its `tinyasr_set_threads`).
const MAX_THREADS: usize = 4;
/// Seconds of a recording to find the language in: tried in turn, for recordings that start with music or silence.
const DETECT_IN: [usize; 2] = [60, 300];

#[derive(Clone, Debug, Deserialize, PartialEq, Serialize)]
pub struct Word {
    pub text: String,
    pub start: f32,
    pub end: f32,
    /// Written without a space before it.
    pub join: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub speaker: Option<Speaker>,
}

/// Who is heard on a track of a meeting.
#[derive(Clone, Copy, Debug, Deserialize, PartialEq, Serialize)]
#[serde(rename_all = "lowercase")]
pub enum Speaker {
    /// The microphone.
    You,
    /// The sound from apps.
    Others,
}

fn words(ws: Vec<tinyasr::Word>) -> Vec<Word> {
    ws.into_iter().map(|w| Word { text: w.text, start: w.start, end: w.end, join: w.join, speaker: None }).collect()
}

/// What recognition reports while it runs.
#[derive(Clone, Debug, PartialEq, Serialize)]
#[serde(tag = "type", rename_all = "lowercase")]
pub enum Update {
    /// The models are loaded; audio is being heard from now on.
    Ready,
    /// Final words, after all earlier ones.
    Commit { words: Vec<Word> },
    /// All final words from number `from` on, in place of those there were.
    Revise { from: usize, words: Vec<Word> },
    /// Words of this speaker that may still change, in place of their previous ones.
    Partial { speaker: Option<Speaker>, words: Vec<Word> },
    /// Seconds done of a recording, and its length if known.
    Progress { position: f32, duration: Option<f32> },
    /// Loudness of live audio (RMS, 0..1).
    Level { rms: f32 },
}

#[derive(Clone, Debug, PartialEq, Serialize)]
pub struct Detected {
    pub code: String,
    /// 0..1
    pub confidence: f32,
}

fn unzip(gz: &[u8]) -> Result<Vec<u8>> {
    let mut out = Vec::new();
    GzDecoder::new(gz).read_to_end(&mut out).map_err(|e| Error::BadModel(e.to_string()))?;
    Ok(out)
}

/// How many threads a model should use.
pub fn threads() -> usize {
    // Logical processors; two of them usually share a core.
    let logical = std::thread::available_parallelism().map_or(1, |n| n.get());
    (logical / 2).clamp(1, MAX_THREADS)
}

/// The loaded models. Only the language used last is kept in memory.
#[derive(Default)]
pub struct Engine {
    recognizer: Mutex<Option<(String, Arc<Models>)>>,
    identifier: Mutex<Option<Arc<lid::Model>>>,
}

impl Engine {
    pub fn recognizer(&self, store: &Store, id: &str) -> Result<Arc<Models>> {
        let mut slot = lock(&self.recognizer);
        if let Some((loaded, models)) = &*slot
            && loaded == id
        {
            return Ok(models.clone());
        }
        if !store.installed(id) {
            return Err(Error::NotInstalled);
        }
        *slot = None; // frees the old one first, unless something still uses it
        let bad = |e: &str| Error::BadModel(e.into());
        let asr = std::fs::read(store.path(id)).map_err(|e| Error::BadModel(e.to_string()))?;
        let mut models = Models::load(Files { asr: &asr, vad: &unzip(VAD)? }).map_err(bad)?;
        models.set_para(Some(&unzip(PARAGRAPHS)?)).map_err(bad)?;
        models.set_threads(threads());
        let models = Arc::new(models);
        *slot = Some((id.into(), models.clone()));
        Ok(models)
    }

    /// Forgets a model that is being removed.
    pub fn unload(&self, id: &str) {
        let mut slot = lock(&self.recognizer);
        if slot.as_ref().is_some_and(|(loaded, _)| loaded == id) {
            *slot = None;
        }
    }

    fn identifier(&self) -> Result<Arc<lid::Model>> {
        let mut slot = lock(&self.identifier);
        if let Some(model) = &*slot {
            return Ok(model.clone());
        }
        let bad = |e: &str| Error::BadModel(e.into());
        let mut model = lid::Model::from_bytes(&unzip(LANGUAGE_ID)?).map_err(bad)?;
        model.set_vad(&unzip(VAD)?).map_err(bad)?;
        model.set_threads(threads());
        let model = Arc::new(model);
        *slot = Some(model.clone());
        Ok(model)
    }

    /// The language spoken in a recording. None: no speech was found near its start.
    pub fn detect(&self, path: &Path, cancel: &AtomicBool) -> Result<Option<Detected>> {
        let mut file = AudioFile::open(path)?;
        self.detect_in(|| file.read(), cancel)
    }

    /// The same for 16 kHz mono audio from anywhere; `read` gives the next block, or None at the end.
    pub fn detect_in(
        &self,
        mut read: impl FnMut() -> Result<Option<Vec<f32>>>,
        cancel: &AtomicBool,
    ) -> Result<Option<Detected>> {
        let model = self.identifier()?;
        let candidates = CATALOG.detectable();
        let mut audio = Vec::new();
        for seconds in DETECT_IN {
            let mut more = true;
            while more && audio.len() < seconds * RATE as usize {
                check(cancel)?;
                match read()? {
                    Some(block) => audio.extend(block),
                    None => more = false,
                }
            }
            if let Some((code, confidence)) = model.detect(&audio, &candidates) {
                return Ok(Some(Detected { code, confidence }));
            }
            if !more {
                break;
            }
        }
        Ok(None)
    }
}

fn check(cancel: &AtomicBool) -> Result<()> {
    if cancel.load(Ordering::Relaxed) { Err(Error::Cancelled) } else { Ok(()) }
}

/// Recognizes a whole recording, reporting words piece by piece.
pub fn transcribe(
    models: &Models,
    code: &str,
    path: &Path,
    cancel: &AtomicBool,
    report: impl FnMut(Update),
) -> Result<()> {
    let mut file = AudioFile::open(path)?;
    transcribe_audio(models, code, file.duration(), || file.read(), cancel, report)
}

/// The same for 16 kHz mono audio from anywhere; `read` gives the next block, or None at the end. Times count from
/// the first block.
pub fn transcribe_audio(
    models: &Models,
    code: &str,
    duration: Option<f32>,
    mut read: impl FnMut() -> Result<Option<Vec<f32>>>,
    cancel: &AtomicBool,
    mut report: impl FnMut(Update),
) -> Result<()> {
    let mut recognition = Transcription::new(models, code, tinyasr::DEFAULT_BEAM).map_err(Error::Recognizer)?;
    report(Update::Ready);
    let ended = loop {
        match check(cancel).and_then(|()| read()) {
            Ok(Some(audio)) => recognition.push(&audio),
            Ok(None) => break Ok(()),
            Err(e) => break Err(e),
        }
        while !cancel.load(Ordering::Relaxed)
            && let Some(piece) = recognition.next()
        {
            commit(piece, recognition.position(), duration, &mut report);
        }
    };
    // Also after a failure or Stop: the recognizer holds back sentences it has already decoded.
    recognition.finish();
    while let Some(piece) = recognition.next() {
        commit(piece, recognition.position(), duration, &mut report);
    }
    ended
}

fn commit(piece: Vec<tinyasr::Word>, position: f32, duration: Option<f32>, report: &mut impl FnMut(Update)) {
    if !piece.is_empty() {
        report(Update::Commit { words: words(piece) });
    }
    report(Update::Progress { position, duration });
}

/// Recognizes live audio until `next` has no more (Ok(None)). `next` gives a block for each of `tracks`, all of the
/// same time. A single track without a speaker is plain text; tracks with speakers become one conversation.
/// Everything said until then is reported also if `next` fails.
pub fn listen(
    models: &Models,
    code: &str,
    tracks: &[Option<Speaker>],
    mut next: impl FnMut() -> Result<Option<Vec<Vec<f32>>>>,
    mut report: impl FnMut(Update),
) -> Result<()> {
    let start = Instant::now();
    let session = || {
        let options = Options { clock: Some(Box::new(move || start.elapsed().as_secs_f64())), ..Options::default() };
        Session::new(models, code, options).map_err(Error::Recognizer)
    };
    let mut sessions = tracks.iter().map(|&speaker| Ok((speaker, session()?))).collect::<Result<Vec<_>>>()?;
    let mut conversation = Conversation::default();
    report(Update::Ready);
    let ended = loop {
        match next() {
            Ok(Some(blocks)) => {
                report(Update::Level { rms: blocks.iter().map(|b| rms(b)).fold(0.0, f32::max) });
                for ((speaker, session), block) in sessions.iter_mut().zip(&blocks) {
                    for event in session.push(block) {
                        update(event, *speaker, &mut conversation).into_iter().for_each(&mut report);
                    }
                }
            }
            Ok(None) => break Ok(()),
            Err(e) => break Err(e),
        }
    };
    for (speaker, session) in &mut sessions {
        for event in session.finish() {
            update(event, *speaker, &mut conversation).into_iter().for_each(&mut report);
        }
    }
    ended
}

fn rms(audio: &[f32]) -> f32 {
    (audio.iter().map(|x| x * x).sum::<f32>() / audio.len().max(1) as f32).sqrt()
}

fn update(event: Event, speaker: Option<Speaker>, conversation: &mut Conversation) -> Option<Update> {
    match (event, speaker) {
        (Event::Commit(ws), None) => Some(Update::Commit { words: words(ws) }),
        (Event::Commit(ws), Some(speaker)) => {
            let (from, words) = conversation.add(speaker, words(ws));
            Some(Update::Revise { from, words })
        }
        (Event::Replace(ws), None) => Some(Update::Revise { from: 0, words: words(ws) }),
        // paragraphs for one speaker's words alone: a conversation has its own
        (Event::Replace(_), Some(_)) => None,
        (Event::Partial { open, tail }, speaker) => {
            let words = words(open.into_iter().chain(tail).collect());
            Some(Update::Partial { speaker, words: words.into_iter().map(|w| Word { speaker, ..w }).collect() })
        }
        (Event::Eou { .. }, _) => None,
    }
}
