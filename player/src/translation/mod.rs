//! Translated subtitles: translates what is shown (a track, or what is being made from speech) ahead of the playback,
//! and keeps a subtitle track of it up to date.

pub mod catalog;
mod lines;
pub mod packs;
mod screen;
mod sentences;

use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use serde::Serialize;
use speech::error::{Error, Result, lock};
use speech::export::{Cue, Format, cues_of};
use speech::library::guarded;

use self::catalog::{CATALOG, Language};
use self::lines::TextTrack;
use self::packs::{Packs, Target};
use self::screen::Screen;
use self::sentences::{Sentence, has_letters, sentences, spread};
use crate::mpv::Mpv;
use crate::subtitles::{Spoken, Subtitles};
use crate::track;

/// Time between reports.
const REPORT: Duration = Duration::from_millis(300);
/// How long to wait for more lines.
const WAIT: Duration = Duration::from_millis(100);
/// With this many letters, the language of a text is told reliably.
const TELLING: usize = 600;
/// Sentences kept, so that nothing is translated twice; about ten films.
const MOST_KEPT: usize = 20_000;

/// What the window is told ("translation" events).
#[derive(Clone, Debug, PartialEq, Serialize)]
#[serde(tag = "type", rename_all = "lowercase")]
pub enum Report {
    /// It is translated from this language; `bytes`: what has to be downloaded first.
    Language {
        from: String,
        bytes: u64,
    },
    Download {
        bytes: u64,
    },
    /// Sentences done, of those there are now. `all`: there will be no more.
    Progress {
        done: usize,
        total: usize,
        all: bool,
    },
    Done {
        lines: usize,
    },
    /// The subtitles are in the wanted language already.
    Same,
    Failed {
        message: String,
    },
    Off,
}

/// What is translated.
#[derive(Clone)]
enum Source {
    Speech(Spoken),
    Track(TextTrack),
}

impl Source {
    /// What is being made from speech now, or else what is shown; if that is a translation, what it was made from.
    fn shown(mpv: &Mpv, subtitles: &Subtitles, before: Option<Source>) -> Result<Source> {
        let path = mpv
            .get("path")
            .ok_or_else(|| Error::Recognizer("Nothing is playing.".into()))?;
        let spoken = subtitles.spoken();
        if let Some(s) = spoken.as_ref().filter(|s| !s.ended.load(Ordering::Acquire)) {
            return Ok(Source::Speech(s.clone()));
        }
        // of this file, not of one before
        let spoken = spoken.filter(|s| track::find(mpv, &s.file).is_some());
        let tracks = track::subtitles(mpv);
        let shown = tracks.iter().find(|t| t["selected"] == true);
        let is = |name| shown.is_some_and(|t| track::is_from(t, name));
        if shown.is_none() || is(track::TRANSLATION) {
            match (before, &spoken) {
                (Some(Source::Track(before)), _) => return Ok(Source::Track(before)),
                // it may have been recognized anew since
                (Some(Source::Speech(_)), Some(s)) => return Ok(Source::Speech(s.clone())),
                _ => {}
            }
        }
        match spoken {
            Some(s) if shown.is_none() || is(track::SPEECH) => Ok(Source::Speech(s)),
            _ => lines::choose(mpv, path).map(Source::Track),
        }
    }

    /// Shows it again instead of its translation.
    fn show(&self, mpv: &Mpv) {
        let id = match self {
            Source::Speech(spoken) => track::find(mpv, &spoken.file).map(|(id, _)| id),
            Source::Track(track) => Some(track.id),
        };
        if let Some(id) = id {
            // Fails if it is gone, and then there is nothing to show.
            let _ = mpv.set("sid", &id.to_string());
        }
    }
}

/// Sentences that were translated already, for the languages used last.
#[derive(Default)]
struct Memory {
    /// The code it is from and the target's.
    pair: (String, String),
    sentences: HashMap<String, String>,
}

impl Memory {
    fn prepare(&mut self, from: &str, to: &str) {
        let pair = (from.to_string(), to.to_string());
        if self.pair != pair || self.sentences.len() > MOST_KEPT {
            *self = Memory {
                pair,
                sentences: HashMap::new(),
            };
        }
    }

