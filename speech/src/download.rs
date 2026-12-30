//! Fetching a packed file (gzip) of a known size and hash, over a connection that may be slow or break.

use std::ffi::OsString;
use std::fs::{self, File, OpenOptions};
use std::io::{BufReader, BufWriter, Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Duration;

use flate2::read::GzDecoder;
use sha1::{Digest, Sha1};
use ureq::tls::{RootCerts, TlsConfig, TlsProvider};

use crate::error::{Error, Result, io};

/// Downloads go in ranges, each with its own deadline, so a stalled connection is noticed and retried without
/// limiting how long a slow one may take overall.
const RANGE: u64 = 2 << 20;
const RANGE_TIMEOUT: Duration = Duration::from_secs(90);
const CONNECT_TIMEOUT: Duration = Duration::from_secs(15);
/// Failed ranges in a row before giving up.
const ATTEMPTS: u32 = 3;
const RETRY_PAUSE: Duration = Duration::from_secs(1);

pub struct Download<'a> {
    pub url: &'a str,
    /// Size of what is downloaded, which is packed.
    pub bytes: u64,
    /// Its git blob hash.
    pub blob: &'a str,
}

/// "a/b.tzf", ".tmp" → "a/b.tzf.tmp"
fn beside(path: &Path, ending: &str) -> PathBuf {
    let mut name = OsString::from(path);
    name.push(ending);
    name.into()
}

impl Download<'_> {
    /// Downloads, checks and unpacks it to `to`, which only comes to be when all is well. A part left by an earlier
    /// try is continued. `progress` gets the bytes there so far.
    pub fn run(&self, to: &Path, cancel: &AtomicBool, mut progress: impl FnMut(u64)) -> Result<()> {
        if let Some(dir) = to.parent() {
            fs::create_dir_all(dir).map_err(io("Couldn't create the models folder"))?;
        }
        let part = beside(to, ".gz.part");
        self.fetch(&part, cancel, &mut progress)?;

        if blob_hash(&part)? != self.blob {
            fs::remove_file(&part).map_err(io("Couldn't remove a damaged download"))?;
            return Err(Error::Corrupt);
        }
        let unpacked = beside(to, ".tmp");
        unpack(&part, &unpacked).map_err(io("Couldn't unpack the language model"))?;
        fs::rename(&unpacked, to).map_err(io("Couldn't store the language model"))?;
        fs::remove_file(&part).map_err(io("Couldn't clean up after the download"))
    }

    fn fetch(&self, part: &Path, cancel: &AtomicBool, progress: &mut impl FnMut(u64)) -> Result<()> {
        let agent: ureq::Agent = ureq::Agent::config_builder()
            .timeout_connect(Some(CONNECT_TIMEOUT))
            .timeout_global(Some(RANGE_TIMEOUT))
            .tls_config(TlsConfig::builder().provider(TlsProvider::NativeTls).root_certs(RootCerts::PlatformVerifier).build())
            .build()
            .into();
        let failed = io("Couldn't write the download");
        if fs::metadata(part).is_ok_and(|m| m.len() > self.bytes) {
            fs::remove_file(part).map_err(&failed)?; // left by a version of the app with another version of the model
        }
        let mut file = OpenOptions::new().create(true).append(true).open(part).map_err(&failed)?;
        let mut have = file.metadata().map_err(&failed)?.len();
        let mut failures = 0;
        while have < self.bytes {
            progress(have);
            let before = have;
            let end = (have + RANGE).min(self.bytes);
            match fetch_range(&agent, self.url, have..end, &mut file, cancel, |n| {
                have += n;
                progress(have);
            }) {
                Ok(()) => failures = 0,
                Err(Error::Network(why)) => {
                    failures = if have > before { 1 } else { failures + 1 };
                    if failures >= ATTEMPTS {
                        return Err(Error::Network(why));
                    }
                    std::thread::sleep(RETRY_PAUSE);
                }
                Err(e) => return Err(e),
            }
        }
        progress(have);
        Ok(())
    }
}

/// Appends bytes `range` of `url` to `file`; `got` hears of every piece written.
fn fetch_range(
    agent: &ureq::Agent,
    url: &str,
    range: std::ops::Range<u64>,
    file: &mut File,
    cancel: &AtomicBool,
    mut got: impl FnMut(u64),
) -> Result<()> {
    let network = |e: &dyn std::fmt::Display| Error::Network(e.to_string());
    let header = format!("bytes={}-{}", range.start, range.end - 1);
    let mut response = agent.get(url).header("Range", header).call().map_err(|e| network(&e))?;
    if response.status() != 206 {
        return Err(Error::Network(format!("unexpected answer {}", response.status())));
    }
    let mut left = range.end - range.start;
    let mut body = response.body_mut().as_reader().take(left);
    let mut buf = vec![0; 64 << 10];
    while left > 0 {
        if cancel.load(Ordering::Relaxed) {
            return Err(Error::Cancelled);
        }
        let n = body.read(&mut buf).map_err(|e| network(&e))?;
        if n == 0 {
            return Err(Error::Network("the connection was closed".into()));
        }
        file.write_all(&buf[..n]).map_err(io("Couldn't write the download"))?;
        left -= n as u64;
        got(n as u64);
    }
    Ok(())
}

/// The hash git gives a file with these contents.
fn blob_hash(path: &Path) -> Result<String> {
    let failed = io("Couldn't check the download");
    let mut file = File::open(path).map_err(&failed)?;
    let mut hash = Sha1::new();
    hash.update(format!("blob {}\0", file.metadata().map_err(&failed)?.len()));
    std::io::copy(&mut file, &mut hash).map_err(&failed)?;
    Ok(hash.finalize().iter().map(|b| format!("{b:02x}")).collect())
}

fn unpack(from: &Path, to: &Path) -> std::io::Result<()> {
    let mut out = BufWriter::new(File::create(to)?);
    std::io::copy(&mut GzDecoder::new(BufReader::new(File::open(from)?)), &mut out)?;
    out.into_inner()?.sync_all()
}
