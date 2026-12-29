//! What the window can ask for. Long work runs on its own thread and reports through events.

use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};

use serde::Serialize;
use tauri::{AppHandle, Emitter, Manager, State};
use tauri_plugin_dialog::DialogExt;

use speech::capture::{self, Capture, Kind, Source};
use speech::engine::{self, Speaker, Update, Word};
use speech::error::{Error, Result, io, lock};
use speech::export::Format;
use speech::library::{Language, Library, LibraryModel, guarded, known};
use speech::store::Store;

/// Offered first when choosing a file; anything else can still be picked or dropped.
const MEDIA: &[&str] = &[
    "wav", "mp3", "m4a", "aac", "flac", "ogg", "oga", "opus", "wma", "amr", "3gp", "mp4", "m4v", "mov", "mkv", "webm",
    "avi", "wmv",
];

pub struct App {
    library: Arc<Library>,
    /// The transcription running now: its number and how to stop it.
    job: Mutex<Option<(u32, Arc<AtomicBool>)>>,
}

impl App {
    pub fn new(store: Store) -> App {
        App { library: Arc::new(Library::new(store)), job: Mutex::default() }
    }
}

/// How a job ended, or something it found out. Sent like an [`Update`], as "job" events.
#[derive(Clone, Serialize)]
#[serde(tag = "type", rename_all = "lowercase")]
enum JobEvent {
    /// The recording's language, and the model for it. The job goes on by itself only if that is installed.
    Detected { model: String, code: String, installed: bool },
    /// The language couldn't be told; `speech`: whether any was heard.
    Undetected { speech: bool },
    Done { cancelled: bool },
    Failed { message: String },
    #[serde(untagged)]
    Update(Update),
}

#[derive(Clone, Serialize)]
struct Numbered {
    job: u32,
    #[serde(flatten)]
    event: JobEvent,
}

#[tauri::command]
pub fn library(app: State<App>) -> Vec<LibraryModel> {
    app.library.list()
}

#[tauri::command(async)]
pub fn sources() -> Vec<Source> {
    capture::sources()
}

#[tauri::command]
pub fn download_model(handle: AppHandle, app: State<App>, model: String) -> Result<()> {
    // An event nobody can receive any more (the window is gone) doesn't matter; the same goes for all below.
    app.library.download(&model, move |event| drop(handle.emit("download", event)))
}

#[tauri::command]
pub fn cancel_download(app: State<App>, model: String) {
    app.library.cancel_download(&model);
}

#[tauri::command(async)]
pub fn remove_model(app: State<App>, model: String) -> Result<()> {
    app.library.remove(&model)
}

#[tauri::command(async)]
pub fn pick_file(handle: AppHandle) -> Option<PathBuf> {
    let picked = handle
        .dialog()
        .file()
        .set_title("Choose a recording or video")
        .add_filter("Audio and video", MEDIA)
        .add_filter("All files", &["*"])
        .blocking_pick_file()?;
    picked.into_path().ok()
}

/// Transcribes a recording; without `language`, finds out which it is in first.
#[tauri::command]
pub fn start_file(handle: AppHandle, job: u32, path: PathBuf, language: Option<Language>) -> Result<()> {
    if let Some(l) = &language {
        known(&l.model)?;
    }
    start(handle, job, move |app, stop, send| {
        let language = match language {
            Some(l) => l,
            None => {
                let found = app.library.engine.detect(&path, stop)?;
                let speech = found.is_some();
                let Some(language) = found.and_then(|d| app.library.choose(d)) else {
                    send(JobEvent::Undetected { speech });
                    return Ok(());
                };
                let installed = app.library.store.installed(&language.model);
                send(JobEvent::Detected { model: language.model.clone(), code: language.code.clone(), installed });
                if !installed {
                    return Ok(());
                }
                language
            }
        };
        let models = app.library.engine.recognizer(&app.library.store, &language.model)?;
        engine::transcribe(&models, &language.code, &path, stop, |u| send(JobEvent::Update(u)))
    })
}

