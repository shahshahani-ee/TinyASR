//! Real speech through the real models. They are too big for the repository, so these tests run only when asked:
//!
//!     $env:TINYASR_DATA_DIR = "<folder with models\en-ru-uk.tzf>"
//!     $env:TINYASR_TEST_AUDIO = "<folder with recordings of TEXT: en.wav, en.mp3, ...>"
//!     cargo test --release -p speech --test recognition -- --ignored

use std::cell::Cell;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};

use speech::capture::{Capture, Kind, Source, Timeline};
use speech::decode::AudioFile;
use speech::engine::{Engine, Speaker, Update, Word, listen, transcribe};
use speech::error::Error;
use speech::export::Format;
use speech::store::Store;

const TEXT: &str = "The weather in London is cold today. We will meet at the station at seven in the evening. \
                    Please bring your umbrella, because it might rain. After dinner, we can walk along the river and \
                    talk about the new project.";
const MODEL: &str = "en-ru-uk";

fn folder(var: &str) -> PathBuf {
    std::env::var_os(var).unwrap_or_else(|| panic!("set {var}")).into()
}

fn store() -> Store {
    Store::new(folder("TINYASR_DATA_DIR"))
}

/// Lower-case words without punctuation.
fn normal(text: &str) -> Vec<String> {
    let clean: String = text.to_lowercase().chars().filter(|c| c.is_alphanumeric() || c.is_whitespace()).collect();
    // the model writes spoken times as numbers
    clean.replace("seven in the evening", "7 pm").split_whitespace().map(Into::into).collect()
}

/// Word errors against TEXT.
fn errors(words: &[Word]) -> usize {
    let heard = normal(&words.iter().map(|w| w.text.as_str()).collect::<Vec<_>>().join(" "));
    let mut row: Vec<usize> = (0..=heard.len()).collect();
    for (i, want) in normal(TEXT).iter().enumerate() {
        let mut next = vec![i + 1];
        for (j, got) in heard.iter().enumerate() {
            next.push((row[j] + usize::from(want != got)).min(row[j + 1] + 1).min(next[j] + 1));
        }
        row = next;
    }
    row[heard.len()]
}

fn assert_heard(what: &str, words: &[Word]) {
    let text: String = words.iter().map(|w| format!("{} ", w.text)).collect();
    assert!(errors(words) <= 2, "{what}: {text}");
    assert!(words.windows(2).all(|w| w[0].start <= w[1].start), "{what}: words out of order");
}

#[test]
#[ignore = "needs models and recordings"]
fn every_file_type_gives_the_text() {
    let models = Engine::default().recognizer(&store(), MODEL).unwrap();
    let mut files: Vec<_> = std::fs::read_dir(folder("TINYASR_TEST_AUDIO")).unwrap().map(|f| f.unwrap().path()).filter(|p| p.is_file()).collect();
    files.sort();
    assert!(!files.is_empty());
    for path in files {
        let (mut words, mut end) = (Vec::new(), 0.0);
        transcribe(&models, "en", &path, &AtomicBool::new(false), |u| match u {
            Update::Commit { words: w } => words.extend(w),
            Update::Progress { position, .. } => end = position,
            _ => {}
        })
        .unwrap_or_else(|e| panic!("{}: {e}", path.display()));
        assert_heard(&path.display().to_string(), &words);
        assert!(end > 10.0, "{}: progress ends at {end}", path.display());
    }
}

/// late/en.mkv: the same recording, its audio track starting at 3 s.
#[test]
#[ignore = "needs models and recordings"]
fn times_count_from_the_start_of_the_video() {
    let models = Engine::default().recognizer(&store(), MODEL).unwrap();
    let first_word = |file: &str| {
        let mut first = None;
        transcribe(&models, "en", &folder("TINYASR_TEST_AUDIO").join(file), &AtomicBool::new(false), |u| {
            if let Update::Commit { words } = u {
                first = first.or(Some(words[0].start));
            }
        })
        .unwrap();
        first.unwrap()
    };
    let shift = first_word("late/en.mkv") - first_word("en.wav");
    assert!((shift - 3.0).abs() < 0.3, "{shift}");
}

#[test]
#[ignore = "needs models and recordings"]
fn live_audio_gives_the_text() {
    let models = Engine::default().recognizer(&store(), MODEL).unwrap();
    let mut file = AudioFile::open(&folder("TINYASR_TEST_AUDIO").join("en.wav")).unwrap();
    let ended = Cell::new(false);
    let next = || {
        let block = file.read();
        ended.set(matches!(block, Ok(None)));
        Ok(block?.map(|b| vec![b]))
    };
    let (mut words, mut partials, mut final_early) = (Vec::new(), 0, 0);
    listen(&models, "en", &[None], next, |u| match u {
        Update::Commit { words: w } => {
            final_early += if ended.get() { 0 } else { w.len() };
            words.extend(w);
        }
        Update::Revise { from, words: w } => {
            words.truncate(from);
            words.extend(w);
        }
        Update::Partial { .. } => partials += 1,
        _ => {}
    })
    .unwrap();
    assert_heard("live", &words);
    assert!(partials > 5, "text appears while speaking: {partials}");
    assert!(final_early > 10, "sentences become final before the end: {final_early} words");
}

#[test]
#[ignore = "needs models and recordings"]
fn detects_english() {
    let engine = Engine::default();
    let path = folder("TINYASR_TEST_AUDIO").join("en.wav");
    let found = engine.detect(&path, &AtomicBool::new(false)).unwrap().expect("there is speech");
    assert_eq!(found.code, "en");
    assert!(found.confidence > 0.6);
}

