//! Subtitles from speech: recognizes the sound of what is playing, ahead of the playback, and keeps a subtitle track
//! of it up to date.

use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, Weak};
use std::time::{Duration, Instant};

use serde::Serialize;
use speech::engine::{self, Update, Word};
use speech::error::{Error, Result, io, lock};
use speech::export::Format;
use speech::library::{Language, Library, guarded, known};
use speech::resample::RATE;

use crate::coverage::{Coverage, settled};
use crate::mpv::Mpv;
use crate::tap::Tap;

/// Time between updates of the subtitle track.
const REFRESH: Duration = Duration::from_millis(1500);
/// When the playback jumps this much (s) ahead of the recognizer, it follows; nearer, it gets there by itself soon.
const AHEAD: f32 = 45.0;

/// What the window is told ("speech" events).
#[derive(Clone, Debug, PartialEq, Serialize)]
#[serde(tag = "type", rename_all = "lowercase")]
pub enum Report {
    Detecting,
    /// Recognizing in this language; `installed`: false if it has to be downloaded first (and nothing is done).
    Language {
        model: String,
        code: String,
        installed: bool,
    },
    /// How much (s) is done.
    Progress {
        done: f32,
    },
    Done {
        words: usize,
    },
    /// No language could be told.
    Undetected,
    Failed {
        message: String,
    },
    Off,
}

/// One run of the recognizer. Each has its own words and file, so that a late one can't spoil the next one's.
#[derive(Default)]
struct Job {
    number: u32,
    stop: Arc<AtomicBool>,
    words: Arc<Mutex<Vec<Word>>>,
    file: PathBuf,
    /// What decodes the sound now; ending it ends a wait for a slow connection too.
    decoder: Arc<Mutex<Weak<Mpv>>>,
}

impl Job {
    fn end(&self) {
        self.stop.store(true, Ordering::Relaxed);
        let decoder = lock(&self.decoder).upgrade();
        if let Some(mpv) = decoder {
            // Fails if it has just ended by itself.
            let _ = mpv.command(&["quit"]);
        }
    }
}

pub struct Subtitles {
    library: Arc<Library>,
    job: Mutex<Job>,
    /// Held while the player's subtitle track is changed.
    showing: Arc<Mutex<()>>,
}

/// Something to recognize, as it is when the work starts.
struct Source {
    path: String,
    aid: String,
    /// Infinite if not known.
    duration: f32,
    seekable: bool,
}

impl Source {
    fn playing(mpv: &Mpv) -> Result<Source> {
        let path = mpv
            .get("path")
            .ok_or_else(|| Error::Decode("nothing is playing".into()))?;
        let aid = mpv
            .get("current-tracks/audio/id")
            .ok_or_else(|| Error::Decode("it has no sound".into()))?;
        let external = mpv
            .get("current-tracks/audio/external-filename")
            .filter(|f| !f.is_empty());
        let (path, aid) = external.map_or((path, aid), |file| (file, "1".into()));
        Ok(Source {
            path: absolute(mpv, path),
            aid,
            duration: mpv.number("duration").map_or(f32::INFINITY, |d| d as f32),
            seekable: mpv.get("seekable").as_deref() == Some("yes"),
        })
    }
}

impl Subtitles {
    pub fn new(library: Arc<Library>) -> Subtitles {
        Subtitles {
            library,
            job: Mutex::default(),
            showing: Arc::default(),
        }
    }

    /// Makes subtitles for what is playing now; without `language`, finds out which is spoken first. `number` grows
    /// from job to job; one that was stopped already doesn't start.
    pub fn start(
        &self,
        mpv: Arc<Mpv>,
        number: u32,
        language: Option<Language>,
        report: impl Fn(Report) + Send + 'static,
    ) -> Result<()> {
        if let Some(l) = &language {
            known(&l.model)?;
        }
        let mut job = lock(&self.job);
        if number < job.number || (number == job.number && job.stop.load(Ordering::Relaxed)) {
            return Ok(());
        }
        job.end();
        let source = Source::playing(&mpv)?;
        {
            let _showing = lock(&self.showing);
            remove_track(&mpv, &job.file);
            remove_file(&job.file);
        }
        let name = format!("tiny-player-speech-{}-{number}.srt", std::process::id());
        *job = Job {
            number,
            file: std::env::temp_dir().join(name),
            ..Job::default()
        };
        let work = Work {
            mpv,
            source,
            stop: job.stop.clone(),
            library: self.library.clone(),
            file: job.file.clone(),
            words: job.words.clone(),
            decoder: job.decoder.clone(),
            showing: self.showing.clone(),
        };
        std::thread::spawn(move || match guarded(|| work.run(language, &report)) {
            // A decoder that was ended may say so in its own way.
            Err(_) if work.stop.load(Ordering::Relaxed) => report(Report::Off),
            Err(e) => report(Report::Failed {
                message: e.to_string(),
            }),
            Ok(()) => {}
        });
        Ok(())
    }