    fn lacks(&self, sentence: &Sentence) -> bool {
        has_letters(&sentence.text) && !self.sentences.contains_key(&sentence.text)
    }
}

/// One translation at work. As with speech, a late one can't spoil the next one's.
#[derive(Default)]
struct Job {
    number: u32,
    stop: Arc<AtomicBool>,
    source: Option<Source>,
    translated: Arc<Mutex<Vec<Cue>>>,
    file: PathBuf,
}

pub struct Translation {
    pub packs: Arc<Packs>,
    memory: Arc<Mutex<Memory>>,
    job: Mutex<Job>,
    /// Held while the player's subtitle track is changed.
    showing: Arc<Mutex<()>>,
}

impl Translation {
    pub fn new(packs: Packs) -> Translation {
        Translation {
            packs: Arc::new(packs),
            memory: Arc::default(),
            job: Mutex::default(),
            showing: Arc::default(),
        }
    }

    /// Translates the subtitles shown now into `to`; `both`: and shows the original beneath. `number` grows from job
    /// to job; one that was stopped already doesn't start.
    pub fn start(
        &self,
        mpv: Arc<Mpv>,
        subtitles: &Subtitles,
        number: u32,
        to: &str,
        both: bool,
        report: impl Fn(Report) + Send + 'static,
    ) -> Result<()> {
        let target = Target::of(to)?;
        let mut job = lock(&self.job);
        if number < job.number || (number == job.number && job.stop.load(Ordering::Relaxed)) {
            return Ok(());
        }
        job.stop.store(true, Ordering::Relaxed);
        let source = Source::shown(&mpv, subtitles, job.source.clone())?;
        self.take_away(&mpv, &job);
        *job = Job {
            number,
            source: Some(source.clone()),
            file: track::new_file(track::TRANSLATION, number),
            ..Job::default()
        };
        let work = Work {
            mpv,
            source,
            target,
            code: to.into(),
            both,
            packs: self.packs.clone(),
            memory: self.memory.clone(),
            stop: job.stop.clone(),
            translated: job.translated.clone(),
            file: job.file.clone(),
            showing: self.showing.clone(),
        };
        std::thread::spawn(move || {
            let result = guarded(|| work.run(&report));
            match result {
                Err(_) if work.stop.load(Ordering::Relaxed) => report(Report::Off),
                Err(e) => report(Report::Failed {
                    message: e.to_string(),
                }),
                Ok(()) => {}
            }
            // also ends the reading of lines
            work.stop.store(true, Ordering::Relaxed);
        });
        Ok(())
    }

    /// Removes the translation; if it is what is seen, the original is shown again.
    fn take_away(&self, mpv: &Mpv, job: &Job) {
        let _showing = lock(&self.showing);
        let seen = track::find(mpv, &job.file).is_some_and(|(_, selected)| selected);
        if let Some(source) = job.source.as_ref().filter(|_| seen) {
            source.show(mpv);
        }
        track::remove(mpv, &job.file);
        track::remove_file(&job.file);
    }

    /// Ends this job, even if it is only about to start, and shows the original.
    pub fn stop_job(&self, mpv: &Mpv, number: u32) {
        let mut job = lock(&self.job);
        if number < job.number {
            return;
        }
        job.stop.store(true, Ordering::Relaxed);
        self.take_away(mpv, &job);
        lock(&job.translated).clear();
        job.number = number;
    }

    /// Another file is about to play: this one's subtitles are of no use any more.
    pub fn leave(&self) {
        let mut job = lock(&self.job);
        job.stop.store(true, Ordering::Relaxed);
        job.source = None;
    }

    pub fn is_empty(&self) -> bool {
        lock(&lock(&self.job).translated).is_empty()
    }

    /// The subtitles translated so far.
    pub fn write(&self, format: Format) -> String {
        format.write_cues(&lock(&lock(&self.job).translated))
    }

    /// Leaves nothing behind.
    pub fn clean_up(&self) {
        let job = lock(&self.job);
        job.stop.store(true, Ordering::Relaxed);
        let _showing = lock(&self.showing);
        track::remove_file(&job.file);
    }
}

impl Drop for Translation {
    fn drop(&mut self) {
        self.clean_up();
    }
}

