//! Everything Windows itself can play (Media Foundation).

use std::path::Path;

use windows::Win32::Media::MediaFoundation::{
    IMFMediaBuffer, IMFSourceReader, MF_MT_AUDIO_NUM_CHANNELS, MF_MT_AUDIO_SAMPLES_PER_SECOND, MF_MT_MAJOR_TYPE,
    MF_MT_SUBTYPE, MF_PD_DURATION, MF_SOURCE_READER_ALL_STREAMS, MF_SOURCE_READER_FIRST_AUDIO_STREAM,
    MF_SOURCE_READER_MEDIASOURCE, MF_SOURCE_READERF_CURRENTMEDIATYPECHANGED, MF_SOURCE_READERF_ENDOFSTREAM,
    MF_VERSION, MFAudioFormat_Float, MFCreateMediaType, MFCreateSourceReaderFromURL, MFMediaType_Audio, MFSTARTUP_LITE,
    MFShutdown, MFStartup,
};
use windows::Win32::System::Com::{COINIT_MULTITHREADED, CoInitializeEx, CoUninitialize};
use windows::core::HSTRING;

use super::{Block, Track};
use crate::error::{Error, Result};

const AUDIO: u32 = MF_SOURCE_READER_FIRST_AUDIO_STREAM.0 as u32;
/// Media Foundation's unit of time: 100 ns.
const TICKS_PER_SECOND: f64 = 1e7;
/// Media Foundation, started for the thread that holds this.
struct Platform {
    com: bool,
}

impl Platform {
    fn start() -> windows::core::Result<Platform> {
        // SAFETY: plain calls. COM may already be set up differently on this thread; Media Foundation works with
        // either, and then it isn't ours to undo.
        unsafe {
            let platform = Platform { com: CoInitializeEx(None, COINIT_MULTITHREADED).is_ok() };
            if let Err(e) = MFStartup(MF_VERSION, MFSTARTUP_LITE) {
                if platform.com {
                    CoUninitialize();
                }
                std::mem::forget(platform);
                return Err(e);
            }
            Ok(platform)
        }
    }
}

impl Drop for Platform {
    fn drop(&mut self) {
        // SAFETY: undoes exactly what `start` did, on the same thread (`WindowsFile` is not `Send`). Nothing can be
        // done about a failure to shut down.
        unsafe {
            let _ = MFShutdown();
            if self.com {
                CoUninitialize();
            }
        }
    }
}

pub struct WindowsFile {
    // before `_platform`: must be released while Media Foundation is still running
    reader: IMFSourceReader,
    channels: usize,
    rate: u32,
    duration: Option<f32>,
    ended: bool,
    _platform: Platform,
}

fn failed(e: windows::core::Error) -> Error {
    let message = e.message();
    Error::Decode(if message.is_empty() { format!("error {:#010x}", e.code().0) } else { message })
}

impl WindowsFile {
    pub fn open(path: &Path) -> Result<WindowsFile> {
        let platform = Platform::start().map_err(failed)?;
        // SAFETY: COM calls on objects created here, with arguments that outlive them.
        let reader = unsafe {
            let reader = MFCreateSourceReaderFromURL(&HSTRING::from(path.as_os_str()), None).map_err(failed)?;
            let select = || -> windows::core::Result<()> {
                reader.SetStreamSelection(MF_SOURCE_READER_ALL_STREAMS.0 as u32, false)?;
                reader.SetStreamSelection(AUDIO, true)?;
                let float = MFCreateMediaType()?;
                float.SetGUID(&MF_MT_MAJOR_TYPE, &MFMediaType_Audio)?;
                float.SetGUID(&MF_MT_SUBTYPE, &MFAudioFormat_Float)?;
                reader.SetCurrentMediaType(AUDIO, None, &float)
            };
            select().map_err(failed)?;
            reader
        };
        let (rate, channels) = format(&reader).map_err(failed)?;
        // SAFETY: as above. Some files don't say how long they are.
        let duration = unsafe {
            reader.GetPresentationAttribute(MF_SOURCE_READER_MEDIASOURCE.0 as u32, &MF_PD_DURATION).ok()
        };
        let duration = duration
            .and_then(|v| u64::try_from(&v).ok())
            .filter(|&t| t > 0)
            .map(|t| (t as f64 / TICKS_PER_SECOND) as f32);
        Ok(WindowsFile { reader, channels, rate, duration, ended: false, _platform: platform })
    }
}

impl Track for WindowsFile {
    fn duration(&self) -> Option<f32> {
        self.duration
    }

    fn next(&mut self) -> Result<Option<Block>> {
        if self.ended {
            return Ok(None);
        }
        let mut flags = 0;
        let mut time = 0;
        let mut sample = None;
        // SAFETY: the pointers are to locals that outlive the call.
        unsafe { self.reader.ReadSample(AUDIO, 0, None, Some(&mut flags), Some(&mut time), Some(&mut sample)) }
            .map_err(failed)?;
        if flags & MF_SOURCE_READERF_CURRENTMEDIATYPECHANGED.0 as u32 != 0 {
            (self.rate, self.channels) = format(&self.reader).map_err(failed)?;
        }
        self.ended = flags & MF_SOURCE_READERF_ENDOFSTREAM.0 as u32 != 0;
        let Some(sample) = sample else {
            return Ok(Some(Block { rate: self.rate, mono: Vec::new(), at: None }));
        };
        // SAFETY: a COM call on the sample just received.
        let buffer = unsafe { sample.ConvertToContiguousBuffer() }.map_err(failed)?;
        let mono = mono(&buffer, self.channels).map_err(failed)?;
        Ok(Some(Block { rate: self.rate, mono, at: Some(time as f64 / TICKS_PER_SECOND) }))
    }
}

/// Sample rate and channels of what the reader gives.
fn format(reader: &IMFSourceReader) -> windows::core::Result<(u32, usize)> {
    // SAFETY: COM calls on a live object.
    unsafe {
        let kind = reader.GetCurrentMediaType(AUDIO)?;
        let channels = kind.GetUINT32(&MF_MT_AUDIO_NUM_CHANNELS)?.max(1);
        Ok((kind.GetUINT32(&MF_MT_AUDIO_SAMPLES_PER_SECOND)?.max(1), channels as usize))
    }
}

fn mono(buffer: &IMFMediaBuffer, channels: usize) -> windows::core::Result<Vec<f32>> {
    let mut data = std::ptr::null_mut();
    let mut bytes = 0;
    // SAFETY: between Lock and Unlock `data` points to `bytes` readable bytes. They are read as bytes, so alignment
    // doesn't matter.
    unsafe {
        buffer.Lock(&mut data, None, Some(&mut bytes))?;
        let raw = if data.is_null() { &[][..] } else { std::slice::from_raw_parts(data, bytes as usize) };
        let out = raw
            .chunks_exact(4 * channels)
            .map(|frame| {
                let sum: f32 = frame.chunks_exact(4).map(|b| f32::from_le_bytes([b[0], b[1], b[2], b[3]])).sum();
                sum / channels as f32
            })
            .collect();
        buffer.Unlock()?;
        Ok(out)
    }
}
