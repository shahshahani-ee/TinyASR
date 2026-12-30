//! The translated subtitle track in the player.

use std::sync::atomic::Ordering;
use std::time::{Duration, Instant};

use speech::error::{Error, Result, io, lock};
use speech::export::{Cue, Format};

use super::Work;
use crate::track;

/// Time between updates.
const REFRESH: Duration = Duration::from_millis(1500);

pub struct Screen<'a> {
    work: &'a Work,
    shown: bool,
    refreshed: Instant,
}

impl Screen<'_> {
    pub fn new(work: &Work) -> Screen<'_> {
        Screen {
            work,
            shown: false,
            refreshed: Instant::now(),
        }
    }

    pub fn is_due(&self) -> bool {
        !self.shown || self.refreshed.elapsed() >= REFRESH
    }

    /// Shows these subtitles, unless they are shown already. Best effort: what can't be shown now is tried again.
    pub fn refresh(&mut self, cues: Vec<Cue>) -> Result<()> {
        let work = self.work;
        let _showing = lock(&work.showing);
        work.check()?;
        if cues.is_empty() || *lock(&work.translated) == cues {
            return Ok(());
        }
        let seen = track::find(&work.mpv, &work.file).is_some_and(|(_, selected)| selected);
        if self.shown && !seen {
            // Another one was chosen instead: this one is not wanted any more.
            work.stop.store(true, Ordering::Relaxed);
            return Err(Error::Cancelled);
        }
        std::fs::write(&work.file, Format::Srt.write_cues(&cues))
            .map_err(io("Couldn't write the subtitles"))?;
        self.refreshed = Instant::now();
        if track::show(&work.mpv, &work.file).is_ok() {
            self.shown = true;
            *lock(&work.translated) = cues;
        }
        Ok(())
    }
}