#[test]
#[ignore = "needs models and recordings"]
fn stops_when_told_to() {
    let models = Engine::default().recognizer(&store(), MODEL).unwrap();
    let stop = AtomicBool::new(false);
    let path = folder("TINYASR_TEST_AUDIO").join("en.wav");
    let result = transcribe(&models, "en", &path, &stop, |_| stop.store(true, Ordering::Relaxed));
    assert!(matches!(result, Err(Error::Cancelled)));
}

#[test]
#[ignore = "needs models and recordings"]
fn a_missing_or_broken_model_is_an_error() {
    let dir = tempfile::tempdir().unwrap();
    let store = Store::new(dir.path().into());
    assert!(matches!(Engine::default().recognizer(&store, MODEL), Err(Error::NotInstalled)));
    std::fs::create_dir_all(dir.path().join("models")).unwrap();
    std::fs::write(store.path(MODEL), b"not a model").unwrap();
    assert!(matches!(Engine::default().recognizer(&store, MODEL), Err(Error::BadModel(_))));
}

fn samples(path: PathBuf) -> Vec<f32> {
    let mut file = AudioFile::open(&path).unwrap();
    std::iter::from_fn(|| file.read().unwrap()).flatten().collect()
}

/// meeting/me.wav: "Good morning everyone. Did you finish the budget report?"
/// meeting/other.wav: "Yes, I sent the budget report to the whole team yesterday."
#[test]
#[ignore = "needs models and recordings"]
fn a_meeting_says_who_said_what() {
    const PACKET: usize = 160;
    let models = Engine::default().recognizer(&store(), MODEL).unwrap();
    let me = samples(folder("TINYASR_TEST_AUDIO").join("meeting/me.wav"));
    let other = samples(folder("TINYASR_TEST_AUDIO").join("meeting/other.wav"));
    // the microphone always delivers; the app's sound only while it plays, from 1 s after the question
    let answer = (me.len() + 16_000).next_multiple_of(PACKET);
    let total = answer + other.len() + 16_000;
    let mut timeline = Timeline::new(2);
    let mut at = 0;
    let mut words = Vec::new();
    let next = || {
        if at >= total {
            return Ok(None);
        }
        for _ in 0..10 {
            let mut heard = me.get(at..).unwrap_or_default().to_vec();
            heard.resize(PACKET, 0.0); // cut, or silent once done
            timeline.add(0, at + PACKET, &heard);
            if let Some(playing) = at.checked_sub(answer).and_then(|a| other.get(a..)).filter(|p| !p.is_empty()) {
                let packet = &playing[..PACKET.min(playing.len())];
                timeline.add(1, at + packet.len(), packet);
            }
            at += PACKET;
        }
        Ok(Some(timeline.take(at.saturating_sub(3_200))))
    };
    let tracks = [Some(Speaker::You), Some(Speaker::Others)];
    let mut unfinished = [false; 2];
    listen(&models, "en", &tracks, next, |u| match u {
        Update::Revise { from, words: w } => {
            words.truncate(from);
            words.extend(w);
        }
        Update::Partial { speaker, words } if !words.is_empty() => {
            unfinished[usize::from(speaker == Some(Speaker::Others))] = true;
        }
        _ => {}
    })
    .unwrap();
    assert_eq!(unfinished, [true; 2], "both appear while speaking");
    let said = |speaker| {
        let words: Vec<_> = words.iter().filter(|w| w.speaker == Some(speaker)).map(|w| w.text.as_str()).collect();
        normal(&words.join(" ")).join(" ")
    };
    let (you, others) = (said(Speaker::You), said(Speaker::Others));
    assert!(you.contains("did you finish the budget report") && !you.contains("yesterday"), "{you}");
    assert!(others.contains("budget report to the whole team yesterday") && !others.contains("finish"), "{others}");
    let text = Format::Txt.write(&words);
    println!("{text}");
    assert!(text.starts_with("You: ") && text.matches("Others: ").count() == 1, "{text}");
}

/// Both sides talk without a pause: recognizing them must take well under the time they talk.
#[test]
#[ignore = "needs a model and recordings"]
fn two_speakers_at_once_keep_up() {
    const SECONDS: usize = 60;
    let models = Engine::default().recognizer(&store(), MODEL).unwrap();
    let talk = |file: &str| -> Vec<f32> {
        let audio = samples(folder("TINYASR_TEST_AUDIO").join(file));
        audio.into_iter().cycle().take(SECONDS * 16_000).collect()
    };
    let (me, other) = (talk("meeting/me.wav"), talk("meeting/other.wav"));
    let mut blocks = me.chunks(1_600).zip(other.chunks(1_600));
    let next = || Ok(blocks.next().map(|(a, b)| vec![a.to_vec(), b.to_vec()]));
    let start = std::time::Instant::now();
    listen(&models, "en", &[Some(Speaker::You), Some(Speaker::Others)], next, |_| {}).unwrap();
    let share = start.elapsed().as_secs_f32() / SECONDS as f32;
    println!("two speakers take {:.0}% of real time", share * 100.0);
    assert!(share < 0.5, "{share}");
}

/// Opens the default speakers twice, for 2 s. Only counts: the audio is thrown away.
#[test]
#[ignore = "needs a sound card"]
fn devices_deliver_in_real_time_even_when_silent() {
    let source = Source { kind: Kind::Playback, name: None };
    let mut capture = Capture::start(&[source.clone(), source]).unwrap();
    let start = std::time::Instant::now();
    let stop = AtomicBool::new(false);
    let mut heard = 0;
    while let Some(block) = capture.next(&stop).unwrap() {
        assert_eq!(block[0].len(), block[1].len());
        heard += block[0].len();
        stop.store(start.elapsed().as_secs() >= 2, Ordering::Relaxed);
    }
    let seconds = heard as f32 / 16_000.0;
    assert!((1.7..2.4).contains(&seconds), "{seconds} s");
}
