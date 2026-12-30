//! Subtitles cut sentences to pieces. They are put together again to be translated, since a piece alone would be
//! translated badly, and the translation is spread over the time of the pieces.

use std::ops::Range;

use speech::export::{Cue, ends_sentence};

/// A sentence doesn't go on after a pause of this length (s)…
const PAUSE: f32 = 1.5;
/// …and is given up on after this many pieces or letters: some subtitles have no full stops.
const MOST_PIECES: usize = 4;
const MOST_LETTERS: usize = 300;
/// How much nearer to the best place (in letters) a cut after a comma or full stop counts as being.
const PUNCTUATION_BONUS: isize = 8;

/// Some subtitles that are translated together.
#[derive(Debug, PartialEq)]
pub struct Sentence {
    pub cues: Range<usize>,
    pub text: String,
}

fn is_dialog(text: &str) -> bool {
    text.lines()
        .any(|l| l.trim_start().starts_with(['-', '–', '—', '‐']))
}

/// Each speaker has a line of a dialog; other line breaks are only there because a line was full.
fn flat(text: &str) -> String {
    if is_dialog(text) {
        text.trim().into()
    } else {
        text.split_whitespace().collect::<Vec<_>>().join(" ")
    }
}

pub fn sentences(cues: &[Cue]) -> Vec<Sentence> {
    let mut all: Vec<Sentence> = Vec::new();
    for (i, cue) in cues.iter().enumerate() {
        let text = flat(&cue.text);
        let before = i.checked_sub(1).map(|b| &cues[b]);
        match (all.last_mut(), before) {
            (Some(last), Some(before)) if goes_on(last, before, cue, &text) => {
                last.cues.end = i + 1;
                last.text.push(' ');
                last.text.push_str(&text);
            }
            _ => all.push(Sentence {
                cues: i..i + 1,
                text,
            }),
        }
    }
    all
}

fn goes_on(sentence: &Sentence, before: &Cue, cue: &Cue, text: &str) -> bool {
    // signs in the picture are there at the same time as what is said
    let follows = cue.start >= before.end - 0.1 && cue.start - before.end < PAUSE;
    follows
        && sentence.cues.len() < MOST_PIECES
        && sentence.text.chars().count() + text.chars().count() < MOST_LETTERS
        && has_letters(&sentence.text)
        && has_letters(text)
        && !ends_sentence(sentence.text.trim_end())
        && !sentence.text.ends_with([']', '♪', ':'])
        && !text.starts_with(['[', '(', '♪'])
        && !is_dialog(&sentence.text)
        && !is_dialog(text)
}

pub fn has_letters(text: &str) -> bool {
    text.chars().any(char::is_alphabetic)
}

/// The translated subtitles for `cues`, which are the pieces of one sentence. `both`: with the original beneath.
pub fn spread(cues: &[Cue], translation: &str, both: bool) -> Vec<Cue> {
    let original = |cue: &Cue| {
        if both {
            format!("\n{}", cue.text)
        } else {
            String::new()
        }
    };
    let weights: Vec<usize> = cues.iter().map(|c| c.text.chars().count().max(1)).collect();
    if let Some(parts) = cut(translation, &weights) {
        return cues
            .iter()
            .zip(parts)
            .map(|(cue, part)| Cue {
                text: part + &original(cue),
                ..cue.clone()
            })
            .collect();
    }
    // Too short to be cut: all of it for the whole time.
    let (Some(first), Some(last)) = (cues.first(), cues.last()) else {
        return Vec::new();
    };
    let mut text = translation.trim().to_string();
    if both {
        text.extend(cues.iter().map(original));
    }
    vec![Cue {
        start: first.start,
        end: last.end,
        text,
    }]
}

/// Chinese and Japanese have no spaces, and can be cut nearly anywhere.
fn is_ideographic(c: char) -> bool {
    matches!(c, '\u{3040}'..='\u{30ff}' | '\u{3400}'..='\u{4dbf}' | '\u{4e00}'..='\u{9fff}')
}

fn is_punctuation(c: char) -> bool {
    matches!(
        c,
        ',' | '.'
            | ';'
            | ':'
            | '!'
            | '?'
            | '…'
            | '،'
            | '؛'
            | '؟'
            | '、'
            | '。'
            | '，'
            | '！'
            | '？'
    )
}

