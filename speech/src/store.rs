//! Language models on disk: downloading, checking and removing them.

use std::fs::{self, File, OpenOptions};
use std::io::{BufReader, BufWriter, Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Duration;

use flate2::read::GzDecoder;
use sha1::{Digest, Sha1};
use ureq::tls::{RootCerts, TlsConfig, TlsProvider};

use crate::catalog::{CATALOG, Model};
use crate::error::{Error, Result, io};

/// Downloads go in ranges, each with its own deadline, so a stalled connection is noticed and retried without
/// limiting how long a slow one may take overall.
const RANGE: u64 = 2 << 20;
const RANGE_TIMEOUT: Duration = Duration::from_secs(90);
const CONNECT_TIMEOUT: Duration = Duration::from_secs(15);
/// Failed ranges in a row before giving up.
const ATTEMPTS: u32 = 3;
const RETRY_PAUSE: Duration = Duration::from_secs(1);

pub struct Store {
    dir: PathBuf,
    base_url: String,
}

impl Store {
    pub fn new(data_dir: PathBuf) -> Store {
        let base_url = format!("https://raw.githubusercontent.com/dkaraush/tinyasr/{}/models", CATALOG.commit);
        Store::with_base_url(data_dir, base_url)
    }

    pub fn with_base_url(data_dir: PathBuf, base_url: String) -> Store {
        Store { dir: data_dir.join("models"), base_url }
    }

    pub fn path(&self, id: &str) -> PathBuf {
        self.dir.join(format!("{id}.tzf"))
    }

    /// A model gets its final name only once complete, so being there is being usable.
    pub fn installed(&self, id: &str) -> bool {
        self.path(id).is_file()
    }

    pub fn remove(&self, id: &str) -> Result<()> {
        match fs::remove_file(self.path(id)) {
            Err(e) if e.kind() != std::io::ErrorKind::NotFound => Err(io("Couldn't remove the language")(e)),
            _ => Ok(()),
        }
    }

    /// Downloads, checks and unpacks `model`. A part left by an earlier try is continued.
    /// `progress` gets the bytes there so far.
    pub fn download(&self, model: &Model, cancel: &AtomicBool, mut progress: impl FnMut(u64)) -> Result<()> {
        fs::create_dir_all(&self.dir).map_err(io("Couldn't create the models folder"))?;
        let part = self.dir.join(format!("{}.tzf.gz.part", model.id));
        self.fetch(model, &part, cancel, &mut progress)?;

        if blob_hash(&part)? != model.blob {
            fs::remove_file(&part).map_err(io("Couldn't remove a damaged download"))?;
            return Err(Error::Corrupt);
        }
        let unpacked = self.dir.join(format!("{}.tzf.tmp", model.id));
        unpack(&part, &unpacked).map_err(io("Couldn't unpack the language model"))?;
        fs::rename(&unpacked, self.path(&model.id)).map_err(io("Couldn't store the language model"))?;
        fs::remove_file(&part).map_err(io("Couldn't clean up after the download"))
    }

    fn fetch(&self, model: &Model, part: &Path, cancel: &AtomicBool, progress: &mut impl FnMut(u64)) -> Result<()> {
        let url = format!("{}/{}.tzf.gz", self.base_url, model.id);
        let agent: ureq::Agent = ureq::Agent::config_builder()
            .timeout_connect(Some(CONNECT_TIMEOUT))
            .timeout_global(Some(RANGE_TIMEOUT))
            .tls_config(TlsConfig::builder().provider(TlsProvider::NativeTls).root_certs(RootCerts::PlatformVerifier).build())
            .build()
            .into();
        let failed = io("Couldn't write the download");
        if fs::metadata(part).is_ok_and(|m| m.len() > model.bytes) {
            fs::remove_file(part).map_err(&failed)?; // left by a version of the app with another version of the model
        }
        let mut file = OpenOptions::new().create(true).append(true).open(part).map_err(&failed)?;
        let mut have = file.metadata().map_err(&failed)?.len();
        let mut failures = 0;
        while have < model.bytes {
            progress(have);
            let before = have;
            let end = (have + RANGE).min(model.bytes);
            match fetch_range(&agent, &url, have..end, &mut file, cancel, |n| {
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

#[cfg(test)]
mod tests {
    use std::io::{BufRead, Write};
    use std::net::TcpListener;
    use std::sync::Arc;

    use super::*;

    fn gz(data: &[u8]) -> Vec<u8> {
        let mut e = flate2::write::GzEncoder::new(Vec::new(), flate2::Compression::none());
        e.write_all(data).unwrap();
        e.finish().unwrap()
    }

    fn model_of(body: &[u8]) -> Model {
        let mut hash = Sha1::new();
        hash.update(format!("blob {}\0", body.len()));
        hash.update(body);
        let blob = hash.finalize().iter().map(|b| format!("{b:02x}")).collect();
        Model { id: "xx".into(), bytes: body.len() as u64, blob, langs: Vec::new() }
    }

    /// Serves `body` by range; drops every connection numbered in `cut` half way. Returns the URL and requested starts.
    fn serve(body: Vec<u8>, cut: &'static [usize]) -> (String, Arc<std::sync::Mutex<Vec<usize>>>) {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let url = format!("http://{}", listener.local_addr().unwrap());
        let starts = Arc::new(std::sync::Mutex::new(Vec::new()));
        let log = starts.clone();
        std::thread::spawn(move || {
            for (k, conn) in listener.incoming().enumerate() {
                let mut conn = conn.unwrap();
                let mut range = (0, 0);
                for line in BufReader::new(conn.try_clone().unwrap()).lines() {
                    let line = line.unwrap().to_lowercase();
                    if let Some(r) = line.strip_prefix("range: bytes=") {
                        let (a, b) = r.split_once('-').unwrap();
                        range = (a.parse().unwrap(), b.parse::<usize>().unwrap() + 1);
                    }
                    if line.is_empty() {
                        break;
                    }
                }
                log.lock().unwrap().push(range.0);
                let data = &body[range.0..range.1];
                let sent = if cut.contains(&k) { data.len() / 2 } else { data.len() };
                let head = format!("HTTP/1.1 206 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", data.len());
                // The client may hang up first (cancelling).
                let _ = conn.write_all(head.as_bytes()).and_then(|()| conn.write_all(&data[..sent]));
            }
        });
        (url, starts)
    }

    fn noise(n: usize) -> Vec<u8> {
        (0..n as u32).map(|i| (i.wrapping_mul(2_654_435_761) >> 13) as u8).collect()
    }

    #[test]
    fn downloads_in_ranges_and_survives_a_dropped_connection() {
        let data = noise(5 << 20);
        let body = gz(&data);
        let (url, starts) = serve(body.clone(), &[1]);
        let dir = tempfile::tempdir().unwrap();
        let store = Store::with_base_url(dir.path().into(), url);
        let mut seen = Vec::new();
        store.download(&model_of(&body), &AtomicBool::new(false), |n| seen.push(n)).unwrap();
        assert!(store.installed("xx"));
        assert_eq!(fs::read(store.path("xx")).unwrap(), data);
        assert!(seen.is_sorted() && *seen.last().unwrap() == body.len() as u64);
        assert!(starts.lock().unwrap().len() >= 4);
        assert_eq!(fs::read_dir(dir.path().join("models")).unwrap().count(), 1, "nothing left behind");
    }

    #[test]
    fn continues_an_earlier_download() {
        let body = gz(&noise(100_000));
        let (url, starts) = serve(body.clone(), &[]);
        let dir = tempfile::tempdir().unwrap();
        fs::create_dir_all(dir.path().join("models")).unwrap();
        fs::write(dir.path().join("models/xx.tzf.gz.part"), &body[..40_000]).unwrap();
        let store = Store::with_base_url(dir.path().into(), url);
        store.download(&model_of(&body), &AtomicBool::new(false), |_| ()).unwrap();
        assert_eq!(*starts.lock().unwrap(), [40_000]);
        assert!(store.installed("xx"));
    }

    #[test]
    fn starts_over_when_the_earlier_part_is_too_long() {
        let body = gz(&noise(10_000));
        let (url, starts) = serve(body.clone(), &[]);
        let dir = tempfile::tempdir().unwrap();
        fs::create_dir_all(dir.path().join("models")).unwrap();
        fs::write(dir.path().join("models/xx.tzf.gz.part"), vec![0; 20_000]).unwrap();
        let store = Store::with_base_url(dir.path().into(), url);
        store.download(&model_of(&body), &AtomicBool::new(false), |_| ()).unwrap();
        assert_eq!(*starts.lock().unwrap(), [0]);
        assert!(store.installed("xx"));
    }

    #[test]
    fn rejects_and_discards_damaged_data() {
        let body = gz(&noise(50_000));
        let model = model_of(&body);
        let mut bad = body.clone();
        bad[30_000] ^= 1;
        let (url, _) = serve(bad, &[]);
        let dir = tempfile::tempdir().unwrap();
        let store = Store::with_base_url(dir.path().into(), url);
        assert!(matches!(store.download(&model, &AtomicBool::new(false), |_| ()), Err(Error::Corrupt)));
        assert!(!store.installed("xx"));
        assert_eq!(fs::read_dir(dir.path().join("models")).unwrap().count(), 0);
    }

    #[test]
    fn cancelling_keeps_what_arrived() {
        let body = gz(&noise(3 << 20));
        let (url, _) = serve(body.clone(), &[]);
        let dir = tempfile::tempdir().unwrap();
        let store = Store::with_base_url(dir.path().into(), url);
        let cancel = AtomicBool::new(false);
        let r = store.download(&model_of(&body), &cancel, |n| cancel.store(n > 1 << 20, Ordering::Relaxed));
        assert!(matches!(r, Err(Error::Cancelled)));
        assert!(!store.installed("xx"));
        assert!(fs::metadata(dir.path().join("models/xx.tzf.gz.part")).unwrap().len() > 1 << 20);
    }

    #[test]
    fn removing_what_is_not_there_is_fine() {
        let dir = tempfile::tempdir().unwrap();
        let store = Store::new(dir.path().into());
        store.remove("en-ru-uk").unwrap();
        fs::create_dir_all(dir.path().join("models")).unwrap();
        fs::write(store.path("en-ru-uk"), b"x").unwrap();
        store.remove("en-ru-uk").unwrap();
        assert!(!store.installed("en-ru-uk"));
    }
}
