//! Transcripts as files: plain text and subtitles.

use std::fmt::Write;

use serde::Deserialize;

use crate::engine::{Speaker, Word};

#[derive(Clone, Copy, Debug, Deserialize, PartialEq)]
#[serde(rename_all = "lowercase")]
pub enum Format {
    Txt,
    Srt,
    Vtt,
}

/// A subtitle stays readable up to about two lines of 42 letters (Chinese and the like count double) and 6 s.
const CUE_COLUMNS: usize = 84;
const CUE_SECONDS: f32 = 6.0;
/// A pause that ends a subtitle.
const CUE_GAP: f32 = 0.8;
/// Columns from which the end of a sentence ends a subtitle.
const CUE_SENTENCE: usize = 30;

/// One subtitle.
#[derive(Clone, Debug, PartialEq)]
pub struct Cue {
    pub start: f32,
    pub end: f32,
    pub text: String,
}

impl Format {
    pub fn extension(self) -> &'static str {
        match self {
            Format::Txt => "txt",
            Format::Srt => "srt",
            Format::Vtt => "vtt",
        }
    }

    pub fn description(self) -> &'static str {
        match self {
            Format::Txt => "Text",
            Format::Srt => "SubRip subtitles",
            Format::Vtt => "WebVTT subtitles",
        }
    }

    pub fn write(self, words: &[Word]) -> String {
        match self {
            Format::Txt => format!("{}\n", named_text(words).trim()),
            Format::Srt => srt(&to_cues(words, |cue| match cue[0].speaker {
                Some(s) => format!("{}: {}", name(s), text(cue)),
                None => text(cue),
            })),
            Format::Vtt => vtt(&to_cues(words, |cue| {
                let text = escaped(&text(cue));
                cue[0].speaker.map_or(text.clone(), |s| format!("<v {}>{text}", name(s)))
            })),
        }
    }

    /// The same for subtitles that are not made of timed words.
    pub fn write_cues(self, cues: &[Cue]) -> String {
        match self {
            Format::Txt => cues.iter().map(|c| format!("{}\n", c.text)).collect(),
            Format::Srt => srt(cues),
            Format::Vtt => vtt(&cues.iter().map(|c| Cue { text: escaped(&c.text), ..c.clone() }).collect::<Vec<_>>()),
        }
    }
}

/// Paragraph breaks come as words made of newlines.
fn is_break(w: &Word) -> bool {
    w.text.trim().is_empty()
}

fn name(speaker: Speaker) -> &'static str {
    match speaker {
        Speaker::You => "You",
        Speaker::Others => "Others",
    }
}

/// The text, with a name wherever another speaker begins.
fn named_text(words: &[Word]) -> String {
    let mut out = String::new();
    let mut before = None;
    for paragraph in words.split_inclusive(is_break) {
        let speaker = paragraph[0].speaker;
        if let Some(s) = speaker.filter(|_| speaker != before) {
            out.push_str(name(s));
            out.push_str(": ");
        }
        out.push_str(&text(paragraph));
        before = speaker;
    }
    out
}

fn text(words: &[Word]) -> String {
    let mut out = String::new();
    for w in words {
        if !w.join && !out.is_empty() && !out.ends_with('\n') {
            out.push(' ');
        }
        out.push_str(&w.text);
    }
    out
}

fn columns(s: &str) -> usize {
    // Kana, CJK ideographs, Hangul and full-width forms
    s.chars().map(|c| if matches!(c, '\u{1100}'..='\u{11ff}' | '\u{2e80}'..='\u{d7ff}' | '\u{f900}'..='\u{faff}' | '\u{ff00}'..='\u{ff60}') { 2 } else { 1 }).sum()
}

pub fn ends_sentence(s: &str) -> bool {
    s.trim_end_matches(['"', '\'', '”', '»', '」', ')']).ends_with(['.', '!', '?', '…', '。', '！', '？', '؟', '۔', '।', '።', '။', '։'])
}

fn cues(words: &[Word]) -> Vec<&[Word]> {
    let mut out = Vec::new();
    let mut from = 0;
    let mut width = 0;
    for (i, w) in words.iter().enumerate() {
        if is_break(w) {
            out.push(&words[from..i]);
            (from, width) = (i + 1, 0);
            continue;
        }
        if i > from {
            let before = &words[i - 1];
            let full = width + columns(&w.text) + 1 > CUE_COLUMNS || w.end - words[from].start > CUE_SECONDS;
            let pause = w.start - before.end > CUE_GAP;
            if full || pause || (width >= CUE_SENTENCE && ends_sentence(&before.text)) {
                out.push(&words[from..i]);
                (from, width) = (i, 0);
            }
        }
        width += columns(&w.text) + usize::from(!w.join);
    }
    out.push(&words[from..]);
    out.retain(|cue| !cue.is_empty());
    out
}

/// Words as subtitles of a readable length, in order of their start.
pub fn cues_of(words: &[Word]) -> Vec<Cue> {
    to_cues(words, text)
}

fn to_cues(words: &[Word], show: impl Fn(&[Word]) -> String) -> Vec<Cue> {
    let cue = |c: &[Word]| Cue { start: c[0].start, end: c[c.len() - 1].end, text: show(c) };
    let mut cues: Vec<Cue> = cues(words).into_iter().map(cue).collect();
    // speakers overlap, but subtitles must be in order of their start
    cues.sort_by(|a, b| a.start.total_cmp(&b.start));
    cues
}

fn escaped(text: &str) -> String {
    text.replace('&', "&amp;").replace('<', "&lt;")
}

fn srt(cues: &[Cue]) -> String {
    subtitles(cues, "", ',')
}