    /// Ends whatever is running.
    pub fn stop(&self) {
        lock(&self.job).end();
    }

    /// Ends this job, even if it is only about to start.
    pub fn stop_job(&self, number: u32) {
        let mut job = lock(&self.job);
        if number >= job.number {
            job.end();
            job.number = number;
        }
    }

    /// The subtitles made so far.
    pub fn write(&self, format: Format) -> String {
        format.write(&lock(&lock(&self.job).words))
    }

    pub fn is_empty(&self) -> bool {
        lock(&lock(&self.job).words).is_empty()
    }

    /// Leaves nothing behind.
    pub fn clean_up(&self) {
        let job = lock(&self.job);
        job.end();
        let _showing = lock(&self.showing);
        remove_file(&job.file);
    }
}

impl Drop for Subtitles {
    fn drop(&mut self) {
        self.clean_up();
    }
}

fn remove_file(file: &Path) {
    // Mostly there is none.
    let _ = std::fs::remove_file(file);
}

/// The recognizer's mpv has the same working folder, but the playing one may have been given a relative path.
fn absolute(mpv: &Mpv, path: String) -> String {
    if path.contains("://") || Path::new(&path).is_absolute() {
        return path;
    }
    mpv.get("working-directory").map_or(path.clone(), |dir| {
        Path::new(&dir).join(&path).to_string_lossy().into_owned()
    })
}

struct Work {
    mpv: Arc<Mpv>,
    source: Source,
    stop: Arc<AtomicBool>,
    library: Arc<Library>,
    file: PathBuf,
    words: Arc<Mutex<Vec<Word>>>,
    decoder: Arc<Mutex<Weak<Mpv>>>,
    showing: Arc<Mutex<()>>,
}

impl Work {
    fn position(&self) -> f32 {
        self.mpv.number("time-pos").unwrap_or(0.0) as f32
    }

    fn check(&self) -> Result<()> {
        if self.stop.load(Ordering::Relaxed) {
            Err(Error::Cancelled)
        } else {
            Ok(())
        }
    }

    fn open(&self, from: f32) -> Result<Tap> {
        self.check()?;
        Tap::open(&self.source.path, &self.source.aid, from, &self.decoder)
    }

    fn detect(&self) -> Result<Option<Language>> {
        // Not from the very end, where only credits are.
        let from = if self.source.seekable {
            self.position().min(self.source.duration * 0.8)
        } else {
            0.0
        };
        let mut tap = self.open(from)?;
        let found = self.library.engine.detect_in(|| tap.read(), &self.stop)?;
        Ok(found.and_then(|f| self.library.choose(f)))
    }

    fn run(&self, language: Option<Language>, report: &impl Fn(Report)) -> Result<()> {
        let language = match language {
            Some(l) => l,
            None => {
                report(Report::Detecting);
                match self.detect()? {
                    Some(l) => l,
                    None => {
                        report(Report::Undetected);
                        return Ok(());
                    }
                }
            }
        };
        let installed = self.library.store.installed(&language.model);
        report(Report::Language {
            model: language.model.clone(),
            code: language.code.clone(),
            installed,
        });
        if !installed {
            return Ok(());
        }
        let models = self
            .library
            .engine
            .recognizer(&self.library.store, &language.model)?;

        let mut coverage = Coverage::default();
        let mut done = 0.0;
        let mut track = Track {
            work: self,
            times: Vec::new(),
            until: 0.0,
            shown: false,
            refreshed: Instant::now(),
            changed: false,
        };
        while let Some((from, until)) = self.next(&coverage) {
            let mut tap = self.open(if self.source.seekable { from } else { 0.0 })?;
            let mut head = from;
            track.begin(from, until);
            let mut left = false;
            let read = || {
                self.check()?;
                left = left || self.is_wanted_elsewhere(&coverage, from, head);
                if head >= until || left {
                    return Ok(None);
                }
                let block = tap.read()?;
                head += block.as_ref().map_or(0.0, |b| b.len() as f32 / RATE as f32);
                Ok(block)
            };
            engine::transcribe_audio(&models, &language.code, None, read, &self.stop, |update| {
                match update {
                    Update::Commit { words } => track.add(words, from),
                    Update::Progress { position, .. } => {
                        track.refresh(false);
                        report(Report::Progress {
                            done: done + position,
                        });
                    }
                    _ => {}
                }
            })?;
            self.check()?;
            done += head - from;
            // The end may come earlier than the file says. Nothing more is there then.
            let to = if left { head } else { until };
            let kept = settled(&track.times, from, to, left);
            track.drop_from(kept.1, until);
            coverage.add(kept.0, kept.1);
            if !self.source.seekable {
                break;
            }
        }
        track.refresh(true);
        report(Report::Done {
            words: lock(&self.words).len(),
        });
        Ok(())
    }