struct Work {
    mpv: Arc<Mpv>,
    source: Source,
    target: Target,
    /// The target's code, with the way it is written.
    code: String,
    both: bool,
    packs: Arc<Packs>,
    memory: Arc<Mutex<Memory>>,
    stop: Arc<AtomicBool>,
    translated: Arc<Mutex<Vec<Cue>>>,
    file: PathBuf,
    showing: Arc<Mutex<()>>,
}

/// Lines being read from a track by a thread of their own.
#[derive(Default)]
struct Reading {
    cues: Mutex<Vec<Cue>>,
    ended: AtomicBool,
    failure: Mutex<Option<Error>>,
}

/// The subtitles to translate, as far as there are any yet.
struct Lines {
    cues: Vec<Cue>,
    all: bool,
}

impl Work {
    fn check(&self) -> Result<()> {
        if self.stop.load(Ordering::Relaxed) {
            Err(Error::Cancelled)
        } else {
            Ok(())
        }
    }

    fn position(&self) -> f32 {
        self.mpv.number("time-pos").unwrap_or(0.0) as f32
    }

    fn run(&self, report: &impl Fn(Report)) -> Result<()> {
        let reading = self.start_reading();
        let from = self.language(&reading)?;
        let to = self.target.language;
        if from.code == to.code {
            report(Report::Same);
            return Ok(());
        }
        let bytes = self.packs.missing_bytes(from, to);
        report(Report::Language {
            from: from.name.clone(),
            bytes,
        });
        if bytes > 0 {
            let mut told = Instant::now();
            self.packs.fetch(from, to, &self.stop, |bytes| {
                if told.elapsed() >= REPORT {
                    told = Instant::now();
                    report(Report::Download { bytes });
                }
            })?;
        }
        self.check()?;
        let pair = self.packs.load(from, to)?;
        lock(&self.memory).prepare(&from.code, &self.code);
        self.translate(&reading, |text| pair.translate(text, self.target), report)
    }

    fn start_reading(&self) -> Arc<Reading> {
        let reading = Arc::new(Reading::default());
        if let Source::Track(track) = &self.source {
            let (track, position) = (track.clone(), self.position());
            let (reading, stop) = (reading.clone(), self.stop.clone());
            std::thread::spawn(move || {
                let keep = |cues: &[Cue]| *lock(&reading.cues) = cues.to_vec();
                let result = guarded(|| track.read(position, &stop, keep));
                *lock(&reading.failure) = result.err();
                reading.ended.store(true, Ordering::Release);
            });
        }
        reading
    }

    /// Everything there is now. What was read before a file turned out to be damaged still counts.
    fn lines(&self, reading: &Reading) -> Result<Lines> {
        // whether it has ended is asked first: then everything is there
        match &self.source {
            Source::Speech(spoken) => {
                let all = spoken.ended.load(Ordering::Acquire);
                let cues = cues_of(&lock(&spoken.words));
                Ok(Lines { cues, all })
            }
            Source::Track(_) => {
                let all = reading.ended.load(Ordering::Acquire);
                let cues = lock(&reading.cues).clone();
                match lock(&reading.failure).take() {
                    Some(e) if cues.is_empty() => Err(e),
                    _ => Ok(Lines { cues, all }),
                }
            }
        }
    }

