//! Ogg files (Opus, as voice messages are, and Vorbis), which Windows can't read by itself.

use std::fs::File;
use std::io::{BufReader, ErrorKind, Read, Seek, SeekFrom};
use std::path::Path;

use lewton::inside_ogg::OggStreamReader;
use ogg::PacketReader;
use opus_decoder::OpusDecoder;

use super::{Block, Track};
use crate::error::{Error, Result};

/// Opus always counts time at this rate.
const OPUS_RATE: u32 = 48_000;
/// The longest Opus packet: 120 ms.
const OPUS_LONGEST: usize = 5760;
/// "OggS", version, flags, granule position: the start of every page.
const PAGE_START: usize = 14;
/// An Ogg page is at most this long, so the last one starts this near to the end.
const PAGE_LONGEST: u64 = 65_307;
/// The first packet of a file with one track follows the 27 bytes of the page's header and one segment length.
const FIRST_PACKET: usize = 28;

type Input = BufReader<File>;

fn failed(e: impl std::fmt::Display) -> Error {
    Error::Decode(e.to_string())
}

/// None: not an Ogg file with Opus or Vorbis.
pub fn open(path: &Path) -> Result<Option<Box<dyn Track>>> {
    let mut input = BufReader::new(File::open(path).map_err(failed)?);
    let mut start = [0; FIRST_PACKET + 8];
    match input.read_exact(&mut start) {
        Err(e) if e.kind() == ErrorKind::UnexpectedEof => return Ok(None),
        result => result.map_err(failed)?,
    }
    if !start.starts_with(b"OggS") {
        return Ok(None);
    }
    let end = last_position(&mut input).map_err(failed)?;
    input.rewind().map_err(failed)?;
    let codec = &start[FIRST_PACKET..];
    if codec == b"OpusHead" {
        return Ok(Some(Box::new(OpusFile::open(input, end)?)));
    }
    if codec.starts_with(b"\x01vorbis") {
        return Ok(Some(Box::new(VorbisFile::open(input, end)?)));
    }
    Ok(None)
}

/// The granule position of the last page: where the audio ends, in samples.
fn last_position(input: &mut Input) -> std::io::Result<Option<u64>> {
    let len = input.seek(SeekFrom::End(0))?;
    input.seek(SeekFrom::Start(len.saturating_sub(PAGE_LONGEST)))?;
    let mut tail = Vec::new();
    input.read_to_end(&mut tail)?;
    let page = tail.windows(PAGE_START).rfind(|w| w.starts_with(b"OggS"));
    Ok(page.and_then(|p| p[6..].try_into().ok()).map(u64::from_le_bytes).filter(|&p| p != u64::MAX))
}

struct OpusFile {
    packets: PacketReader<Input>,
    /// The track being read; others in the file are ignored.
    serial: Option<u32>,
    decoder: OpusDecoder,
    channels: usize,
    gain: f32,
    /// Samples still to drop from the start.
    skip: usize,
    duration: Option<f32>,
    pcm: Vec<f32>,
}

impl OpusFile {
    fn open(input: Input, end: Option<u64>) -> Result<OpusFile> {
        let mut packets = PacketReader::new(input);
        let head = packets.read_packet_expected().map_err(failed)?;
        let decoder = OpusDecoder::new(OPUS_RATE, 1).map_err(failed)?;
        let mut file = OpusFile {
            packets,
            serial: None,
            decoder,
            channels: 1,
            gain: 1.0,
            skip: 0,
            duration: None,
            pcm: Vec::new(),
        };
        file.begin(head.stream_serial(), &head.data)?;
        file.duration = end.map(|e| e.saturating_sub(file.skip as u64) as f32 / OPUS_RATE as f32);
        Ok(file)
    }

