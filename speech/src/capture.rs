//! Live audio: a microphone, what apps are playing (WASAPI loopback of a speaker), or both, as for a meeting.

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc::{Receiver, Sender, channel};
use std::time::{Duration, Instant};

use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use cpal::{FromSample, SampleFormat, SizedSample, StreamConfig};
use serde::{Deserialize, Serialize};

use crate::error::{Error, Result};
use crate::resample::{RATE, Resampler};

/// How often audio is passed on.
const BLOCK: Duration = Duration::from_millis(100);
/// Samples to stay behind the present, for devices that deliver late.
const LAG: usize = RATE as usize / 5;
/// Packets arrive up to this many samples early or late without there being a gap between them.
const SEAM: usize = RATE as usize / 10;

#[derive(Clone, Copy, Debug, Deserialize, PartialEq, Serialize)]
#[serde(rename_all = "lowercase")]
pub enum Kind {
    Microphone,
    /// What an output device plays.
    Playback,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
pub struct Source {
    pub kind: Kind,
    /// The device's name; None: whichever is the default when listening starts.
    pub name: Option<String>,
}

fn devices(host: &cpal::Host, kind: Kind) -> Vec<cpal::Device> {
    let found = match kind {
        Kind::Microphone => host.input_devices().map(|d| d.collect()),
        Kind::Playback => host.output_devices().map(|d| d.collect()),
    };
    // No audio service or no devices: either way there is nothing to list, and opening one will say why.
    found.unwrap_or_default()
}

/// The names of all devices there are now.
pub fn sources() -> Vec<Source> {
    let host = cpal::default_host();
    [Kind::Microphone, Kind::Playback]
        .into_iter()
        .flat_map(|kind| devices(&host, kind).into_iter().map(move |d| (kind, d)))
        .filter_map(|(kind, d)| Some(Source { kind, name: Some(d.name().ok()?) }))
        .collect()
}

enum Packet {
    /// Mono audio at the device's rate, and when it arrived: about the time its last sample was heard.
    Audio(Instant, Vec<f32>),
    Failed(String),
}

/// Puts audio from several devices on one time line.
pub struct Timeline {
    /// For each device, its 16 kHz audio from `given` on.
    tracks: Vec<Vec<f32>>,
    /// Samples given out.
    given: usize,
}

impl Timeline {
    pub fn new(tracks: usize) -> Timeline {
        Timeline { tracks: vec![Vec::new(); tracks], given: 0 }
    }

    /// Adds `audio` that ended at sample `end` of the time line. What is there of a track always continues without a
    /// seam, unless there was a real gap: Windows sends nothing at all while no app plays anything.
    pub fn add(&mut self, track: usize, end: usize, audio: &[f32]) {
        let track = &mut self.tracks[track];
        let start = end.saturating_sub(audio.len());
        let missing = start.saturating_sub(self.given + track.len());
        if missing > SEAM {
            track.resize(track.len() + missing, 0.0);
        }
        track.extend_from_slice(audio);
    }

    /// Each track up to sample `end`, all equally long; a device that gave nothing was silent.
    pub fn take(&mut self, end: usize) -> Vec<Vec<f32>> {
        let n = end.saturating_sub(self.given);
        self.given += n;
        self.tracks
            .iter_mut()
            .map(|track| {
                let mut block: Vec<f32> = track.drain(..n.min(track.len())).collect();
                block.resize(n, 0.0);
                block
            })
            .collect()
    }

    /// Where the longest track ends.
    pub fn end(&self) -> usize {
        self.given + self.tracks.iter().map(Vec::len).max().unwrap_or(0)
    }
}

struct Device {
    /// None once stopped.
    stream: Option<cpal::Stream>,
    packets: Receiver<Packet>,
    resampler: Resampler,
}

impl Device {
    fn start(source: &Source) -> Result<Device> {
        let host = cpal::default_host();
        let device = match (&source.name, source.kind) {
            (Some(name), kind) => devices(&host, kind).into_iter().find(|d| d.name().is_ok_and(|n| n == *name)),
            (None, Kind::Microphone) => host.default_input_device(),
            (None, Kind::Playback) => host.default_output_device(),
        }
        .ok_or(Error::NoDevice)?;
        let failed = |e: &dyn std::fmt::Display| Error::Capture(e.to_string());
        let config = match source.kind {
            Kind::Microphone => device.default_input_config(),
            Kind::Playback => device.default_output_config(),
        }
        .map_err(|e| failed(&e))?;
        let (tx, packets) = channel();
        let format = config.sample_format();
        let config: StreamConfig = config.into();
        let stream = match format {
            SampleFormat::F32 => open::<f32>(&device, &config, tx),
            SampleFormat::I16 => open::<i16>(&device, &config, tx),
            SampleFormat::I32 => open::<i32>(&device, &config, tx),
            SampleFormat::U8 => open::<u8>(&device, &config, tx),
            other => return Err(Error::Capture(format!("unsupported sample format {other}"))),
        }
        .map_err(|e| failed(&e))?;
        stream.play().map_err(|e| failed(&e))?;
        Ok(Device { stream: Some(stream), packets, resampler: Resampler::new(config.sample_rate.0) })
    }
}

/// A running recording of one or more devices. Audio is kept (not dropped) if it isn't taken in time.
pub struct Capture {
    devices: Vec<Device>,
    timeline: Timeline,
    started: Instant,
    ended: bool,
}

impl Capture {
    pub fn start(sources: &[Source]) -> Result<Capture> {
        if sources.is_empty() {
            return Err(Error::NoDevice);
        }
        let devices = sources.iter().map(Device::start).collect::<Result<Vec<_>>>()?;
        Ok(Capture { timeline: Timeline::new(devices.len()), devices, started: Instant::now(), ended: false })
    }