/// Cuts `text` into as many parts as there are weights, about as long as these say; None if there are too few places.
fn cut(text: &str, weights: &[usize]) -> Option<Vec<String>> {
    let letters: Vec<char> = text.trim().chars().collect();
    let is_place = |i: usize| {
        let (before, after) = (letters[i - 1], letters[i]);
        before.is_whitespace()
            || (is_ideographic(after) && (is_ideographic(before) || is_punctuation(before)))
    };
    let places: Vec<usize> = (1..letters.len()).filter(|&i| is_place(i)).collect();
    let cuts = weights.len().checked_sub(1)?;
    if places.len() < cuts {
        return None;
    }
    let all: usize = weights.iter().sum();
    let mut parts = Vec::with_capacity(weights.len());
    let (mut from, mut next, mut weight) = (0, 0, 0);
    for (n, w) in weights[..cuts].iter().enumerate() {
        weight += w;
        let best = letters.len() * weight / all;
        let badness = |i: usize| {
            let end = letters[..i].iter().rev().find(|c| !c.is_whitespace());
            let bonus = if end.is_some_and(|c| is_punctuation(*c)) {
                PUNCTUATION_BONUS
            } else {
                0
            };
            i.abs_diff(best) as isize - bonus
        };
        // leaves a place for each cut that is still to come
        let last = places.len() - (cuts - n - 1);
        let at = (next..last).min_by_key(|&p| badness(places[p]))?;
        parts.push(letters[from..places[at]].iter().collect::<String>());
        (from, next) = (places[at], at + 1);
    }
    parts.push(letters[from..].iter().collect());
    Some(parts.into_iter().map(|p| p.trim().to_string()).collect())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn cue(start: f32, end: f32, text: &str) -> Cue {
        Cue {
            start,
            end,
            text: text.into(),
        }
    }

    fn texts(cues: &[Cue]) -> Vec<String> {
        sentences(cues).into_iter().map(|s| s.text).collect()
    }

    #[test]
    fn a_sentence_is_put_together_from_its_pieces() {
        let cues = [
            cue(0.0, 2.0, "He said he would be\nback before midnight,"),
            cue(2.1, 4.0, "and I believed him."),
            cue(4.1, 5.0, "Why?"),
        ];
        assert_eq!(
            sentences(&cues),
            [
                Sentence {
                    cues: 0..2,
                    text: "He said he would be back before midnight, and I believed him.".into()
                },
                Sentence {
                    cues: 2..3,
                    text: "Why?".into()
                },
            ]
        );
    }

    #[test]
    fn what_does_not_belong_together_stays_apart() {
        let after = |start, text| texts(&[cue(0.0, 2.0, "and then"), cue(start, 9.0, text)]).len();
        assert_eq!(after(2.0, "he left"), 1);
        assert_eq!(after(4.0, "he left"), 2, "a pause");
        assert_eq!(after(0.0, "EXIT"), 2, "at the same time");
        assert_eq!(after(2.0, "[door slams]"), 2);
        assert_eq!(after(2.0, "- No.\n- Yes."), 2);
        assert_eq!(after(2.0, "♪"), 2);
        let endless: Vec<Cue> = (0..12)
            .map(|i| cue(i as f32, i as f32 + 0.9, "no full stops here"))
            .collect();
        assert_eq!(texts(&endless).len(), 3);
        assert!(sentences(&[]).is_empty());
    }

    #[test]
    fn speakers_keep_their_lines() {
        assert_eq!(
            texts(&[cue(0.0, 1.0, "- Hi.\n- Hello.")]),
            ["- Hi.\n- Hello."]
        );
    }

    #[test]
    fn a_translation_is_spread_over_the_pieces() {
        let cues = [
            cue(0.0, 2.0, "He said he would be back before midnight,"),
            cue(2.1, 4.0, "and I believed him."),
        ];
        let german = "Er sagte, er würde vor Mitternacht zurückkommen, und ich glaubte ihm.";
        let out = spread(&cues, german, false);
        assert_eq!(
            out,
            [
                cue(0.0, 2.0, "Er sagte, er würde vor Mitternacht zurückkommen,"),
                cue(2.1, 4.0, "und ich glaubte ihm."),
            ]
        );
        let out = spread(&cues, german, true);
        assert_eq!(out[1].text, "und ich glaubte ihm.\nand I believed him.");
    }

    #[test]
    fn languages_without_spaces_are_cut_too() {
        let cues = [cue(0.0, 1.0, "He came back,"), cue(1.0, 2.0, "and I went.")];
        let out = spread(&cues, "彼は戻ってきた、そして私は行った。", false);
        assert_eq!(out[0].text, "彼は戻ってきた、");
        assert_eq!(out[1].text, "そして私は行った。");
    }

    #[test]
    fn what_cannot_be_cut_is_shown_all_the_time() {
        let cues = [cue(0.0, 1.0, "Go"), cue(1.0, 2.0, "away")];
        assert_eq!(
            spread(&cues, "Verschwinde", false),
            [cue(0.0, 2.0, "Verschwinde")]
        );
        assert_eq!(
            spread(&cues, "Verschwinde", true)[0].text,
            "Verschwinde\nGo\naway"
        );
        assert!(spread(&[], "x", false).is_empty());
    }

    #[test]
    fn every_part_gets_something() {
        let parts = cut("a b c", &[100, 1, 1]).unwrap();
        assert_eq!(parts, ["a", "b", "c"]);
        let parts = cut("a b c", &[1, 1, 100]).unwrap();
        assert_eq!(parts, ["a", "b", "c"]);
    }
}