fn vtt(cues: &[Cue]) -> String {
    subtitles(cues, "WEBVTT\n\n", '.')
}

fn subtitles(cues: &[Cue], header: &str, decimal: char) -> String {
    let mut out = String::from(header);
    for (i, Cue { start, end, text }) in cues.iter().enumerate() {
        // Writing to a String can't fail.
        let _ = write!(
            out,
            "{}\n{} --> {}\n{text}\n\n",
            i + 1,
            timestamp(*start, decimal),
            timestamp(end.max(*start), decimal),
        );
    }
    out
}

fn timestamp(seconds: f32, decimal: char) -> String {
    let ms = (f64::from(seconds.max(0.0)) * 1000.0).round() as u64;
    let (h, m, s) = (ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60);
    format!("{h:02}:{m:02}:{s:02}{decimal}{:03}", ms % 1000)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn w(text: &str, start: f32, end: f32) -> Word {
        Word { text: text.into(), start, end, join: false, speaker: None }
    }

    fn joined(text: &str, start: f32, end: f32) -> Word {
        Word { join: true, ..w(text, start, end) }
    }

    #[test]
    fn text_has_spaces_only_where_they_belong() {
        let words = [w("Hello,", 0.0, 0.5), w("world.", 0.6, 1.0), joined("\n\n", 1.0, 1.0), w("你", 2.0, 2.1), joined("好", 2.1, 2.2)];
        assert_eq!(Format::Txt.write(&words), "Hello, world.\n\n你好\n");
        assert_eq!(Format::Txt.write(&[]), "\n");
    }

    #[test]
    fn subtitles_are_numbered_and_timed() {
        let words = [w("One", 0.0, 0.5), w("two.", 0.6, 1.0), joined("\n", 1.0, 1.0), w("Three", 3661.5, 3662.25)];
        assert_eq!(
            Format::Srt.write(&words),
            "1\n00:00:00,000 --> 00:00:01,000\nOne two.\n\n2\n01:01:01,500 --> 01:01:02,250\nThree\n\n"
        );
        assert!(Format::Vtt.write(&words).starts_with("WEBVTT\n\n1\n00:00:00.000 --> 00:00:01.000\n"));
        assert_eq!(Format::Srt.write(&[]), "");
    }

    #[test]
    fn cues_are_written_in_every_format() {
        let cues = [Cue { start: 1.0, end: 2.5, text: "A < B\nC".into() }];
        assert_eq!(Format::Srt.write_cues(&cues), "1\n00:00:01,000 --> 00:00:02,500\nA < B\nC\n\n");
        assert_eq!(Format::Vtt.write_cues(&cues), "WEBVTT\n\n1\n00:00:01.000 --> 00:00:02.500\nA &lt; B\nC\n\n");
        assert_eq!(Format::Txt.write_cues(&cues), "A < B\nC\n");
    }

    #[test]
    fn speakers_are_named() {
        let by = |speaker, word: Word| Word { speaker: Some(speaker), ..word };
        let words = [
            by(Speaker::You, w("Ready?", 0.0, 0.5)),
            joined("\n\n", 0.5, 0.5),
            by(Speaker::Others, w("Yes", 1.0, 1.5)),
            by(Speaker::Others, w("<&>.", 1.5, 2.0)),
            joined("\n\n", 2.0, 2.0),
            by(Speaker::Others, w("Go.", 9.0, 9.5)),
        ];
        assert_eq!(Format::Txt.write(&words), "You: Ready?\n\nOthers: Yes <&>.\n\nGo.\n");
        let srt = Format::Srt.write(&words);
        assert!(srt.contains("\nYou: Ready?\n") && srt.contains("\nOthers: Yes <&>.\n") && srt.contains("\nOthers: Go.\n"));
        assert!(Format::Vtt.write(&words).contains("\n<v Others>Yes &lt;&amp;>.\n"));
    }

    #[test]
    fn subtitles_are_in_time_order_when_speakers_overlap() {
        let by = |speaker, word: Word| Word { speaker: Some(speaker), ..word };
        let words = [
            by(Speaker::You, w("First.", 0.0, 2.0)),
            by(Speaker::You, w("Second.", 8.0, 10.0)),
            joined("\n\n", 10.0, 10.0),
            by(Speaker::Others, w("Mhm.", 5.0, 5.5)),
        ];
        let srt = Format::Srt.write(&words);
        let at = |text| srt.find(text).unwrap();
        assert!(at("You: First.") < at("Others: Mhm.") && at("Others: Mhm.") < at("You: Second."), "{srt}");
    }

    #[test]
    fn subtitles_stay_short() {
        let words: Vec<Word> = (0..200).map(|i| w("word", i as f32 * 0.3, i as f32 * 0.3 + 0.25)).collect();
        let cues = cues(&words);
        assert_eq!(cues.iter().map(|c| c.len()).sum::<usize>(), 200, "no word is lost");
        for c in cues {
            assert!(text(c).len() <= CUE_COLUMNS && c[c.len() - 1].end - c[0].start <= CUE_SECONDS);
        }
    }

    #[test]
    fn subtitles_break_at_pauses_and_sentences() {
        let words = [w("Before", 0.0, 0.4), w("pause", 0.5, 0.9), w("after", 3.0, 3.4)];
        assert_eq!(cues(&words).len(), 2);
        let words = [w("A sentence long enough to be a subtitle.", 0.0, 2.0), w("Next", 2.1, 2.4)];
        assert_eq!(cues(&words).len(), 2);
        let words = [w("Yes.", 0.0, 0.3), w("No.", 0.4, 0.7)];
        assert_eq!(cues(&words).len(), 1);
    }
}