    /// Starts a track with this "OpusHead" packet (RFC 7845, 5.1).
    fn begin(&mut self, serial: u32, head: &[u8]) -> Result<()> {
        let &[_, channels, skip0, skip1, _, _, _, _, gain0, gain1, family, ..] = head.get(8..).unwrap_or_default() else {
            return Err(failed("damaged Opus header"));
        };
        if family != 0 || !(1..=2).contains(&channels) {
            return Err(failed("Opus with more than two channels isn't supported"));
        }
        self.serial = Some(serial);
        self.channels = channels.into();
        self.decoder = OpusDecoder::new(OPUS_RATE, self.channels).map_err(failed)?;
        self.skip = u16::from_le_bytes([skip0, skip1]).into();
        self.gain = 10f32.powf(f32::from(i16::from_le_bytes([gain0, gain1])) / (20.0 * 256.0));
        self.pcm = vec![0.0; OPUS_LONGEST * self.channels];
        Ok(())
    }
}

impl Track for OpusFile {
    fn duration(&self) -> Option<f32> {
        self.duration
    }

    fn next(&mut self) -> Result<Option<Block>> {
        let mut mono = Vec::new();
        let Some(packet) = self.packets.read_packet().map_err(failed)? else { return Ok(None) };
        if packet.data.starts_with(b"OpusHead") {
            // several recordings, one after the other
            self.begin(packet.stream_serial(), &packet.data)?;
        } else if self.serial == Some(packet.stream_serial()) && !packet.data.starts_with(b"OpusTags") {
            // A damaged packet: the decoder bridges the hole, as for one lost on the way.
            let samples = self
                .decoder
                .decode_float(&packet.data, &mut self.pcm, false)
                .or_else(|_| self.decoder.decode_float(&[], &mut self.pcm, false))
                .map_err(failed)?;
            let drop = self.skip.min(samples);
            self.skip -= drop;
            mono.extend(
                self.pcm[drop * self.channels..samples * self.channels]
                    .chunks_exact(self.channels)
                    .map(|frame| self.gain * frame.iter().sum::<f32>() / self.channels as f32),
            );
        }
        Ok(Some(Block { rate: OPUS_RATE, mono, at: None }))
    }
}

struct VorbisFile {
    reader: OggStreamReader<Input>,
    duration: Option<f32>,
}

impl VorbisFile {
    fn open(input: Input, end: Option<u64>) -> Result<VorbisFile> {
        let reader = OggStreamReader::new(input).map_err(failed)?;
        let rate = reader.ident_hdr.audio_sample_rate.max(1);
        Ok(VorbisFile { duration: end.map(|e| e as f32 / rate as f32), reader })
    }
}

impl Track for VorbisFile {
    fn duration(&self) -> Option<f32> {
        self.duration
    }

    fn next(&mut self) -> Result<Option<Block>> {
        let Some(pcm) = self.reader.read_dec_packet_itl().map_err(failed)? else { return Ok(None) };
        // read after the packet: a following recording in the same file can have another format
        let head = &self.reader.ident_hdr;
        let channels = usize::from(head.audio_channels.max(1));
        let scale = 1.0 / (32768.0 * channels as f32);
        let mono = pcm.chunks_exact(channels).map(|f| f.iter().map(|&s| f32::from(s)).sum::<f32>() * scale).collect();
        Ok(Some(Block { rate: head.audio_sample_rate.max(1), mono, at: None }))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn leaves_other_files_to_windows() {
        let dir = tempfile::tempdir().unwrap();
        for (name, data) in [("empty.ogg", vec![]), ("short.ogg", b"OggS".to_vec()), ("a.wav", vec![b'R'; 500])] {
            let path = dir.path().join(name);
            std::fs::write(&path, data).unwrap();
            assert!(open(&path).unwrap().is_none(), "{name}");
        }
    }

    #[test]
    fn a_damaged_file_is_an_error() {
        let dir = tempfile::tempdir().unwrap();
        for codec in [&b"OpusHead"[..], b"\x01vorbis\0"] {
            let path = dir.path().join("a.ogg");
            let mut data = b"OggS".to_vec();
            data.resize(FIRST_PACKET, 1);
            data.extend(codec);
            data.resize(3_000, 7);
            std::fs::write(&path, data).unwrap();
            assert!(matches!(open(&path), Err(Error::Decode(_))));
        }
    }
}
