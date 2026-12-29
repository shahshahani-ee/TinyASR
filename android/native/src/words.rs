//! Words as text, the way the app also stores them (Words.kt): a line for each word with its text, start and end in
//! hundredths of a second, and 1 if it is written without a space before it, separated by tabs.

use std::fmt::Write;

use tinyasr::Word;

pub fn encode(words: &[Word]) -> String {
    let mut out = String::new();
    for w in words {
        for c in w.text.chars() {
            match c {
                '\\' => out.push_str("\\\\"),
                '\n' => out.push_str("\\n"),
                '\t' => out.push_str("\\t"),
                '\r' => {}
                c => out.push(c),
            }
        }
        // writing to a String cannot fail
        let _ = writeln!(out, "\t{}\t{}\t{}", centiseconds(w.start), centiseconds(w.end), u8::from(w.join));
    }
    out
}

fn centiseconds(seconds: f32) -> i64 {
    (f64::from(seconds.max(0.0)) * 100.0).round() as i64
}

#[cfg(test)]
mod tests {
    use super::*;

    fn word(text: &str, start: f32, end: f32, join: bool) -> Word {
        Word { text: text.into(), start, end, join }
    }

    #[test]
    fn writes_a_line_for_each_word() {
        let words = [word("Hello,", 0.5, 0.914, false), word("\n\n", 1.0, 1.0, true)];
        assert_eq!(encode(&words), "Hello,\t50\t91\t0\n\\n\\n\t100\t100\t1\n");
    }

    #[test]
    fn escapes_what_separates() {
        assert_eq!(encode(&[word("a\tb\\n", 0.0, 0.0, false)]), "a\\tb\\\\n\t0\t0\t0\n");
        assert_eq!(encode(&[]), "");
    }
}
