//! What the page can ask about translated subtitles; it is told more in "translation" events.

use std::path::PathBuf;

use serde::Serialize;
use speech::error::Result;
use tauri::{AppHandle, Emitter, State};

use crate::player::Player;
use crate::speech_commands::{Numbered, save};
use crate::subtitles::Subtitles;
use crate::translation::catalog::CATALOG;
use crate::translation::{Report, Translation};

/// A language to translate into, in one way of writing it.
#[derive(Serialize)]
pub struct Choice {
    code: &'static str,
    name: &'static str,
    native: &'static str,
    variant: Option<&'static str>,
    /// What has to be downloaded for it, without what depends on the language of the subtitles.
    bytes: u64,
}

#[tauri::command(async)]
pub fn translation_languages(translation: State<Translation>) -> Vec<Choice> {
    let mut choices = Vec::new();
    for language in &CATALOG.languages {
        let bytes = translation.packs.missing_for(language);
        let choice = |code, variant| Choice {
            code,
            name: &language.name,
            native: &language.native,
            variant,
            bytes,
        };
        if language.variants.is_empty() {
            choices.push(choice(&language.code, None));
        }
        let variants = language.variants.iter();
        choices.extend(variants.map(|v| choice(&v.code, Some(&v.name))));
    }
    choices
}

#[tauri::command(async)]
pub fn start_translation(
    handle: AppHandle,
    player: State<Player>,
    subtitles: State<Subtitles>,
    translation: State<Translation>,
    job: u32,
    to: String,
    both: bool,
) -> Result<()> {
    // An event nobody can receive any more (the window is gone) doesn't matter.
    let send = move |report: Report| drop(handle.emit("translation", Numbered { job, report }));
    translation.start(player.mpv.clone(), &subtitles, job, &to, both, send)
}

#[tauri::command(async)]
pub fn stop_translation(player: State<Player>, translation: State<Translation>, job: u32) {
    translation.stop_job(&player.mpv, job);
}

/// Saves the translated subtitles so far; `to` becomes part of the name, so that players know the language.
#[tauri::command(async)]
pub fn save_translation(
    handle: AppHandle,
    player: State<Player>,
    translation: State<Translation>,
    to: String,
) -> Result<Option<PathBuf>> {
    if translation.is_empty() {
        return Ok(None);
    }
    let ending = CATALOG
        .language(&to)
        .map_or(String::new(), |l| format!(".{}", l.code));
    save(&handle, &player, &ending, |format| {
        translation.write(format)
    })
}
