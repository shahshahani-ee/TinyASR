//! What is done with files beside playing them: lists of them, showing them in their folder, the Recycle Bin.

use std::os::windows::process::CommandExt;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::{Duration, UNIX_EPOCH};

use serde::{Deserialize, Serialize};
use tauri::{AppHandle, State};
use tauri_plugin_dialog::DialogExt;
use windows::Win32::Storage::FileSystem::GetDriveTypeW;
use windows::Win32::UI::Shell::{
    FO_DELETE, FOF_ALLOWUNDO, FOF_NOCONFIRMATION, FOF_NOERRORUI, FOF_SILENT, FOF_WANTNUKEWARNING,
    SHFILEOPSTRUCTW, SHFileOperationW,
};
use windows::core::{HSTRING, PCWSTR};

use crate::mpv::{Mpv, Result};
use crate::player::{AUDIO, PLAYLISTS, Player, VIDEO, has_extension, paths, scheme};

/// Whatever still reads a file that was just left needs a moment to let go of it.
const TRIES: u32 = 10;
const WAIT: Duration = Duration::from_millis(300);
/// What GetDriveTypeW says of disks inside the PC.
const DRIVE_FIXED: u32 = 3;

#[derive(Deserialize)]
struct Entry {
    filename: String,
    title: Option<String>,
}

fn entries(mpv: &Mpv) -> Result<Vec<Entry>> {
    let list = mpv.get("playlist").unwrap_or_else(|| "[]".into());
    serde_json::from_str(&list).map_err(|e| e.to_string())
}

/// The text of an .m3u8 file. A name in it can't go over several lines.
fn m3u(entries: &[Entry]) -> String {
    let one_line = |s: &str| s.replace(['\r', '\n'], " ");
    let lines = entries.iter().map(|e| {
        let title = e.title.as_deref().map(one_line);
        let title = title.map_or(String::new(), |t| format!("#EXTINF:-1,{t}\n"));
        format!("{title}{}\n", one_line(&e.filename))
    });
    format!("#EXTM3U\n{}", lines.collect::<String>())
}

/// Asks where to, and saves the playlist there. False if nowhere.
#[tauri::command(async)]
pub fn save_playlist(handle: AppHandle, player: State<Player>) -> Result<bool> {
    let text = m3u(&entries(&player.mpv)?);
    let dialog = handle.dialog().file().set_title("Save playlist");
    let picked = dialog
        .set_file_name("Playlist.m3u8")
        .add_filter("Playlist", &["m3u8"])
        .blocking_save_file();
    let Some(file) = picked.and_then(|f| f.into_path().ok()) else {
        return Ok(false);
    };
    std::fs::write(&file, text).map_err(|e| format!("The playlist couldn't be saved: {e}"))?;
    Ok(true)
}

#[tauri::command(async)]
pub fn pick_playlist(handle: AppHandle) -> Vec<String> {
    let dialog = handle.dialog().file().set_title("Open a playlist");
    let dialog = dialog.add_filter("Playlists", PLAYLISTS);
    paths(dialog.blocking_pick_file().map(|f| vec![f]))
}

/// What a file of the playlist can be sorted by. Of addresses, only that they aren't missing is known.
#[derive(Serialize, Default, Debug, PartialEq)]
pub struct Facts {
    missing: bool,
    size: u64,
    /// s since 1970
    modified: u64,
}

fn facts(item: &str) -> Facts {
    if scheme(item).is_some() {
        return Facts::default();
    }
    let Ok(known) = std::fs::metadata(item) else {
        return Facts {
            missing: true,
            ..Facts::default()
        };
    };
    let since = known
        .modified()
        .ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok());
    Facts {
        missing: false,
        size: known.len(),
        modified: since.map_or(0, |d| d.as_secs()),
    }
}

/// Of every entry of the playlist, in its order.
#[tauri::command(async)]
pub fn playlist_facts(player: State<Player>) -> Result<Vec<Facts>> {
    let all = entries(&player.mpv)?;
    Ok(all.iter().map(|e| facts(&e.filename)).collect())
}

/// Shows a file of the playlist in its folder; the one that is playing if none is named.
#[tauri::command(async)]
pub fn show_in_folder(player: State<Player>, at: Option<usize>) -> Result<()> {
    let item = match at {
        Some(at) => entries(&player.mpv)?
            .into_iter()
            .nth(at)
            .map(|e| e.filename),
        None => player.mpv.get("path"),
    };
    // Explorer knows only this kind of slash.
    let path = item.unwrap_or_default().replace('/', "\\");
    if !Path::new(&path).exists() {
        return Err("This isn't a file on this PC, or it is gone.".into());
    }
    explore(&format!("/select,\"{path}\""))
}

fn explore(what: &str) -> Result<()> {
    let started = Command::new("explorer.exe").raw_arg(what).spawn();
    started
        .map(drop)
        .map_err(|e| format!("The folder couldn't be opened: {e}"))
}

/// The folder where pictures of films are saved.
#[tauri::command(async)]
pub fn open_pictures(player: State<Player>) -> Result<()> {
    let dir = player.mpv.get("screenshot-dir").unwrap_or_default();
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    explore(&format!("\"{}\"", dir.replace('/', "\\")))
}

