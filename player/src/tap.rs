//! The sound of a file for the recognizer: a second mpv decodes it, faster than it plays, into a pipe. So whatever
//! plays can also be recognized.

use std::fs::{File, OpenOptions};
use std::io::Read;
use std::os::windows::io::{AsRawHandle, FromRawHandle};
use std::sync::atomic::{AtomicU32, Ordering};
use std::sync::{Arc, Mutex, Weak};
use std::thread::JoinHandle;

use speech::error::{Error, Result, lock};
use speech::resample::RATE;
use windows::Win32::Foundation::{ERROR_NO_DATA, ERROR_PIPE_CONNECTED, HANDLE};
use windows::Win32::Storage::FileSystem::{FILE_FLAG_FIRST_PIPE_INSTANCE, PIPE_ACCESS_INBOUND};
use windows::Win32::System::Pipes::{
    ConnectNamedPipe, CreateNamedPipeW, PIPE_READMODE_BYTE, PIPE_REJECT_REMOTE_CLIENTS,
    PIPE_TYPE_BYTE, PIPE_WAIT,
};
use windows::core::HSTRING;

use crate::mpv::{End, Event, Mpv};

/// Samples in a block: a quarter of a second.
const BLOCK: usize = RATE as usize / 4;
const PIPE_BUFFER: u32 = 1 << 18;

pub struct Tap {
    /// First, so that it closes first: mpv may be waiting to write.
    pipe: Option<File>,
    /// The watcher has the only strong one: mpv closes the pipe when that is dropped.
    mpv: Weak<Mpv>,
    watcher: Option<JoinHandle<()>>,
    failure: Arc<Mutex<Option<String>>>,
}

fn decode(e: impl ToString) -> Error {
    Error::Decode(e.to_string())
}

impl Tap {
    /// The sound of audio track `aid` of `path` (a file or an address) from `start` seconds on. Meanwhile,
    /// `decoder` is the mpv at work: telling it to quit ends any wait, here and in `read`.
    pub fn open(path: &str, aid: &str, start: f32, decoder: &Mutex<Weak<Mpv>>) -> Result<Tap> {
        static COUNT: AtomicU32 = AtomicU32::new(0);
        let number = COUNT.fetch_add(1, Ordering::Relaxed);
        let name = format!(r"\\.\pipe\tiny-player-{}-{number}", std::process::id());
        let pipe = listen(&name)?;
        let mpv = Mpv::new(&[
            // waits for the file, and quits after it
            ("idle", "once"),
            ("vid", "no"),
            ("sid", "no"),
            ("aid", aid),
            ("audio-display", "no"),
            ("sub-auto", "no"),
            ("autocreate-playlist", "no"),
            ("resume-playback", "no"),
            ("start", &start.to_string()),
            ("hr-seek", "yes"),
            ("ao", "pcm"),
            ("ao-pcm-file", &name),
            ("ao-pcm-waveheader", "no"),
            ("media-controls", "no"),
            ("ytdl", "no"),
            ("osc", "no"),
            ("load-scripts", "no"),
            ("load-stats-overlay", "no"),
            ("load-console", "no"),
            ("load-select", "no"),
            ("load-positioning", "no"),
            ("load-commands", "no"),
            ("audio-format", "float"),
            ("audio-samplerate", &RATE.to_string()),
            ("audio-channels", "mono"),
        ])
        .map_err(decode)?;
        mpv.command(&["loadfile", path]).map_err(decode)?;
        let mpv = Arc::new(mpv);
        let weak = Arc::downgrade(&mpv);
        *lock(decoder) = weak.clone();
        let failure = Arc::new(Mutex::default());
        let watcher = std::thread::spawn({
            let failure = failure.clone();
            move || {
                mpv.events(|event| {
                    if let Event::Ended(End::Failed(e)) = event {
                        *lock(&failure) = Some(e);
                    }
                    None
                });
                drop(mpv);
                // If mpv never got as far as opening the pipe, this ends the wait for it.
                let _ = OpenOptions::new().write(true).open(&name);
            }
        });
        let mut tap = Tap {
            pipe: Some(pipe),
            mpv: weak,
            watcher: Some(watcher),
            failure,
        };
        tap.connect()?;
        Ok(tap)
    }

    fn connect(&mut self) -> Result<()> {
        let Some(pipe) = &self.pipe else {
            return Ok(());
        };
        // SAFETY: the handle is that of an open pipe.
        match unsafe { ConnectNamedPipe(HANDLE(pipe.as_raw_handle()), None) } {
            // Connected already, or even done already: what was written can still be read.
            Err(e)
                if [ERROR_PIPE_CONNECTED, ERROR_NO_DATA]
                    .iter()
                    .all(|ok| e.code() != ok.to_hresult()) =>
            {
                Err(decode(e.message()))
            }
            _ => Ok(()),
        }
    }

    /// The next block of 16 kHz mono audio; None at the end.
    pub fn read(&mut self) -> Result<Option<Vec<f32>>> {
        let Some(pipe) = &mut self.pipe else {
            return Ok(None);
        };
        let mut bytes = Vec::with_capacity(BLOCK * 4);
        // The end of a pipe is an error on Windows; what came before it still counts.
        let _ = pipe.take(BLOCK as u64 * 4).read_to_end(&mut bytes);
        if bytes.len() >= 4 {
            return Ok(Some(
                bytes
                    .chunks_exact(4)
                    .map(|b| f32::from_le_bytes([b[0], b[1], b[2], b[3]]))
                    .collect(),
            ));
        }
        self.pipe = None;
        // it knows by now why there is no more
        if let Some(watcher) = self.watcher.take() {
            let _ = watcher.join();
        }
        lock(&self.failure)
            .take()
            .map_or(Ok(None), |e| Err(decode(e)))
    }
}

impl Drop for Tap {
    fn drop(&mut self) {
        self.pipe = None;
        if let Some(mpv) = self.mpv.upgrade() {
            let _ = mpv.command(&["quit"]);
        }
        if let Some(watcher) = self.watcher.take() {
            let _ = watcher.join();
        }
    }
}

fn listen(name: &str) -> Result<File> {
    // SAFETY: plain values; the result is checked and then owned by the File.
    unsafe {
        let pipe = CreateNamedPipeW(
            &HSTRING::from(name),
            PIPE_ACCESS_INBOUND | FILE_FLAG_FIRST_PIPE_INSTANCE,
            PIPE_TYPE_BYTE | PIPE_READMODE_BYTE | PIPE_WAIT | PIPE_REJECT_REMOTE_CLIENTS,
            1,
            0,
            PIPE_BUFFER,
            0,
            None,
        );
        if pipe.is_invalid() {
            return Err(decode(windows::core::Error::from_win32().message()));
        }
        Ok(File::from_raw_handle(pipe.0))
    }
}
