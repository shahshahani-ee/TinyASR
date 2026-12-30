//! What is done to the picture before it is shown.

use std::time::{Duration, Instant};

use serde::Deserialize;
use tauri::State;

use crate::mpv::{Mpv, Result};
use crate::player::Player;

const STEP: Duration = Duration::from_millis(30);
/// A decoder is ready much sooner; for one that isn't, nobody should wait.
const PATIENCE: Duration = Duration::from_secs(2);

/// The same names as in ui/js/effects.js.
#[derive(Deserialize, Clone, Copy, Debug, PartialEq)]
#[serde(rename_all = "kebab-case")]
pub enum Effect {
    FlipVertical,
    FlipHorizontal,
    Soften,
    Sharpen,
    AutoLevels,
    Deblock,
    Denoise,
    /// Films for two eyes, one picture beside or above the other: only the first, or both for red and cyan glasses.
    SideBySideFlat,
    TopBottomFlat,
    SideBySideGlasses,
    TopBottomGlasses,
}

/// In FFmpeg's words.
fn filter(effect: Effect) -> &'static str {
    match effect {
        Effect::FlipVertical => "vflip",
        Effect::FlipHorizontal => "hflip",
        Effect::Soften => "gblur=sigma=1.2",
        Effect::Sharpen => "unsharp=5:5:0.9",
        Effect::AutoLevels => "normalize=smoothing=50:independence=0",
        Effect::Deblock => "deblock=filter=weak:block=4",
        Effect::Denoise => "hqdn3d",
        Effect::SideBySideFlat => "stereo3d=sbs2l:ml",
        Effect::TopBottomFlat => "stereo3d=ab2l:ml",
        Effect::SideBySideGlasses => "stereo3d=sbs2l:arcd",
        Effect::TopBottomGlasses => "stereo3d=ab2l:arcd",
    }
}

/// mpv's "vf" for these, in this order.
fn filters(effects: &[Effect]) -> String {
    let all: Vec<_> = effects.iter().map(|e| filter(*e)).collect();
    if all.is_empty() {
        return String::new();
    }
    format!("lavfi=[{}]", all.join(","))
}

/// Effects are done by the processor, which only sees pictures that are copied back from the graphics card.
fn decoder(on_graphics_card: bool, effects: &[Effect]) -> &'static str {
    match (on_graphics_card, effects.is_empty()) {
        (false, _) => "no",
        // where that is as good as decoding by software
        (true, true) => "auto-safe",
        (true, false) => "auto-copy-safe",
    }
}

/// Whether what is decoded now is out of reach for effects, or will be until mpv has started again from here.
fn is_changing(mpv: &Mpv) -> bool {
    let now = mpv.get("hwdec-current").unwrap_or_default();
    let reachable = now.is_empty() || now == "no" || now.ends_with("-copy");
    !reachable || mpv.get("seeking").as_deref() == Some("yes")
}

/// Chooses who decodes, and sets the effects.
#[tauri::command(async)]
pub fn picture_filters(
    player: State<Player>,
    on_graphics_card: bool,
    effects: Vec<Effect>,
) -> Result<()> {
    let mpv = &player.mpv;
    let decoder = decoder(on_graphics_card, &effects);
    let is_new = mpv.get("hwdec").as_deref() != Some(decoder);
    if effects.is_empty() {
        mpv.set("vf", "")?;
    }
    if is_new {
        mpv.set("hwdec", decoder)?;
    }
    if effects.is_empty() {
        return Ok(());
    }
    // mpv turns a filter off for good at the first picture it can't handle, and some of those may still be on their way.
    if is_new {
        std::thread::sleep(STEP);
        let started = Instant::now();
        while is_changing(mpv) && started.elapsed() < PATIENCE {
            std::thread::sleep(STEP);
        }
    }
    mpv.set("vf", &filters(&effects))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn effects_never_meet_pictures_that_stay_on_the_graphics_card() {
        assert_eq!(decoder(true, &[]), "auto-safe");
        assert_eq!(decoder(true, &[Effect::Soften]), "auto-copy-safe");
        assert_eq!(decoder(false, &[Effect::Soften]), "no");
    }

    #[test]
    fn effects_are_named_by_the_page_and_done_one_after_another() {
        let effects: Vec<Effect> =
            serde_json::from_str(r#"["side-by-side-flat","flip-vertical"]"#).unwrap();
        assert_eq!(filters(&effects), "lavfi=[stereo3d=sbs2l:ml,vflip]");
        assert_eq!(filters(&[]), "");
        assert!(serde_json::from_str::<Effect>("\"movie=x\"").is_err());
    }
}