    /// The language the subtitles are in.
    fn language(&self, reading: &Reading) -> Result<&'static Language> {
        let found = match &self.source {
            Source::Speech(spoken) => self.language_spoken(spoken)?,
            Source::Track(track) => {
                let named = track.language.as_deref();
                match named.and_then(|code| CATALOG.language(code)) {
                    Some(language) => Some(language),
                    None => self.language_written(reading)?,
                }
            }
        };
        found.ok_or_else(|| {
            Error::Recognizer("Couldn't tell which language the subtitles are in.".into())
        })
    }

    fn language_spoken(&self, spoken: &Spoken) -> Result<Option<&'static Language>> {
        loop {
            self.check()?;
            let ended = spoken.ended.load(Ordering::Acquire);
            if let Some(l) = &*lock(&spoken.language) {
                return Ok(CATALOG.language(&l.code));
            }
            if ended {
                return Ok(None);
            }
            std::thread::sleep(WAIT);
        }
    }

    fn language_written(&self, reading: &Reading) -> Result<Option<&'static Language>> {
        loop {
            self.check()?;
            let Lines { cues, all } = self.lines(reading)?;
            let text: Vec<&str> = cues.iter().map(|c| c.text.as_str()).collect();
            let text = text.join("\n");
            if all && text.is_empty() {
                return Err(Error::Recognizer("These subtitles are empty.".into()));
            }
            if all || text.chars().count() >= TELLING {
                return Ok(language_of(&text));
            }
            std::thread::sleep(WAIT);
        }
    }

    /// Translates sentence by sentence, always the next one from where it plays, until all are done.
    fn translate(
        &self,
        reading: &Reading,
        translate: impl Fn(&str) -> String,
        report: &impl Fn(Report),
    ) -> Result<()> {
        let mut screen = Screen::new(self);
        let mut told: Option<Instant> = None;
        loop {
            self.check()?;
            let Lines { cues, all } = self.lines(reading)?;
            let sentences = sentences(&cues);
            let (next, missing) = self.next(&cues, &sentences);
            if next.is_none() || screen.is_due() {
                screen.refresh(self.output(&cues, &sentences))?;
            }
            if told.is_none_or(|t| t.elapsed() >= REPORT) {
                told = Some(Instant::now());
                report(Report::Progress {
                    done: sentences.len() - missing,
                    total: sentences.len(),
                    all,
                });
            }
            match next {
                Some(sentence) => {
                    let translation = translate(&sentence.text);
                    let mut memory = lock(&self.memory);
                    memory.sentences.insert(sentence.text.clone(), translation);
                }
                None if all => {
                    report(Report::Done { lines: cues.len() });
                    return Ok(());
                }
                None => std::thread::sleep(WAIT),
            }
        }
    }

    /// The sentence to do next, and how many are not done yet.
    fn next<'a>(&self, cues: &[Cue], sentences: &'a [Sentence]) -> (Option<&'a Sentence>, usize) {
        let position = self.position();
        let memory = lock(&self.memory);
        let missing: Vec<&Sentence> = sentences.iter().filter(|s| memory.lacks(s)).collect();
        let ahead = missing
            .iter()
            .find(|s| cues[s.cues.end - 1].end >= position);
        (ahead.or(missing.first()).copied(), missing.len())
    }

    /// The subtitles translated so far, in order of time.
    fn output(&self, cues: &[Cue], sentences: &[Sentence]) -> Vec<Cue> {
        let memory = lock(&self.memory);
        let mut out = Vec::with_capacity(cues.len());
        for sentence in sentences {
            let pieces = &cues[sentence.cues.clone()];
            match memory.sentences.get(&sentence.text) {
                Some(translation) => out.extend(spread(pieces, translation, self.both)),
                // a note or a number is the same in every language
                None if !has_letters(&sentence.text) => out.extend_from_slice(pieces),
                None => {}
            }
        }
        out
    }
}

/// The language a text is written in, if that is sure.
fn language_of(text: &str) -> Option<&'static Language> {
    let found = whatlang::detect(text).filter(|i| i.is_reliable())?;
    CATALOG.language(found.lang().code())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_language_of_a_text_is_told() {
        let code = |text| language_of(text).map(|l| l.code.as_str());
        let english = "Where have you been all this time? I was waiting for you at the station, and nobody came.";
        let german = "Wo bist du die ganze Zeit gewesen? Ich habe am Bahnhof auf dich gewartet, und niemand kam.";
        let persian = "این همه وقت کجا بودی؟ من در ایستگاه منتظرت بودم و هیچ کس نیامد.";
        assert_eq!(code(english), Some("en"));
        assert_eq!(code(german), Some("de"));
        assert_eq!(code(persian), Some("fa"));
        assert_eq!(code("12 : 30"), None);
    }

    #[test]
    fn sentences_are_only_remembered_for_the_same_languages() {
        let mut memory = Memory::default();
        memory.prepare("en", "de");
        memory.sentences.insert("Yes".into(), "Ja".into());
        memory.prepare("en", "de");
        assert_eq!(memory.sentences.len(), 1);
        memory.prepare("en", "sr-Latn");
        assert!(memory.sentences.is_empty());
    }
}