#[tauri::command]
pub fn start_live(handle: AppHandle, job: u32, sources: Vec<Source>, language: Language) -> Result<()> {
    known(&language.model)?;
    start(handle, job, move |app, stop, send| {
        let models = app.library.engine.recognizer(&app.library.store, &language.model)?;
        let mut capture = Capture::start(&sources)?;
        engine::listen(&models, &language.code, &speakers(&sources), || capture.next(stop), |u| send(JobEvent::Update(u)))
    })
}

/// With the microphone and the sound from apps both on, it is known who speaks: you or the others.
fn speakers(sources: &[Source]) -> Vec<Option<Speaker>> {
    let who = |s: &Source| match s.kind {
        Kind::Microphone => Speaker::You,
        Kind::Playback => Speaker::Others,
    };
    sources.iter().map(|s| (sources.len() > 1).then(|| who(s))).collect()
}

/// Ends the running job. Live audio is still recognized up to here; a recording is left where it is.
#[tauri::command]
pub fn stop(app: State<App>, job: u32) {
    if let Some((running, stop)) = &*lock(&app.job)
        && *running == job
    {
        stop.store(true, Ordering::Relaxed);
    }
}

/// For a window that was just loaded: it knows of no job, so none may go on (and keep the microphone open).
#[tauri::command]
pub fn reset(app: State<App>) {
    if let Some((_, stop)) = &*lock(&app.job) {
        stop.store(true, Ordering::Relaxed);
    }
}

#[tauri::command(async)]
pub fn save_transcript(handle: AppHandle, words: Vec<Word>, format: Format, name: String) -> Result<Option<PathBuf>> {
    let picked = handle
        .dialog()
        .file()
        .set_title("Save transcript")
        .set_file_name(format!("{name}.{}", format.extension()))
        .add_filter(format.description(), &[format.extension()])
        .blocking_save_file();
    let Some(path) = picked.and_then(|p| p.into_path().ok()) else {
        return Ok(None);
    };
    std::fs::write(&path, format.write(&words)).map_err(io("Couldn't save the transcript"))?;
    Ok(Some(path))
}

/// Runs `work` on its own thread as job number `job`, unless another one is running.
fn start(
    handle: AppHandle,
    job: u32,
    work: impl FnOnce(&App, &AtomicBool, &dyn Fn(JobEvent)) -> Result<()> + Send + 'static,
) -> Result<()> {
    let stop = Arc::new(AtomicBool::new(false));
    {
        let app = handle.state::<App>();
        let mut running = lock(&app.job);
        if running.is_some() {
            return Err(Error::Busy);
        }
        *running = Some((job, stop.clone()));
    }
    std::thread::spawn(move || {
        let app = handle.state::<App>();
        let send = |event: JobEvent| drop(handle.emit("job", Numbered { job, event }));
        let result = guarded(|| work(&app, &stop, &send));
        *lock(&app.job) = None; // before the last event, so that its receiver can start the next job
        send(match result {
            Ok(()) => JobEvent::Done { cancelled: false },
            Err(Error::Cancelled) => JobEvent::Done { cancelled: true },
            Err(e) => JobEvent::Failed { message: e.to_string() },
        });
    });
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn events_have_the_shape_the_window_expects() {
        let words = vec![Word { text: "hi".into(), start: 0.0, end: 0.5, join: false, speaker: None }];
        let json = |event| serde_json::to_value(Numbered { job: 7, event }).unwrap();
        assert_eq!(
            json(JobEvent::Update(Update::Commit { words })),
            serde_json::json!({"job": 7, "type": "commit", "words": [{"text": "hi", "start": 0.0, "end": 0.5, "join": false}]})
        );
        assert_eq!(json(JobEvent::Done { cancelled: true }), serde_json::json!({"job": 7, "type": "done", "cancelled": true}));
    }

    #[test]
    fn speakers_are_named_only_when_there_are_two_sources() {
        let source = |kind| Source { kind, name: None };
        assert_eq!(speakers(&[source(Kind::Microphone)]), [None]);
        assert_eq!(speakers(&[source(Kind::Playback)]), [None]);
        let both = [source(Kind::Microphone), source(Kind::Playback)];
        assert_eq!(speakers(&both), [Some(Speaker::You), Some(Speaker::Others)]);
    }
}
