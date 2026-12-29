//! Audio out of files: recordings, music and the sound of videos.

mod ogg_file;
mod windows_file;

use std::path::Path;

use crate::error::Result;
use crate::resample::Resampler;

/// A sample this much later (s) than the audio before it ends is after a gap, not just imprecisely timed.
const GAP: f64 = 0.2;
/// The longest gap (s) to believe; a longer one is taken for a damaged time.
const LONGEST_GAP: f64 = 600.0;

/// A piece of a file's audio, its channels already mixed.
struct Block {
    rate: u32,
    mono: Vec<f32>,
    /// When it starts (s), if the file says.
    at: Option<f64>,
}

trait Track {
    /// Length in seconds, if the file says.
    fn duration(&self) -> Option<f32>;
    /// None: the end.
    fn next(&mut self) -> Result<Option<Block>>;
}

/// A file's first audio track, as 16 kHz mono.
pub struct AudioFile {
    track: Box<dyn Track>,
    /// Made for the rate of the audio so far.
    resampler: Option<(u32, Resampler)>,
    /// Seconds of audio read so far, with gaps.
    heard: f64,
}

impl AudioFile {
    pub fn open(path: &Path) -> Result<AudioFile> {
        // Windows reads Ogg only with an extension from the Store.
        let track: Box<dyn Track> = match ogg_file::open(path)? {
            Some(track) => track,
            None => Box::new(windows_file::WindowsFile::open(path)?),
        };
        Ok(AudioFile { track, resampler: None, heard: 0.0 })
    }

    /// Length in seconds, if the file says.
    pub fn duration(&self) -> Option<f32> {
        self.track.duration()
    }

    /// The next piece of audio (which may be empty), or None at the end.
    pub fn read(&mut self) -> Result<Option<Vec<f32>>> {
        let Some(Block { rate, mut mono, at }) = self.track.next()? else {
            // what the filter still holds, once
            return Ok(self.resampler.take().map(|(_, mut r)| r.finish()));
        };
        // The sound of a video can start late or have holes. Without them, all later times would be too early.
        if let Some(gap) = at.map(|at| at - self.heard)
            && (GAP..LONGEST_GAP).contains(&gap)
        {
            mono.splice(..0, std::iter::repeat_n(0.0, (gap * f64::from(rate)) as usize));
        }
        self.heard += mono.len() as f64 / f64::from(rate);
        let mut out = Vec::new();
        if self.resampler.as_ref().is_none_or(|(r, _)| *r != rate)
            && let Some((_, mut old)) = self.resampler.replace((rate, Resampler::new(rate)))
        {
            out = old.finish();
        }
        if let Some((_, resampler)) = &mut self.resampler {
            out.extend(resampler.push(&mono));
        }
        Ok(Some(out))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::error::Error;

    /// A 16-bit PCM .wav.
    fn wav(rate: u32, channels: u16, samples: &[i16]) -> Vec<u8> {
        let data: Vec<u8> = samples.iter().flat_map(|s| s.to_le_bytes()).collect();
        let mut out = Vec::new();
        out.extend(b"RIFF");
        out.extend((36 + data.len() as u32).to_le_bytes());
        out.extend(b"WAVEfmt \x10\0\0\0\x01\0");
        out.extend(channels.to_le_bytes());
        out.extend(rate.to_le_bytes());
        out.extend((rate * 2 * channels as u32).to_le_bytes());
        out.extend((2 * channels).to_le_bytes());
        out.extend(16u16.to_le_bytes());
        out.extend(b"data");
        out.extend((data.len() as u32).to_le_bytes());
        out.extend(data);
        out
    }

    #[test]
    fn reads_stereo_as_16_khz_mono() {
        let dir = tempfile::tempdir().unwrap();
        // a name that isn't plain ASCII, with a character that means something in URLs
        let path = dir.path().join("گفتار #1 50%.wav");
        let samples: Vec<i16> = (0..48_000).flat_map(|_| [16_384, 0]).collect();
        std::fs::write(&path, wav(48_000, 2, &samples)).unwrap();
        let mut file = AudioFile::open(&path).unwrap();
        assert!((file.duration().unwrap() - 1.0).abs() < 0.01);
        let mut all = Vec::new();
        while let Some(block) = file.read().unwrap() {
            all.extend(block);
        }
        assert!((all.len() as i64 - 16_000).abs() <= 2, "{}", all.len());
        assert!((all[8_000] - 0.25).abs() < 0.001, "the channels' average, not {}", all[8_000]);
    }

    #[test]
    fn says_so_when_there_is_no_audio() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("notes.mp3");
        std::fs::write(&path, "just some text").unwrap();
        assert!(matches!(AudioFile::open(&path), Err(Error::Decode(_))));
        assert!(matches!(AudioFile::open(&dir.path().join("missing.wav")), Err(Error::Decode(_))));
    }
}