/// What the film shows now (PNG), without subtitles.
#[tauri::command(async)]
pub fn frame(player: State<Player>) -> Result<tauri::ipc::Response> {
    let file = std::env::temp_dir().join(format!("tiny-player-frame-{}.png", std::process::id()));
    let name = file.to_string_lossy();
    player
        .mpv
        .command(&["screenshot-to-file", &name, "video"])?;
    let picture = std::fs::read(&file).map_err(|e| e.to_string());
    // Best effort: it is in the folder for such files.
    let _ = std::fs::remove_file(&file);
    Ok(tauri::ipc::Response::new(picture?))
}

/// Whether files go to the Recycle Bin once they were played to their end. Never kept for the next start.
#[derive(Default)]
pub struct Recycling(AtomicBool);

#[tauri::command(async)]
pub fn recycle_played(recycling: State<Recycling>, on: bool) {
    recycling.0.store(on, Ordering::Release);
}

impl Recycling {
    /// Takes this file away, if that is wanted, as soon as nothing reads it any more.
    pub fn played(&self, path: String, complain: impl FnOnce(String) + Send + 'static) {
        if !self.0.load(Ordering::Acquire) {
            return;
        }
        std::thread::spawn(move || {
            if let Err(e) = recycle(&path) {
                complain(e);
            }
        });
    }
}

/// Only what was meant to be played, and only from disks that have a Recycle Bin: elsewhere it would be deleted for good.
fn is_recyclable(path: &Path) -> bool {
    let Some(drive) = path
        .to_str()
        .filter(|p| p.as_bytes().get(1) == Some(&b':'))
        .and_then(|p| p.get(..2))
    else {
        return false;
    };
    // SAFETY: the string is alive during the call.
    let fixed = unsafe { GetDriveTypeW(&HSTRING::from(format!("{drive}\\"))) } == DRIVE_FIXED;
    fixed && path.is_file() && (has_extension(path, VIDEO) || has_extension(path, AUDIO))
}

fn recycle(path: &str) -> Result<()> {
    let path = PathBuf::from(path.replace('/', "\\"));
    let name = path.file_name().unwrap_or_default().to_string_lossy();
    if !is_recyclable(&path) {
        return Err(format!(
            "“{name}” stays where it is: there is no Recycle Bin for it."
        ));
    }
    // a list of names, which ends with an empty one
    let from: Vec<u16> = path
        .to_string_lossy()
        .encode_utf16()
        .chain([0, 0])
        .collect();
    for _ in 0..TRIES {
        std::thread::sleep(WAIT);
        let flags = FOF_ALLOWUNDO
            | FOF_NOCONFIRMATION
            | FOF_NOERRORUI
            | FOF_SILENT
            // Windows asks if it can't be kept in the Recycle Bin after all
            | FOF_WANTNUKEWARNING;
        let mut operation = SHFILEOPSTRUCTW {
            wFunc: FO_DELETE,
            pFrom: PCWSTR(from.as_ptr()),
            fFlags: flags.0 as u16,
            ..Default::default()
        };
        // SAFETY: the names are alive during the call and end as described there.
        let failed = unsafe { SHFileOperationW(&mut operation) } != 0;
        if operation.fAnyOperationsAborted.as_bool() || (!failed && !path.exists()) {
            return Ok(());
        }
    }
    Err(format!(
        "“{name}” couldn't be moved to the Recycle Bin; something still uses it."
    ))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_playlist_is_saved_with_the_titles_that_are_known() {
        let entry = |filename: &str, title: Option<&str>| Entry {
            filename: filename.into(),
            title: title.map(Into::into),
        };
        let all = [
            entry("D:\\a.mkv", None),
            entry("https://x/y", Some("One\nTwo")),
        ];
        assert_eq!(
            m3u(&all),
            "#EXTM3U\nD:\\a.mkv\n#EXTINF:-1,One Two\nhttps://x/y\n"
        );
    }

    #[test]
    fn only_files_can_be_missing() {
        let dir = tempfile::tempdir().unwrap();
        let file = dir.path().join("a.mkv");
        std::fs::write(&file, "abc").unwrap();
        let there = facts(&file.to_string_lossy());
        assert!(!there.missing && there.size == 3 && there.modified > 0);
        assert!(facts("Z:/not/there.mkv").missing);
        assert_eq!(facts("https://example.com/a.mp4"), Facts::default());
    }

    #[test]
    fn only_films_and_sound_on_a_disk_are_recycled() {
        let dir = tempfile::tempdir().unwrap();
        for (name, may) in [("a.mkv", true), ("a.MP3", true), ("a.docx", false)] {
            let file = dir.path().join(name);
            std::fs::write(&file, "").unwrap();
            assert_eq!(is_recyclable(&file), may, "{name}");
        }
        assert!(!is_recyclable(dir.path()));
        for path in [
            "\\\\server\\share\\a.mkv",
            "https://x/a.mkv",
            "a.mkv",
            "",
            "ü:",
        ] {
            assert!(!is_recyclable(Path::new(path)), "{path}");
        }
    }
}