    /// The next block of 16 kHz mono audio of each source; None once `stop` is set and everything recorded until then was given out.
    pub fn next(&mut self, stop: &AtomicBool) -> Result<Option<Vec<Vec<f32>>>> {
        if self.ended {
            return Ok(None);
        }
        std::thread::sleep(BLOCK);
        if stop.load(Ordering::Relaxed) {
            self.devices.iter_mut().for_each(|d| d.stream = None);
            self.ended = true;
        }
        // before looking for packets, so that everything heard until then is among them
        let due = self.sample_at(Instant::now()).saturating_sub(LAG);
        self.collect()?;
        let end = if self.ended { self.timeline.end() } else { due };
        Ok(Some(self.timeline.take(end)))
    }

    fn collect(&mut self) -> Result<()> {
        for i in 0..self.devices.len() {
            while let Ok(packet) = self.devices[i].packets.try_recv() {
                match packet {
                    Packet::Audio(at, x) => {
                        let audio = self.devices[i].resampler.push(&x);
                        self.timeline.add(i, self.sample_at(at), &audio);
                    }
                    Packet::Failed(why) => return Err(Error::Capture(why)),
                }
            }
        }
        Ok(())
    }

    fn sample_at(&self, t: Instant) -> usize {
        (t.saturating_duration_since(self.started).as_secs_f64() * f64::from(RATE)) as usize
    }
}

fn open<T>(
    device: &cpal::Device,
    config: &StreamConfig,
    tx: Sender<Packet>,
) -> std::result::Result<cpal::Stream, cpal::BuildStreamError>
where
    T: SizedSample,
    f32: FromSample<T>,
{
    let channels = config.channels.max(1) as usize;
    let errors = tx.clone();
    // Sending fails only when the recording was just ended: nobody wants the audio then.
    device.build_input_stream(
        config,
        move |data: &[T], _: &_| {
            let mono = data
                .chunks_exact(channels)
                .map(|frame| frame.iter().map(|&s| f32::from_sample_(s)).sum::<f32>() / channels as f32)
                .collect();
            let _ = tx.send(Packet::Audio(Instant::now(), mono));
        },
        move |e| {
            let _ = errors.send(Packet::Failed(e.to_string()));
        },
        None,
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tracks_stay_apart_and_in_step() {
        let mut t = Timeline::new(2);
        t.add(0, 1_000, &[0.25; 1_000]);
        t.add(1, 1_000, &[0.5; 1_000]);
        assert_eq!(t.take(600), [[0.25; 600], [0.5; 600]]);
        assert_eq!(t.take(1_000), [[0.25; 400], [0.5; 400]]);
    }

    #[test]
    fn a_silent_device_does_not_hold_up_the_other() {
        let mut t = Timeline::new(2);
        t.add(0, 5_000, &[0.25; 5_000]);
        assert_eq!(t.take(5_000), [[0.25; 5_000], [0.0; 5_000]]);
        // the second starts to play at 20,000
        t.add(0, 21_000, &[0.25; 16_000]);
        t.add(1, 21_000, &[0.5; 1_000]);
        let x = t.take(21_000);
        assert_eq!(x[0], [0.25; 16_000]);
        assert!(x[1][..15_000].iter().all(|&s| s == 0.0) && x[1][15_000..].iter().all(|&s| s == 0.5));
    }

    #[test]
    fn packets_arriving_unevenly_are_joined_without_holes() {
        let mut t = Timeline::new(1);
        for (i, late) in [0, 900, 100, 1_500, 0, 700].into_iter().enumerate() {
            t.add(0, (i + 1) * 160 + late, &[0.5; 160]);
        }
        assert_eq!(t.end(), 960);
        assert_eq!(t.take(960), [[0.5; 960]]);
    }

    #[test]
    fn silence_is_still_time() {
        let mut t = Timeline::new(2);
        assert_eq!(t.take(200), [[0.0; 200], [0.0; 200]]);
        assert!(t.take(200).iter().all(Vec::is_empty));
    }
}
