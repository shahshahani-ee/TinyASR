//! Subtitle tracks the player makes itself: each is a file in the temporary folder that mpv shows.

use std::path::{Path, PathBuf};

use crate::mpv::{Mpv, Result};

/// What the files are called, which is also how the page tells their tracks (see ui/js/player.js).
pub const SPEECH: &str = "tiny-player-speech-";
pub const TRANSLATION: &str = "tiny-player-translation-";

pub fn new_file(kind: &str, number: u32) -> PathBuf {
    std::env::temp_dir().join(format!("{kind}{}-{number}.srt", std::process::id()))
}

pub fn remove_file(file: &Path) {
    // Mostly there is none.
    let _ = std::fs::remove_file(file);
}

/// All subtitle tracks, as mpv describes them.
pub fn subtitles(mpv: &Mpv) -> Vec<serde_json::Value> {
    let list = mpv.get("track-list").unwrap_or_default();
    let tracks: Vec<serde_json::Value> = serde_json::from_str(&list).unwrap_or_default();
    tracks.into_iter().filter(|t| t["type"] == "sub").collect()
}

pub fn is_from(track: &serde_json::Value, name: &str) -> bool {
    !name.is_empty()
        && track["external-filename"]
            .as_str()
            .is_some_and(|f| f.contains(name))
}

/// The number of the track made from `file`, and whether it is the one shown.
pub fn find(mpv: &Mpv, file: &Path) -> Option<(i64, bool)> {
    let name = file.file_name()?.to_str()?;
    let tracks = subtitles(mpv);
    let ours = tracks.iter().find(|t| is_from(t, name))?;
    Some((ours["id"].as_i64()?, ours["selected"].as_bool()?))
}

pub fn remove(mpv: &Mpv, file: &Path) {
    if let Some((id, _)) = find(mpv, file) {
        // Best effort: at worst an old track stays in the list.
        let _ = mpv.command(&["sub-remove", &id.to_string()]);
    }
}

/// Whether a translation is what is seen now.
pub fn is_translated(mpv: &Mpv) -> bool {
    subtitles(mpv)
        .iter()
        .any(|t| t["selected"] == true && is_from(t, TRANSLATION))
}

/// Shows what `file` contains now.
pub fn show(mpv: &Mpv, file: &Path) -> Result<()> {
    match find(mpv, file) {
        Some((id, _)) => mpv.command(&["sub-reload", &id.to_string()]),
        None => mpv.command(&["sub-add", &file.to_string_lossy(), "select"]),
    }
}

/// Brings the track up to date without showing it instead of another one.
pub fn update_unseen(mpv: &Mpv, file: &Path) -> Result<()> {
    remove(mpv, file);
    mpv.command(&["sub-add", &file.to_string_lossy(), "auto"])
}
