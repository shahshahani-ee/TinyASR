//! Passes on values that change all the time only now and then, but always the last one.

use std::time::{Duration, Instant};

/// Values come at most this often.
const STEP: Duration = Duration::from_millis(100);

#[derive(Default)]
pub struct Throttle {
    sent: Option<Instant>,
    /// Not passed on yet.
    waiting: Option<String>,
}

impl Throttle {
    /// The value, if it is to be passed on now; otherwise it is kept for `due`.
    pub fn offer(&mut self, value: String, now: Instant) -> Option<String> {
        self.waiting = Some(value);
        self.due(now)
    }

    /// The value kept, once its time has come.
    pub fn due(&mut self, now: Instant) -> Option<String> {
        if !self.wait(now)?.is_zero() {
            return None;
        }
        self.sent = Some(now);
        self.waiting.take()
    }

    /// How long until a value is due, if one is kept.
    pub fn wait(&self, now: Instant) -> Option<Duration> {
        self.waiting.as_ref()?;
        Some(self.sent.map_or(Duration::ZERO, |sent| {
            (sent + STEP).saturating_duration_since(now)
        }))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_last_value_always_arrives() {
        let start = Instant::now();
        let at = |ms| start + Duration::from_millis(ms);
        let mut t = Throttle::default();
        assert_eq!(t.offer("1".into(), at(0)), Some("1".into()));
        assert_eq!(t.offer("2".into(), at(30)), None);
        assert_eq!(t.offer("3".into(), at(60)), None);
        assert_eq!(t.wait(at(60)), Some(Duration::from_millis(40)));
        assert_eq!(t.due(at(99)), None);
        assert_eq!(t.due(at(100)), Some("3".into()));
        assert_eq!(
            (t.due(at(300)), t.wait(at(300))),
            (None, None),
            "nothing twice"
        );
    }
}
