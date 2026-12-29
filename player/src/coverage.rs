//! Which parts of a recording have been recognized already, and which to do next.

/// Holes shorter than this (s) are not worth filling.
const HOLE: f32 = 1.0;
/// Starts this much (s) before the wanted place, so as not to begin inside a word.
const LEAD: f32 = 2.0;
/// Silence of this length (s) between two words is a place to cut.
const PAUSE: f32 = 0.35;
/// Shorter parts are taken as they are, so that there is always progress.
const WORTH_CUTTING: f32 = 20.0;

#[derive(Default)]
pub struct Coverage {
    /// Done parts in order; they neither overlap nor touch.
    done: Vec<(f32, f32)>,
}

impl Coverage {
    pub fn add(&mut self, from: f32, to: f32) {
        if to <= from {
            return;
        }
        let mut merged = (from, to);
        self.done.retain(|&(a, b)| {
            let apart = b < merged.0 || a > merged.1;
            if !apart {
                merged = (merged.0.min(a), merged.1.max(b));
            }
            apart
        });
        let at = self.done.partition_point(|part| part.0 < merged.0);
        self.done.insert(at, merged);
    }

    /// Whether something worth recognizing begins right at `position`.
    pub fn is_missing(&self, position: f32, duration: f32) -> bool {
        let next = self
            .done
            .iter()
            .find(|part| part.1 > position)
            .map_or(duration, |part| part.0);
        next - position >= HOLE
    }

    /// The part to do next when `position` is being played: what comes from there on, then what was skipped.
    /// `duration`: infinite if not known.
    pub fn next(&self, position: f32, duration: f32) -> Option<(f32, f32)> {
        self.hole(position, duration)
            .or_else(|| self.hole(0.0, duration))
    }

    fn hole(&self, position: f32, duration: f32) -> Option<(f32, f32)> {
        let mut from = position.max(0.0);
        let mut earliest = 0.0;
        for &(a, b) in &self.done {
            if b <= from {
                earliest = b;
            } else if a - from >= HOLE {
                return Some(((from - LEAD).max(earliest), a));
            } else {
                (from, earliest) = (b, b);
            }
        }
        (duration - from >= HOLE).then(|| ((from - LEAD).max(earliest), duration))
    }
}

/// A part (`from`, `to`) that was recognized may begin or end in the middle of a sentence, which then has to be done
/// again as a whole. This is what of the part can stay. `words`: start and end of each; `cut_off`: whether the work was
/// ended before its time.
pub fn settled(words: &[(f32, f32)], from: f32, to: f32, cut_off: bool) -> (f32, f32) {
    if to - from < WORTH_CUTTING {
        return (from, to);
    }
    let Some((first, last)) = words.first().zip(words.last()) else {
        return (from, to);
    };
    let after_pause: Vec<f32> = words
        .windows(2)
        .filter(|w| w[1].0 - w[0].1 >= PAUSE)
        .map(|w| w[1].0)
        .collect();
    let clean = from == 0.0 || first.0 - from >= PAUSE;
    let start = if clean {
        from
    } else {
        after_pause.first().copied().unwrap_or(from)
    };
    let end = if !cut_off || to - last.1 >= PAUSE {
        to
    } else {
        after_pause.last().copied().unwrap_or(to)
    };
    if start < end {
        (start, end)
    } else {
        (from, to)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn covering(parts: &[(f32, f32)]) -> Coverage {
        let mut c = Coverage::default();
        parts.iter().for_each(|&(a, b)| c.add(a, b));
        c
    }

    #[test]
    fn starts_where_it_plays_then_does_what_was_skipped() {
        let mut c = Coverage::default();
        assert_eq!(c.next(0.0, 100.0), Some((0.0, 100.0)));
        assert_eq!(c.next(50.0, 100.0), Some((48.0, 100.0)));
        c.add(48.0, 100.0);
        assert_eq!(c.next(70.0, 100.0), Some((0.0, 48.0)));
        c.add(0.0, 48.0);
        assert_eq!(c.next(70.0, 100.0), None);
    }

    #[test]
    fn does_nothing_twice() {
        let c = covering(&[(10.0, 20.0), (40.0, 50.0)]);
        assert_eq!(
            c.next(15.0, 100.0),
            Some((20.0, 40.0)),
            "goes on where the done part ends"
        );
        assert_eq!(
            c.next(21.0, 100.0),
            Some((20.0, 40.0)),
            "the lead stops at what is done"
        );
        assert_eq!(c.next(39.5, 100.0), Some((50.0, 100.0)), "too short a hole");
    }

    #[test]
    fn parts_are_merged() {
        let c = covering(&[(30.0, 40.0), (10.0, 20.0), (20.0, 30.0), (5.0, 4.0)]);
        assert_eq!(c.done, [(10.0, 40.0)]);
    }

    #[test]
    fn slivers_are_not_missing() {
        let c = covering(&[(10.0, 20.0), (30.0, 40.0)]);
        let missing = |t| c.is_missing(t, 40.5);
        assert!(missing(5.0) && missing(20.0) && missing(28.0));
        assert!(!missing(9.5) && !missing(10.0) && !missing(29.5) && !missing(40.0));
        // whatever is missing is also what is done next, or the work would never end
        for t in (0..400).map(|t| t as f32 / 10.0).filter(|t| missing(*t)) {
            let (from, to) = c.next(t, 40.5).unwrap();
            assert!((from..to).contains(&t), "{t}");
        }
    }

    #[test]
    fn parts_are_joined_at_pauses() {
        let words = [
            (100.0, 100.4),
            (100.5, 101.0),
            (102.0, 102.5),
            (102.6, 103.0),
            (149.0, 149.5),
            (149.6, 150.0),
        ];
        assert_eq!(
            settled(&words, 100.0, 150.0, true),
            (102.0, 149.0),
            "both ends inside a sentence"
        );
        assert_eq!(
            settled(&words, 100.0, 150.0, false),
            (102.0, 150.0),
            "came to its end"
        );
        assert_eq!(
            settled(&words, 99.0, 151.0, true),
            (99.0, 151.0),
            "both ends in silence"
        );
        assert_eq!(
            settled(&words[..2], 100.0, 101.1, true),
            (100.0, 101.1),
            "too short to cut"
        );
        assert_eq!(
            settled(&[], 100.0, 150.0, true),
            (100.0, 150.0),
            "nobody speaks"
        );
        let endless: Vec<_> = (0..100).map(|i| (i as f32, i as f32 + 0.9)).collect();
        assert_eq!(
            settled(&endless, 0.0, 100.0, true),
            (0.0, 100.0),
            "nowhere to cut"
        );
    }

    #[test]
    fn a_stream_has_no_end() {
        assert_eq!(
            Coverage::default().next(5.0, f32::INFINITY),
            Some((3.0, f32::INFINITY))
        );
    }
}