    fn next(&self, coverage: &Coverage) -> Option<(f32, f32)> {
        if self.source.seekable {
            coverage.next(self.position(), self.source.duration)
        } else if self.source.duration.is_finite() {
            Some((0.0, self.source.duration))
        } else {
            // A live stream: opened again, it begins about where it is playing.
            Some((self.position(), f32::INFINITY))
        }
    }

    /// Whether the playback has jumped to a part that isn't done and won't be soon.
    fn is_wanted_elsewhere(&self, coverage: &Coverage, from: f32, head: f32) -> bool {
        let position = self.position();
        let near = (from - 1.0..head + AHEAD).contains(&position);
        self.source.seekable && !near && coverage.is_missing(position, self.source.duration)
    }
}

/// The subtitle track in the player.
struct Track<'a> {
    work: &'a Work,
    /// Start and end of the words of the part being done.
    times: Vec<(f32, f32)>,
    /// Where that part ends.
    until: f32,
    shown: bool,
    refreshed: Instant,
    changed: bool,
}

impl Track<'_> {
    /// A new part. What is there already is the piece of a sentence that is now done as a whole.
    fn begin(&mut self, from: f32, until: f32) {
        self.times.clear();
        self.until = until;
        self.drop_from(from, until);
    }

    fn drop_from(&mut self, from: f32, until: f32) {
        let mut words = lock(&self.work.words);
        let before = words.len();
        words.retain(|w| !(from..until).contains(&w.start));
        self.changed |= words.len() != before;
    }

    fn add(&mut self, new: Vec<Word>, offset: f32) {
        let moved = new.into_iter().map(|w| Word {
            start: w.start + offset,
            end: w.end + offset,
            ..w
        });
        // What comes after the part is there already.
        let new: Vec<_> = moved.filter(|w| w.start < self.until).collect();
        let Some(first) = new.first().map(|w| w.start) else {
            return;
        };
        self.times.extend(new.iter().map(|w| (w.start, w.end)));
        let mut words = lock(&self.work.words);
        let at = words.partition_point(|w| w.start <= first);
        words.splice(at..at, new);
        self.changed = true;
    }

    /// Best effort: a track that can't be shown now is tried again with the next words.
    fn refresh(&mut self, now: bool) {
        if !self.changed {
            return;
        }
        if self.shown && !now && self.refreshed.elapsed() < REFRESH {
            return;
        }
        let _showing = lock(&self.work.showing);
        if self.work.stop.load(Ordering::Relaxed) {
            return;
        }
        let subtitles = Format::Srt.write(&lock(&self.work.words));
        if std::fs::write(&self.work.file, subtitles)
            .map_err(io(""))
            .is_err()
        {
            return;
        }
        let mpv = &self.work.mpv;
        let shown = match find_track(mpv, &self.work.file) {
            // Another one was chosen instead: this one is not wanted any more.
            Some((_, false)) if self.shown => {
                self.work.stop.store(true, Ordering::Relaxed);
                return;
            }
            Some((id, _)) => mpv.command(&["sub-reload", &id.to_string()]),
            None => mpv.command(&["sub-add", &self.work.file.to_string_lossy(), "select"]),
        };
        self.shown |= shown.is_ok();
        self.changed = shown.is_err();
        self.refreshed = Instant::now();
    }
}

/// The number of the track made from `file`, and whether it is the one shown.
fn find_track(mpv: &Mpv, file: &Path) -> Option<(i64, bool)> {
    let tracks: Vec<serde_json::Value> = serde_json::from_str(&mpv.get("track-list")?).ok()?;
    let name = file.file_name()?.to_str()?;
    tracks.iter().find_map(|t| {
        let ours = t["type"] == "sub"
            && t["external-filename"]
                .as_str()
                .is_some_and(|f| f.ends_with(name));
        ours.then(|| Some((t["id"].as_i64()?, t["selected"].as_bool()?)))?
    })
}

fn remove_track(mpv: &Mpv, file: &Path) {
    if let Some((id, _)) = find_track(mpv, file) {
        // Best effort: at worst an old track stays in the list.
        let _ = mpv.command(&["sub-remove", &id.to_string()]);
    }
}
