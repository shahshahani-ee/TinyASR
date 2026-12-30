//! Translates the subtitles in and beside a film. Run on request:
//! `TINY_PLAYER_SUBTITLED=<film with English text subtitles inside> TINY_PLAYER_SRT=<English .srt of the same lines>
//! TINYASR_DATA_DIR=<folder with translation/…, for English to German> cargo test -p tiny-player --test translation -- --ignored`
//! The film should be some minutes long, with sound.

use std::sync::Arc;
use std::sync::mpsc::{Receiver, channel};
use std::time::{Duration, Instant};

use speech::export::Format;
use speech::library::Library;
use speech::store::Store;
use tiny_player::mpv::Mpv;
use tiny_player::subtitles::Subtitles;
use tiny_player::translation::packs::Packs;
use tiny_player::translation::{Report, Translation};

const PATIENCE: Duration = Duration::from_secs(120);

fn variable(name: &str) -> String {
    std::env::var(name).unwrap_or_else(|_| panic!("{name} is needed"))
}

struct Player {
    mpv: Arc<Mpv>,
    subtitles: Subtitles,
    translation: Translation,
}

impl Player {
    fn playing(film: &str, start: &str) -> Player {
        let mpv = Mpv::new(&[
            ("vo", "null"),
            ("ao", "null"),
            ("pause", "yes"),
            ("idle", "yes"),
            ("sid", "1"),
            ("sub-auto", "no"),
        ])
        .unwrap();
        mpv.command(&["loadfile", film, "replace", "0", &format!("start={start}")])
            .unwrap();
        let from: f64 = start.parse().unwrap();
        while mpv.number("time-pos").is_none_or(|t| t < from - 1.0) {
            std::thread::sleep(Duration::from_millis(20));
        }
        let data: std::path::PathBuf = variable("TINYASR_DATA_DIR").into();
        Player {
            mpv: Arc::new(mpv),
            subtitles: Subtitles::new(Arc::new(Library::new(Store::new(data.clone())))),
            translation: Translation::new(Packs::new(data)),
        }
    }

    fn translate(&self, number: u32, to: &str, both: bool) -> Receiver<Report> {
        let (send, reports) = channel();
        let report = move |r| drop(send.send(r));
        self.translation
            .start(self.mpv.clone(), &self.subtitles, number, to, both, report)
            .unwrap();
        reports
    }

    fn shown(&self) -> Option<String> {
        let tracks: Vec<serde_json::Value> =
            serde_json::from_str(&self.mpv.get("track-list").unwrap()).unwrap();
        let shown = tracks
            .iter()
            .find(|t| t["type"] == "sub" && t["selected"] == true)?;
        let file = shown["external-filename"].as_str().unwrap_or("inside");
        Some(file.into())
    }
}

/// The last report, after all that `until` doesn't accept.
fn wait(reports: &Receiver<Report>, until: impl Fn(&Report) -> bool) -> Report {
    let started = Instant::now();
    loop {
        let left = PATIENCE.saturating_sub(started.elapsed());
        let report = reports.recv_timeout(left).expect("it goes on");
        if until(&report) {
            return report;
        }
        let ended = matches!(report, Report::Failed { .. } | Report::Same | Report::Off);
        assert!(!ended, "{report:?}");
    }
}

fn is_done(report: &Report) -> bool {
    matches!(report, Report::Done { .. })
}

#[test]
#[ignore = "needs a film and a model"]
fn translates_what_is_inside_a_film_from_where_it_plays() {
    let player = Player::playing(&variable("TINY_PLAYER_SUBTITLED"), "120");
    let reports = player.translate(1, "de", false);
    wait(
        &reports,
        |r| matches!(r, Report::Progress { done, .. } if *done > 0),
    );
    while player.translation.is_empty() {
        std::thread::sleep(Duration::from_millis(20));
    }
    let first = player.translation.write(Format::Srt);
    assert!(!first.contains("00:00:"), "begins where it plays: {first}");
    assert!(player.shown().unwrap().contains("tiny-player-translation-"));

    // what has been translated is not lost by showing it otherwise
    let reports = player.translate(2, "de", true);
    wait(
        &reports,
        |r| matches!(r, Report::Progress { done, .. } if *done > 0),
    );

    player.translation.stop_job(&player.mpv, 2);
    wait(&reports, |r| *r == Report::Off);
    assert_eq!(player.shown().unwrap(), "inside", "the original is back");
}

#[test]
#[ignore = "needs a film and a model"]
fn translates_every_line_of_a_file() {
    let player = Player::playing(&variable("TINY_PLAYER_SUBTITLED"), "0");
    let file = tempfile::tempdir().unwrap();
    // the name tells no language
    let copy = file.path().join("a;b, c.srt");
    let original = std::fs::read_to_string(variable("TINY_PLAYER_SRT")).unwrap();
    let original = original.replace("\r\n", "\n");
    let lines = 40;
    let some: Vec<&str> = original.split("\n\n").take(lines).collect();
    std::fs::write(&copy, some.join("\n\n")).unwrap();
    player
        .mpv
        .command(&["sub-add", &copy.to_string_lossy(), "select"])
        .unwrap();

    let started = Instant::now();
    let reports = player.translate(1, "de", true);
    let done = wait(&reports, is_done);
    println!("{lines} lines in {:?}", started.elapsed());
    assert_eq!(done, Report::Done { lines });
    let german = player.translation.write(Format::Srt);
    println!("{}", german.lines().take(16).collect::<Vec<_>>().join("\n"));
    assert_eq!(german.matches(" --> ").count(), lines);

    // choosing another one ends it, and leaves that alone
    let reports = player.translate(2, "de", false);
    wait(&reports, is_done);
    player.mpv.set("sid", "no").unwrap();
    player.translation.stop_job(&player.mpv, 2);
    assert_eq!(player.shown(), None);

    // English is what they are in
    player.mpv.set("sid", "2").unwrap();
    let reports = player.translate(3, "en", false);
    assert_eq!(wait(&reports, |r| *r == Report::Same), Report::Same);
}
