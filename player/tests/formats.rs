//! Reads the sound of every file in a folder as the recognizer gets it. Needs files, so it is run on request:
//! `TINY_PLAYER_MEDIA=<folder> cargo test -p tiny-player --test formats -- --ignored`

use std::path::PathBuf;
use std::sync::Mutex;

use speech::resample::RATE;
use tiny_player::previews::Previews;
use tiny_player::tap::Tap;

fn files() -> Vec<PathBuf> {
    let dir = std::env::var_os("TINY_PLAYER_MEDIA")
        .expect("TINY_PLAYER_MEDIA names a folder with videos and recordings");
    let mut files: Vec<_> = std::fs::read_dir(dir)
        .unwrap()
        .map(|e| e.unwrap().path())
        .collect();
    files.sort();
    files
}

/// Seconds of sound, and how loud it is on average.
fn listen(path: &str, start: f32) -> Result<(f32, f32), String> {
    let mut tap = Tap::open(path, "1", start, &Mutex::default()).map_err(|e| e.to_string())?;
    let (mut samples, mut power) = (0usize, 0.0f64);
    while let Some(block) = tap.read().map_err(|e| e.to_string())? {
        samples += block.len();
        power += block.iter().map(|s| f64::from(s * s)).sum::<f64>();
    }
    Ok((
        samples as f32 / RATE as f32,
        (power / samples.max(1) as f64).sqrt() as f32,
    ))
}

#[test]
#[ignore = "needs media files"]
fn the_sound_of_every_file_can_be_read() {
    let mut failures = Vec::new();
    for file in files() {
        let started = std::time::Instant::now();
        let path = file.to_string_lossy();
        let (whole, part) = (listen(&path, 0.0), listen(&path, 5.0));
        println!(
            "{:24} {whole:?} from 5 s: {part:?} in {:?}",
            file.file_name().unwrap().to_string_lossy(),
            started.elapsed()
        );
        let good = matches!((&whole, &part), (Ok((a, loud)), Ok((b, _))) if *loud > 0.005 && (a - b - 5.0).abs() < 0.3);
        if !good {
            failures.push(file);
        }
    }
    assert!(failures.is_empty(), "{failures:?}");
}

#[test]
#[ignore = "needs media files"]
fn every_film_has_previews() {
    let mut failures = Vec::new();
    for file in files() {
        let path = file.to_string_lossy();
        if file
            .file_name()
            .unwrap()
            .to_string_lossy()
            .starts_with("sound.")
        {
            continue;
        }
        let previews = Previews::default();
        let mut times = Vec::new();
        for time in [0.0, 6.0, 3.0, 7.9] {
            let started = std::time::Instant::now();
            let picture = previews.picture(&path, time);
            times.push(started.elapsed().as_millis());
            if !picture
                .as_ref()
                .is_ok_and(|p| p.starts_with(&[0xff, 0xd8]) && p.len() > 500)
            {
                failures.push((file.clone(), time, picture.map(|p| p.len())));
            }
        }
        println!(
            "{:24} {times:?} ms",
            file.file_name().unwrap().to_string_lossy()
        );
    }
    assert!(failures.is_empty(), "{failures:?}");
}

#[test]
fn a_broken_film_has_no_previews() {
    let dir = tempfile::tempdir().unwrap();
    let file = dir.path().join("broken.mp4");
    std::fs::write(&file, b"this is no film").unwrap();
    assert!(
        Previews::default()
            .picture(&file.to_string_lossy(), 1.0)
            .is_err()
    );
}

#[test]
fn a_file_that_is_not_one_is_an_error() {
    let dir = tempfile::tempdir().unwrap();
    let file = dir.path().join("broken.mp4");
    std::fs::write(&file, b"this is no film").unwrap();
    assert!(listen(&file.to_string_lossy(), 0.0).is_err());
    assert!(listen("Z:/nowhere.mkv", 0.0).is_err());
}
