//! What is done to the sound before it is heard: the equalizer, and evening out loud and quiet.

use serde::Deserialize;
use tauri::State;

use crate::mpv::Result;
use crate::player::Player;

/// Hz; the same as in ui/js/equalizer.js.
const BANDS: [u32; 10] = [60, 170, 310, 600, 1000, 3000, 6000, 12000, 14000, 16000];
/// dB, up and down.
const MOST: f64 = 12.0;
/// Softens the difference between loud and quiet, for films with quiet speech.
const EVEN_LOUDNESS: &str = "dynaudnorm=f=250:g=15:p=0.9";

/// The same names as in ui/js/effects.js.
#[derive(Deserialize, Clone, Copy, Debug, PartialEq)]
#[serde(rename_all = "kebab-case")]
pub enum Effect {
    Crystality,
    NoiseReduction,
    Reverb,
    VoiceRemoval,
    VoiceEmphasis,
    SwapChannels,
    LeftOnly,
    RightOnly,
}

/// In FFmpeg's words. What tells left from right needs exactly these two.
fn filter(effect: Effect) -> &'static str {
    match effect {
        Effect::Crystality => "crystalizer=i=2",
        Effect::NoiseReduction => "afftdn=nr=12:nf=-40",
        Effect::Reverb => "aecho=0.8:0.7:40|60:0.3|0.2",
        // voices are mostly in the middle, the same on both sides
        Effect::VoiceRemoval => {
            "aformat=channel_layouts=stereo,pan=stereo|c0=0.5*c0-0.5*c1|c1=0.5*c1-0.5*c0"
        }
        Effect::VoiceEmphasis => {
            "aformat=channel_layouts=stereo,dialoguenhance,pan=stereo|c0=0.3*c0+c2|c1=0.3*c1+c2"
        }
        Effect::SwapChannels => "aformat=channel_layouts=stereo,pan=stereo|c0=c1|c1=c0",
        Effect::LeftOnly => "aformat=channel_layouts=stereo,pan=stereo|c0=c0|c1=c0",
        Effect::RightOnly => "aformat=channel_layouts=stereo,pan=stereo|c0=c1|c1=c1",
    }
}

/// mpv's "af" for these gains (dB), none of which stands for no equalizer, and effects.
fn filters(even: bool, gains: &[f64], effects: &[Effect]) -> Result<String> {
    if !(gains.is_empty() || gains.len() == BANDS.len()) || gains.iter().any(|g| !g.is_finite()) {
        return Err("The equalizer needs a value for each of its bands.".into());
    }
    let heard = BANDS.iter().zip(gains).filter(|(_, gain)| **gain != 0.0);
    let bands =
        heard.map(|(f, gain)| format!("equalizer=f={f}:t=o:w=1:g={:.1}", gain.clamp(-MOST, MOST)));
    let all: Vec<String> = bands
        .chain(effects.iter().map(|e| filter(*e).to_string()))
        .chain(even.then(|| EVEN_LOUDNESS.to_string()))
        .collect();
    Ok(if all.is_empty() {
        String::new()
    } else {
        format!("lavfi=[{}]", all.join(","))
    })
}

#[tauri::command(async)]
pub fn sound_filters(
    player: State<Player>,
    even: bool,
    gains: Vec<f64>,
    effects: Vec<Effect>,
) -> Result<()> {
    player.mpv.set("af", &filters(even, &gains, &effects)?)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::mpv::{End, Event, Mpv};

    #[test]
    fn only_what_changes_the_sound_is_a_filter() {
        assert_eq!(filters(false, &[], &[]).unwrap(), "");
        assert_eq!(filters(false, &[0.0; 10], &[]).unwrap(), "");
        assert_eq!(
            filters(true, &[], &[]).unwrap(),
            format!("lavfi=[{EVEN_LOUDNESS}]")
        );
        let mut gains = [0.0; 10];
        (gains[0], gains[9]) = (3.0, -99.0);
        let bass = "equalizer=f=60:t=o:w=1:g=3.0,equalizer=f=16000:t=o:w=1:g=-12.0";
        assert_eq!(
            filters(true, &gains, &[]).unwrap(),
            format!("lavfi=[{bass},{EVEN_LOUDNESS}]")
        );
    }

    #[test]
    fn effects_come_after_the_equalizer_and_before_evening_out() {
        let swap: Effect = serde_json::from_str("\"swap-channels\"").unwrap();
        let mut gains = [0.0; 10];
        gains[0] = 3.0;
        let all = filters(true, &gains, &[swap]).unwrap();
        let places = ["equalizer=", "pan=stereo|c0=c1", "dynaudnorm"].map(|f| all.find(f).unwrap());
        assert!(places.is_sorted());
    }

    /// How loud (left, right) a low tone on the left and a high one on the right are after this "af".
    fn heard(af: &str) -> (f64, f64, Vec<u8>) {
        const TONES: &str =
            "av://lavfi:aevalsrc=0.4*sin(2*PI*300*t)|0.2*sin(2*PI*900*t):s=48000:d=1";
        let dir = tempfile::tempdir().unwrap();
        let file = dir.path().join("a.wav");
        let mpv = Mpv::new(&[
            ("ao", "pcm"),
            ("ao-pcm-file", &file.to_string_lossy()),
            ("audio-format", "s16"),
            ("audio-samplerate", "48000"),
            ("af", af),
        ])
        .unwrap();
        mpv.command(&["loadfile", TONES]).unwrap();
        mpv.events(|event| {
            if let Event::Ended(end) = event {
                assert_eq!(end, End::Finished, "{af}");
                drop(mpv.command(&["quit"]));
            }
            None
        });
        drop(mpv);
        let bytes = std::fs::read(&file).unwrap();
        // the last 0.5 s, when every filter is under way
        let sound = bytes[bytes.len() - 96_000..].to_vec();
        let side = |at: usize| {
            let all = sound.chunks_exact(4);
            let power = all.map(|f| f64::from(i16::from_le_bytes([f[at], f[at + 1]])).powi(2));
            (power.sum::<f64>() / 24_000.0).sqrt()
        };
        (side(0), side(2), sound.clone())
    }

    #[test]
    fn every_effect_is_heard() {
        let (left, right, plain) = heard("");
        assert!(left > right * 1.8, "{left} {right}");
        for effect in [
            Effect::Crystality,
            Effect::NoiseReduction,
            Effect::Reverb,
            Effect::VoiceRemoval,
            Effect::VoiceEmphasis,
            Effect::SwapChannels,
            Effect::LeftOnly,
            Effect::RightOnly,
        ] {
            let (l, r, sound) = heard(&filters(false, &[], &[effect]).unwrap());
            assert!(sound != plain && l + r > 100.0, "{effect:?}: {l} {r}");
            let same = |a: f64, b: f64| (a - b).abs() < 0.02 * b;
            let right_sides = match effect {
                Effect::SwapChannels => same(l, right) && same(r, left),
                Effect::LeftOnly => same(l, left) && same(r, left),
                Effect::RightOnly => same(l, right) && same(r, right),
                _ => true,
            };
            assert!(right_sides, "{effect:?}: {l} {r}, was {left} {right}");
        }
    }

    #[test]
    fn wrong_values_are_refused() {
        assert!(filters(false, &[1.0], &[]).is_err());
        assert!(filters(false, &[f64::NAN; 10], &[]).is_err());
    }
}
