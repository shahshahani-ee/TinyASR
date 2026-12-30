//! Language models on disk: which are there, fetching and removing them.

use std::fs;
use std::path::PathBuf;
use std::sync::atomic::AtomicBool;

use crate::catalog::{CATALOG, Model};
use crate::download::Download;
use crate::error::{Result, io};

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
    pub fn download(&self, model: &Model, cancel: &AtomicBool, progress: impl FnMut(u64)) -> Result<()> {
        let url = format!("{}/{}.tzf.gz", self.base_url, model.id);
        Download { url: &url, bytes: model.bytes, blob: &model.blob }.run(&self.path(&model.id), cancel, progress)
    }
}

#[cfg(test)]
mod tests {
    use std::io::{BufRead, BufReader, Write};
    use std::net::TcpListener;
    use std::sync::Arc;
    use std::sync::atomic::Ordering;

    use sha1::{Digest, Sha1};

    use super::*;
    use crate::error::Error;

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
