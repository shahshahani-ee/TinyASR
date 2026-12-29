//! Failures, worded for the person using the app.

use std::sync::{Mutex, MutexGuard, PoisonError};

#[derive(Debug, thiserror::Error)]
pub enum Error {
    #[error("Cancelled")]
    Cancelled,
    #[error("This language isn't downloaded yet.")]
    NotInstalled,
    #[error("There is no language model called “{0}”.")]
    UnknownModel(String),
    #[error("Something is already being transcribed. Stop it first.")]
    Busy,
    #[error("The last download is still being cancelled. Try again in a moment.")]
    Cancelling,
    #[error("The language model couldn't be loaded ({0}). Remove it and download it again.")]
    BadModel(String),
    #[error("The download was damaged on the way. Try again.")]
    Corrupt,
    #[error("Download failed: {0}. What has arrived so far is kept, so trying again continues from there.")]
    Network(String),
    #[error("Windows can't read the audio in this file ({0}).")]
    Decode(String),
    #[error("That audio device isn't connected any more.")]
    NoDevice,
    #[error(
        "Couldn't listen to the audio device ({0}). Check that apps may use the microphone in \
         Windows Settings › Privacy & security › Microphone."
    )]
    Capture(String),
    #[error("The floating window couldn't be opened ({0}).")]
    Window(String),
    #[error("{0}")]
    Recognizer(String),
    #[error("{what}: {source}")]
    Io { what: &'static str, source: std::io::Error },
}

pub type Result<T> = std::result::Result<T, Error>;

/// `io_result.map_err(io("Couldn't save the file"))`
pub fn io(what: &'static str) -> impl Fn(std::io::Error) -> Error {
    move |source| Error::Io { what, source }
}

impl serde::Serialize for Error {
    fn serialize<S: serde::Serializer>(&self, s: S) -> std::result::Result<S::Ok, S::Error> {
        s.collect_str(self)
    }
}

/// Locks also after another thread panicked: every value guarded this way is replaced whole, never left half-changed.
pub fn lock<T>(m: &Mutex<T>) -> MutexGuard<'_, T> {
    m.lock().unwrap_or_else(PoisonError::into_inner)
}
