//! What several speakers said, each recognized separately, as one transcript in the order it was said.

use crate::engine::{Speaker, Word};

/// A pause (s) after which the same speaker goes on in a new paragraph.
const PAUSE: f32 = 4.0;

/// Some sentences of one speaker that became final together.
struct Turn {
    speaker: Speaker,
    words: Vec<Word>,
}

#[derive(Default)]
pub struct Conversation {
    /// By start.
    turns: Vec<Turn>,
    /// All words, with paragraph breaks.
    text: Vec<Word>,
}

impl Conversation {
    /// Adds what `speaker` said. A long sentence becomes final after a short one said meanwhile, so it can belong
    /// further up: returns the place from which the text is now different, and the text from there on.
    pub fn add(&mut self, speaker: Speaker, words: Vec<Word>) -> (usize, Vec<Word>) {
        let Some(start) = words.first().map(|w| w.start) else { return (self.text.len(), Vec::new()) };
        let words = words.into_iter().map(|w| Word { speaker: Some(speaker), ..w }).collect();
        let at = self.turns.partition_point(|t| t.words[0].start <= start);
        self.turns.insert(at, Turn { speaker, words });
        let text = self.write();
        let same = self.text.iter().zip(&text).take_while(|(a, b)| a == b).count();
        self.text = text;
        (same, self.text[same..].to_vec())
    }

    fn write(&self) -> Vec<Word> {
        let mut text: Vec<Word> = Vec::new();
        let mut before: Option<&Turn> = None;
        for turn in &self.turns {
            if let (Some(before), Some(end)) = (before, text.last().map(|w| w.end))
                && (before.speaker != turn.speaker || turn.words[0].start - end > PAUSE)
            {
                text.push(Word { text: "\n\n".into(), start: end, end, join: true, speaker: None });
            }
            text.extend_from_slice(&turn.words);
            before = Some(turn);
        }
        text
    }
}

#[cfg(test)]
mod tests {
    use Speaker::{Others, You};

    use super::*;

    fn said(text: &str, start: f32) -> Vec<Word> {
        vec![Word { text: text.into(), start, end: start + 1.0, join: false, speaker: None }]
    }

    fn show(words: &[Word]) -> String {
        words.iter().map(|w| if w.join { "|" } else { &w.text }).collect::<Vec<_>>().join(" ")
    }

    #[test]
    fn speakers_take_turns_in_paragraphs() {
        let mut c = Conversation::default();
        c.add(You, said("Hello.", 0.0));
        assert_eq!(c.add(You, said("Ready?", 1.5)).0, 1, "goes on in the same paragraph");
        let (from, new) = c.add(Others, said("Yes.", 3.0));
        assert_eq!((from, show(&new)), (2, "| Yes.".into()));
        assert_eq!(show(&c.text), "Hello. Ready? | Yes.");
        assert_eq!(c.text[0].speaker, Some(You));
        assert_eq!(c.text[3].speaker, Some(Others));
    }

    #[test]
    fn what_was_said_first_comes_first_even_if_final_later() {
        let mut c = Conversation::default();
        c.add(You, said("One.", 0.0));
        c.add(Others, said("Mhm.", 5.0));
        let (from, new) = c.add(You, said("Long.", 2.0));
        assert_eq!((from, show(&new)), (1, "Long. | Mhm.".into()));
    }

    #[test]
    fn a_long_pause_starts_a_paragraph() {
        let mut c = Conversation::default();
        c.add(You, said("Before.", 0.0));
        c.add(You, said("After.", 30.0));
        assert_eq!(show(&c.text), "Before. | After.");
    }

    #[test]
    fn nothing_said_changes_nothing() {
        let mut c = Conversation::default();
        c.add(You, said("One.", 0.0));
        assert_eq!(c.add(Others, Vec::new()), (1, Vec::new()));
    }
}
