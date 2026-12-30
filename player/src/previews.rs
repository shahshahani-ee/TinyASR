//! Small pictures of a film for the seek bar: an mpv of its own, without window and sound, that stays open between them.

use std::path::{Path, PathBuf};
use std::sync::mpsc::{Receiver, channel};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use speech::error::lock;

use crate::mpv::{End, Event, Mpv, Result};

/// A picture that takes longer is of no use any more.
const PATIENCE: Duration = Duration::from_secs(4);
/// Fits the picture into 320 × 180, in its right shape.
const SCALE: &str = "lavfi=[scale=w='trunc(min(320,180*dar)/2)*2':h='trunc(min(180,320/dar)/2)*2':flags=fast_bilinear,setsar=1]";

#[derive(Default)]
pub struct Previews(Arc<Mutex<Option<Source>>>);

struct Source {
    path: String,
    mpv: Arc<Mpv>,
    /// Something arrived: a picture is there, or an error if there will be none.
    ready: Receiver<Result<()>>,
}

impl Previews {
    /// A JPEG of the film at about `time` (s): the nearest picture that can be had quickly.
    pub fn picture(&self, path: &str, time: f64) -> Result<Vec<u8>> {
        let mut source = lock(&self.0);
        if source.as_ref().is_none_or(|s| s.path != path) {
            *source = None;
            *source = Some(Source::open(path)?);
        }
        let picture = source
            .as_ref()
            .map_or(Err("closed".into()), |s| s.picture(time));
        if picture.is_err() {
            // opened again next time
            *source = None;
        }
        picture
    }

    /// Doesn't wait: a picture may still be under way, and a slow drive takes its time.
    pub fn close(&self) {
        let source = self.0.clone();
        std::thread::spawn(move || *lock(&source) = None);
    }
}

impl Source {
    fn open(path: &str) -> Result<Source> {
        let mpv = Arc::new(Mpv::new(&[
            ("vo", "null"),
            ("ao", "null"),
            ("aid", "no"),
            ("sid", "no"),
            ("sub-auto", "no"),
            ("audio-file-auto", "no"),
            ("autocreate-playlist", "no"),
            ("resume-playback", "no"),
            ("idle", "yes"),
            ("pause", "yes"),
            ("keep-open", "yes"),
            ("hr-seek", "no"),
            ("hwdec", "no"),
            ("vd-lavc-threads", "2"),
            ("vd-lavc-skiploopfilter", "all"),
            ("vd-lavc-fast", "yes"),
            ("demuxer-readahead-secs", "0"),
            ("vf", SCALE),
            ("screenshot-format", "jpg"),
            ("screenshot-jpeg-quality", "80"),
            ("media-controls", "no"),
            ("ytdl", "no"),
            ("osc", "no"),
            ("load-scripts", "no"),
            ("load-stats-overlay", "no"),
            ("load-console", "no"),
            ("load-select", "no"),
            ("load-positioning", "no"),
            ("load-commands", "no"),
        ])?);
        let (send, ready) = channel();
        std::thread::spawn({
            let mpv = mpv.clone();
            // Nobody may be waiting any more.
            move || {
                mpv.events(|event| {
                    match event {
                        Event::Seeked => drop(send.send(Ok(()))),
                        Event::Ended(End::Failed(e)) => drop(send.send(Err(e))),
                        _ => {}
                    }
                    None
                });
            }
        });
        mpv.command(&["loadfile", path])?;
        let source = Source {
            path: path.into(),
            mpv,
            ready,
        };
        source.wait()?;
        Ok(source)
    }

    fn wait(&self) -> Result<()> {
        self.ready
            .recv_timeout(PATIENCE)
            .map_err(|_| "The picture took too long.".to_string())?
    }

    fn picture(&self, time: f64) -> Result<Vec<u8>> {
        while self.ready.try_recv().is_ok() {}
        self.mpv
            .command(&["seek", &format!("{time:.3}"), "absolute+keyframes"])?;
        self.wait()?;
        let file = Temporary::new();
        self.mpv
            .command(&["screenshot-to-file", &file.0.to_string_lossy(), "video"])?;
        std::fs::read(&file.0).map_err(|e| e.to_string())
    }
}

impl Drop for Source {
    fn drop(&mut self) {
        // Then the thread with its events ends too.
        let _ = self.mpv.command(&["quit"]);
    }
}

/// mpv can only write pictures to files. This one is gone as soon as it was read.
struct Temporary(PathBuf);

impl Temporary {
    fn new() -> Temporary {
        let name = format!("tiny-player-preview-{}.jpg", std::process::id());
        Temporary(std::env::temp_dir().join(name))
    }
}

impl Drop for Temporary {
    fn drop(&mut self) {
        let _ = std::fs::remove_file(&self.0);
    }
}

/// Only for files on this PC (or network drives): a second connection to a stream would slow the film down.
pub fn is_possible(path: &str) -> bool {
    !path.contains("://") && Path::new(path).is_file()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn closing_does_not_wait_for_a_picture() {
        let previews = Previews::default();
        let under_way = lock(&previews.0);
        // would never return
        previews.close();
        drop(under_way);
    }
}
