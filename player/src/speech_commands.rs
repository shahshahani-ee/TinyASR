//! What the page can ask about subtitles from speech; it is told more in "speech" and "download" events.

use std::path::PathBuf;
use std::sync::Arc;

use serde::Serialize;
use speech::error::{Result, io};
use speech::export::Format;
use speech::library::{Language, Library, LibraryModel};
use tauri::{AppHandle, Emitter, State};
use tauri_plugin_dialog::DialogExt;

use crate::player::Player;
use crate::subtitles::{Report, Subtitles};

/// The page numbers its jobs, so that the last word of one it has ended is not taken for the next one's.
#[derive(Clone, Serialize)]
pub struct Numbered<R> {
    pub job: u32,
    #[serde(flatten)]
    pub report: R,
}

#[tauri::command]
pub fn library(library: State<Arc<Library>>) -> Vec<LibraryModel> {
    library.list()
}

#[tauri::command]
pub fn download_model(
    handle: AppHandle,
    library: State<Arc<Library>>,
    model: String,
) -> Result<()> {
    // An event nobody can receive any more (the window is gone) doesn't matter; the same goes for all below.
    library.download(&model, move |event| drop(handle.emit("download", event)))
}

#[tauri::command]
pub fn cancel_download(library: State<Arc<Library>>, model: String) {
    library.cancel_download(&model);
}

#[tauri::command(async)]
pub fn start_speech(
    handle: AppHandle,
    player: State<Player>,
    subtitles: State<Subtitles>,
    job: u32,
    language: Option<Language>,
) -> Result<()> {
    let send = move |report: Report| drop(handle.emit("speech", Numbered { job, report }));
    subtitles.start(player.mpv.clone(), job, language, send)
}

#[tauri::command(async)]
pub fn stop_speech(subtitles: State<Subtitles>, job: u32) {
    subtitles.stop_job(job);
}

/// Saves the subtitles made from speech so far, next to the video by default.
#[tauri::command(async)]
pub fn save_speech(
    handle: AppHandle,
    player: State<Player>,
    subtitles: State<Subtitles>,
) -> Result<Option<PathBuf>> {
    if subtitles.is_empty() {
        return Ok(None);
    }
    save(&handle, &player, "", |format| subtitles.write(format))
}

/// Asks where to save subtitles; `ending` goes between the name of the video and ".srt".
pub fn save(
    handle: &AppHandle,
    player: &Player,
    ending: &str,
    write: impl Fn(Format) -> String,
) -> Result<Option<PathBuf>> {
    let playing = player
        .mpv
        .get("path")
        .map(PathBuf::from)
        .unwrap_or_default();
    let name = playing
        .file_stem()
        .map_or("Subtitles".into(), |n| n.to_string_lossy().into_owned());
    let mut dialog = handle
        .dialog()
        .file()
        .set_title("Save subtitles")
        .set_file_name(format!("{name}{ending}.srt"));
    if let Some(dir) = playing.parent().filter(|d| d.is_dir()) {
        dialog = dialog.set_directory(dir);
    }
    for format in [Format::Srt, Format::Vtt, Format::Txt] {
        dialog = dialog.add_filter(format.description(), &[format.extension()]);
    }
    let Some(path) = dialog.blocking_save_file().and_then(|p| p.into_path().ok()) else {
        return Ok(None);
    };
    let is = |f: Format| {
        path.extension()
            .is_some_and(|e| e.eq_ignore_ascii_case(f.extension()))
    };
    let format = [Format::Vtt, Format::Txt]
        .into_iter()
        .find(|f| is(*f))
        .unwrap_or(Format::Srt);
    std::fs::write(&path, write(format)).map_err(io("Couldn't save the subtitles"))?;
    Ok(Some(path))
}
