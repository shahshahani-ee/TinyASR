//! What is done to the sound before it is heard: the equalizer, and evening out loud and quiet.

use tauri::State;

use crate::mpv::Result;
use crate::player::Player;

/// Hz; the same as in ui/js/equalizer.js.
const BANDS: [u32; 10] = [60, 170, 310, 600, 1000, 3000, 6000, 12000, 14000, 16000];
/// dB, up and down.
const MOST: f64 = 12.0;
/// Softens the difference between loud and quiet, for films with quiet speech.
const EVEN_LOUDNESS: &str = "dynaudnorm=f=250:g=15:p=0.9";

/// mpv's "af" for these gains (dB), none of which stands for no equalizer.
fn filters(even: bool, gains: &[f64]) -> Result<String> {
    if !(gains.is_empty() || gains.len() == BANDS.len()) || gains.iter().any(|g| !g.is_finite()) {
        return Err("The equalizer needs a value for each of its bands.".into());
    }
    let heard = BANDS.iter().zip(gains).filter(|(_, gain)| **gain != 0.0);
    let bands =
        heard.map(|(f, gain)| format!("equalizer=f={f}:t=o:w=1:g={:.1}", gain.clamp(-MOST, MOST)));
    let all: Vec<String> = bands
        .chain(even.then(|| EVEN_LOUDNESS.to_string()))
        .collect();
    Ok(if all.is_empty() {
        String::new()
    } else {
        format!("lavfi=[{}]", all.join(","))
    })
}

#[tauri::command(async)]
pub fn sound_filters(player: State<Player>, even: bool, gains: Vec<f64>) -> Result<()> {
    player.mpv.set("af", &filters(even, &gains)?)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_what_changes_the_sound_is_a_filter() {
        assert_eq!(filters(false, &[]).unwrap(), "");
        assert_eq!(filters(false, &[0.0; 10]).unwrap(), "");
        assert_eq!(
            filters(true, &[]).unwrap(),
            format!("lavfi=[{EVEN_LOUDNESS}]")
        );
        let mut gains = [0.0; 10];
        (gains[0], gains[9]) = (3.0, -99.0);
        let bass = "equalizer=f=60:t=o:w=1:g=3.0,equalizer=f=16000:t=o:w=1:g=-12.0";
        assert_eq!(
            filters(true, &gains).unwrap(),
            format!("lavfi=[{bass},{EVEN_LOUDNESS}]")
        );
    }

    #[test]
    fn wrong_values_are_refused() {
        assert!(filters(false, &[1.0]).is_err());
        assert!(filters(false, &[f64::NAN; 10]).is_err());
    }
}
