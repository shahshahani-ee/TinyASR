//! Makes subtitles for a ten-minute recording that says the same four sentences every 20 seconds. Run on request:
//! `TINY_PLAYER_LONG=<file> TINYASR_DATA_DIR=<folder with models/en-ru-uk.tzf> cargo test -p tiny-player --test speech -- --ignored`

use std::sync::Arc;
use std::sync::mpsc::{Receiver, channel};
use std::time::{Duration, Instant};

use speech::export::Format;
use speech::library::{Language, Library};
use speech::store::Store;
use tiny_player::mpv::Mpv;
use tiny_player::subtitles::{Report, Subtitles};

const PATIENCE: Duration = Duration::from_secs(120);
const PERIOD: f32 = 20.0;
const REPEATS: usize = 30;

fn variable(name: &str) -> String {
    std::env::var(name).unwrap_or_else(|_| panic!("{name} is needed"))
}

/// Start (s) and text of each subtitle.
fn cues(subtitles: &Subtitles) -> Vec<(f32, String)> {
    let seconds = |t: &str| {
        t.replace(',', ".")
            .split(':')
            .fold(0.0, |sum, part| sum * 60.0 + part.parse::<f32>().unwrap())
    };
    let srt = subtitles.write(Format::Srt).replace('\r', "");
    let cue = |block: &str| {
        let mut lines = block.lines().skip(1);
        let start = seconds(lines.next()?.split(" --> ").next()?);
        Some((start, lines.collect::<Vec<_>>().join(" ")))
    };
    srt.split("\n\n").filter_map(cue).collect()
}

fn wait(reports: &Receiver<Report>, mut until: impl FnMut(&Report) -> bool) {
    let started = Instant::now();
    loop {
        let report = reports
            .recv_timeout(PATIENCE.saturating_sub(started.elapsed()))
            .expect("it goes on");
        assert!(
            !matches!(
                report,
                Report::Failed { .. } | Report::Undetected | Report::Off
            ),
            "{report:?}"
        );
        if until(&report) {
            return;
        }
    }
}

#[test]
#[ignore = "needs a recording and a model"]
fn starts_where_it_plays_follows_jumps_and_misses_nothing() {
    let mpv = Arc::new(
        Mpv::new(&[
            ("vo", "null"),
            ("ao", "null"),
            ("pause", "yes"),
            ("idle", "yes"),
        ])
        .unwrap(),
    );
    mpv.command(&[
        "loadfile",
        &variable("TINY_PLAYER_LONG"),
        "replace",
        "0",
        "start=300",
    ])
    .unwrap();
    while mpv.number("time-pos").is_none_or(|t| t < 299.0) {
        std::thread::sleep(Duration::from_millis(20));
    }
    let library = Arc::new(Library::new(Store::new(
        variable("TINYASR_DATA_DIR").into(),
    )));
    let subtitles = Subtitles::new(library);
    let (send, reports) = channel();
    let language = Language {
        model: "en-ru-uk".into(),
        code: "en".into(),
    };
    let started = Instant::now();
    // Restarted in the middle of its work, the first one must leave nothing in the second one's words.
    let (first_send, first) = channel();
    subtitles
        .start(mpv.clone(), 1, Some(language.clone()), move |r| {
            drop(first_send.send(r))
        })
        .unwrap();
    wait(
        &first,
        |r| matches!(r, Report::Progress { done } if *done > 10.0),
    );
    subtitles
        .start(mpv.clone(), 2, Some(language.clone()), move |r| {
            drop(send.send(r))
        })
        .unwrap();
    assert!(
        first.iter().any(|r| r == Report::Off),
        "the first one says that it has ended"
    );
    subtitles
        .start(mpv.clone(), 1, Some(language), |r| {
            panic!("a late start of an old job: {r:?}")
        })
        .unwrap();

    wait(
        &reports,
        |r| matches!(r, Report::Progress { done } if *done > 30.0),
    );
    let first = cues(&subtitles);
    assert!(first[0].0 >= 298.0, "starts where it plays: {:?}", first[0]);

    mpv.command(&["seek", "60", "absolute"]).unwrap();
    let mut jumped = None;
    wait(&reports, |_| {
        jumped = cues(&subtitles).first().filter(|c| c.0 < 200.0).cloned();
        jumped.is_some()
    });
    let jumped = jumped.unwrap();
    assert!(
        (57.0..75.0).contains(&jumped.0),
        "follows the jump: {jumped:?}"
    );

    wait(&reports, |r| matches!(r, Report::Done { .. }));
    println!("done in {:?}", started.elapsed());
    let all = cues(&subtitles);
    assert!(all.is_sorted_by(|a, b| a.0 <= b.0), "in order");
    let mut wrong = Vec::new();
    for (word, at) in [
        ("weather", 0.0),
        ("station", 2.5),
        ("umbrella", 6.0),
        ("river", 9.8),
    ] {
        for i in 0..REPEATS {
            let from = i as f32 * PERIOD + at;
            let said = all
                .iter()
                .filter(|(t, text)| (t - from).abs() < 1.5 && text.contains(word))
                .count();
            if said != 1 {
                wrong.push((word, from, said));
            }
        }
    }
    assert!(
        wrong.is_empty(),
        "missing or twice: {wrong:?} {:?}",
        all.iter()
            .filter(|c| wrong.iter().any(|w| (c.0 - w.1).abs() < 8.0))
            .collect::<Vec<_>>()
    );
    let tracks = mpv.get("track-list").unwrap();
    assert_eq!(
        tracks.matches("\"external-filename\"").count(),
        1,
        "one track, however often it was refreshed"
    );
}
