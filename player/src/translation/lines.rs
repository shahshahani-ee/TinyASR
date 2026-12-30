//! The lines of a subtitle track. The player knows only those it has come to, so a second mpv runs through the file.

use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Duration;

use serde::Deserialize;
use speech::error::{Error, Result};
use speech::export::Cue;

use crate::mpv::{End, Event, Mpv};
use crate::track;

const LOOK: Duration = Duration::from_millis(100);
/// A file of subtitles is read at once; when nothing was added in this many looks, that was all.
const SETTLED: u32 = 5;
/// Begins this much (s) before the playback, for a line that is seen already.
const LEAD: f32 = 10.0;
/// For lines that don't say how long they are shown (s).
const SHOWN: f32 = 4.0;
/// Subtitles that are pictures.
const PICTURES: &[&str] = &["hdmv_pgs_subtitle", "dvd_subtitle", "dvb_subtitle", "xsub"];

/// A text track of what is playing.
#[derive(Clone, Debug, PartialEq)]
pub struct TextTrack {
    pub id: i64,
    /// As the file says, if it does.
    pub language: Option<String>,
    path: String,
    /// A file of its own.
    external: Option<String>,
    /// Without sound, the pictures have to be run through.
    has_sound: bool,
}

#[derive(Deserialize)]
struct Line {
    text: String,
    start: f32,
    end: Option<f32>,
}

fn decode(e: impl ToString) -> Error {
    Error::Decode(e.to_string())
}

/// The subtitles to translate: what is shown, or else the first ones that can be.
pub fn choose(mpv: &Mpv, path: String) -> Result<TextTrack> {
    let is_ours = |t: &serde_json::Value| {
        track::is_from(t, track::TRANSLATION) || track::is_from(t, track::SPEECH)
    };
    let is_picture =
        |t: &serde_json::Value| t["codec"].as_str().is_some_and(|c| PICTURES.contains(&c));
    let tracks: Vec<_> = track::subtitles(mpv)
        .into_iter()
        .filter(|t| !is_ours(t))
        .collect();
    let shown = tracks.iter().find(|t| t["selected"] == true);
    let found = shown
        .or_else(|| tracks.iter().find(|t| !is_picture(t)))
        .or(tracks.first());
    let Some(found) = found else {
        return Err(Error::Recognizer(
            "There are no subtitles to translate.".into(),
        ));
    };
    if is_picture(found) {
        return Err(Error::Recognizer(
            "These subtitles are pictures, not text, so they can't be translated. Those made from speech can (S)."
                .into(),
        ));
    }
    let word = |name: &str| found[name].as_str().map(String::from);
    Ok(TextTrack {
        id: found["id"].as_i64().unwrap_or(1),
        language: word("lang"),
        path,
        external: word("external-filename"),
        has_sound: mpv.get("current-tracks/audio/id").is_some(),
    })
}

impl TextTrack {
    /// Hands over all lines known so far, whenever there are more, beginning with those near `position` (s).
    pub fn read(&self, position: f32, stop: &AtomicBool, mut on: impl FnMut(&[Cue])) -> Result<()> {
        let from = (position - LEAD).max(0.0);
        let mut all = Vec::new();
        let mut parts = vec![(from, None)];
        if from > 0.0 && self.external.is_none() {
            parts.push((0.0, Some(from)));
        }
        for (from, to) in parts {
            let before = all.clone();
            self.read_part(from, to, stop, |lines| {
                all = merged(&before, lines);
                on(&all);
            })?;
        }
        Ok(())
    }

    fn read_part(
        &self,
        from: f32,
        to: Option<f32>,
        stop: &AtomicBool,
        mut on: impl FnMut(Vec<Cue>),
    ) -> Result<()> {
        let mpv = self.start(from, to)?;
        let mut failure = None;
        let (mut count, mut same) = (0, 0);
        let mut ending = false;
        mpv.events(|event| {
            // Fails if it is ending already.
            let quit = || drop(mpv.command(&["quit"]));
            match event {
                Event::Shutdown => return None,
                Event::Ended(end) => {
                    failure = match end {
                        End::Failed(e) => Some(e),
                        End::Finished | End::Stopped => None,
                    };
                    quit();
                }
                Event::Loaded => {
                    if let Some(file) = &self.external
                        && let Err(e) = mpv.command(&["sub-add", file, "select"])
                    {
                        failure = Some(e);
                        quit();
                    }
                }
                _ => {}
            }
            // asked first: then the lines are all there
            let ended = mpv.get("eof-reached").as_deref() == Some("yes");
            let lines = lines_of(&mpv);
            if ending {
                // the lines are being forgotten
                return Some(LOOK);
            }
            same = if lines.len() == count { same + 1 } else { 0 };
            if lines.len() != count {
                count = lines.len();
                on(lines);
            }
            let settled = self.external.is_some() && count > 0 && same >= SETTLED;
            if ended || settled || stop.load(Ordering::Relaxed) {
                ending = true;
                quit();
            }
            Some(LOOK)
        });
        if stop.load(Ordering::Relaxed) {
            return Err(Error::Cancelled);
        }
        failure.map_or(Ok(()), |e| Err(decode(e)))
    }

    fn start(&self, from: f32, to: Option<f32>) -> Result<Mpv> {
        let (id, from) = (self.id.to_string(), from.to_string());
        let to = to.map_or("none".into(), |t| t.to_string());
        let external = self.external.is_some();
        let silence = external || !self.has_sound;
        let mpv = Mpv::new(&[
            ("idle", "yes"),
            // the end is where its lines can still be read
            ("keep-open", "yes"),
            (
                "vid",
                if external || self.has_sound {
                    "no"
                } else {
                    "auto"
                },
            ),
            ("vo", "null"),
            ("aid", if silence && !external { "no" } else { "auto" }),
            ("ao", "null"),
            ("ao-null-untimed", "yes"),
            ("untimed", "yes"),
            ("audio-display", "no"),
            ("sid", if external { "no" } else { &id }),
            ("sub-auto", "no"),
            ("audio-file-auto", "no"),
            ("autocreate-playlist", "no"),
            ("resume-playback", "no"),
            ("start", if external { "none" } else { &from }),
            ("end", if external { "none" } else { &to }),
            ("media-controls", "no"),
            ("ytdl", "no"),
            ("osc", "no"),
            ("load-scripts", "no"),
            ("load-stats-overlay", "no"),
            ("load-console", "no"),
            ("load-select", "no"),
            ("load-positioning", "no"),
            ("load-commands", "no"),
        ])
        .map_err(decode)?;
        // subtitles alone are nothing mpv would play
        let path = if external {
            "av://lavfi:anullsrc"
        } else {
            &self.path
        };
        mpv.command(&["loadfile", path]).map_err(decode)?;
        Ok(mpv)
    }
}

fn lines_of(mpv: &Mpv) -> Vec<Cue> {
    let list = mpv.get("sub-lines").unwrap_or_default();
    let lines: Vec<Line> = serde_json::from_str(&list).unwrap_or_default();
    let cue = |l: Line| Cue {
        start: l.start,
        end: l.end.filter(|e| *e > l.start).unwrap_or(l.start + SHOWN),
        text: l.text.trim().into(),
    };
    lines
        .into_iter()
        .map(cue)
        .filter(|c| !c.text.is_empty())
        .collect()
}

/// Both in order of time, and what is in both only once.
fn merged(before: &[Cue], new: Vec<Cue>) -> Vec<Cue> {
    let mut all = [before, &new].concat();
    all.sort_by(|a, b| a.start.total_cmp(&b.start));
    let mut out: Vec<Cue> = Vec::with_capacity(all.len());
    for cue in all {
        let same_time = out.iter().rev().take_while(|c| c.start == cue.start);
        if !same_time.into_iter().any(|c| c.text == cue.text) {
            out.push(cue);
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parts_are_put_in_order_without_doubles() {
        let cue = |start: f32, text: &str| Cue {
            start,
            end: start + 1.0,
            text: text.into(),
        };
        let all = merged(
            &[cue(5.0, "c"), cue(7.0, "d")],
            vec![cue(1.0, "a"), cue(5.0, "b"), cue(5.0, "c")],
        );
        let texts: Vec<_> = all.iter().map(|c| c.text.as_str()).collect();
        assert_eq!(texts, ["a", "c", "b", "d"]);
    }
}
