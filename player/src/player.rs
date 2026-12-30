//! What the page can ask of the player, and what it is told ("property", "opening", "loaded" and "ended" events).

use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::Instant;

use tauri::{AppHandle, Emitter, LogicalSize, Manager, State};
use tauri_plugin_dialog::DialogExt;

use crate::files::Recycling;
use crate::mpv::{End, Event, Mpv, Result};
use crate::previews::{self, Previews};
use crate::throttle::Throttle;

/// Offered when choosing a file; mpv finds out by itself what a file really is, so any other can be opened too.
pub const VIDEO: &[&str] = &[
    "3g2", "3gp", "amv", "asf", "avi", "divx", "dv", "evo", "f4v", "flv", "gif", "h264", "h265",
    "hevc", "ivf", "m1v", "m2t", "m2ts", "m2v", "m4v", "mjpeg", "mkv", "mov", "mp4", "mpe", "mpeg",
    "mpg", "mpv", "mts", "mxf", "nut", "ogm", "ogv", "qt", "rm", "rmvb", "ts", "vob", "webm",
    "wmv", "wtv", "y4m",
];
pub const AUDIO: &[&str] = &[
    "aac", "ac3", "aif", "aiff", "alac", "amr", "ape", "au", "caf", "dff", "dsf", "dts", "eac3",
    "flac", "m4a", "m4b", "mka", "mp2", "mp3", "mpc", "oga", "ogg", "opus", "spx", "tak", "thd",
    "tta", "wav", "wma", "wv",
];
pub const PLAYLISTS: &[&str] = &["cue", "m3u", "m3u8", "pls"];
pub const SUBTITLES: &[&str] = &[
    "ass", "idx", "lrc", "mks", "sbv", "smi", "srt", "ssa", "sub", "sup", "ttml", "vtt",
];
/// Addresses that are opened; others could be mpv's own ways into the system.
const SCHEMES: &[&str] = &[
    "http", "https", "rtmp", "rtmps", "rtsp", "rtsps", "rtp", "udp", "srt", "mms", "mmsh", "ftp",
];

/// Told to the page whenever they change.
const PROPERTIES: &[&str] = &[
    "ab-loop-a",
    "ab-loop-b",
    "audio-channels",
    "audio-codec-name",
    "audio-delay",
    "audio-device",
    "audio-device-list",
    "audio-params",
    "audio-pitch-correction",
    "autocreate-playlist",
    "brightness",
    "cache-buffering-state",
    "chapter",
    "chapter-list",
    "container-fps",
    "contrast",
    "current-tracks/sub/id",
    "deband",
    "deinterlace",
    "demuxer-cache-time",
    "duration",
    "eof-reached",
    "file-format",
    "file-size",
    "gamma",
    "hue",
    "hwdec-current",
    "idle-active",
    "keepaspect",
    "loop-file",
    "loop-playlist",
    "media-title",
    "mute",
    "ontop",
    "panscan",
    "path",
    "pause",
    "paused-for-cache",
    "playlist",
    "prefetch-playlist",
    "saturation",
    "screenshot-format",
    "secondary-sid",
    "seekable",
    "sid",
    "speed",
    "sub-align-x",
    "sub-ass-override",
    "sub-bold",
    "sub-border-style",
    "sub-delay",
    "sub-end",
    "sub-font",
    "sub-pos",
    "sub-scale",
    "sub-spacing",
    "sub-speed",
    "sub-start",
    "sub-text",
    "sub-visibility",
    "time-pos",
    "track-list",
    "video-aspect-override",
    "video-bitrate",
    "video-codec",
    "video-crop",
    "video-pan-x",
    "video-pan-y",
    "video-params",
    "video-rotate",
    "video-scale-x",
    "video-scale-y",
    "video-zoom",
    "volume",
];
/// What the page may set. (Not everything: some properties name files to write or programs to run.)
const SETTABLE: &[&str] = &[
    "ab-loop-a",
    "ab-loop-b",
    "aid",
    "audio-channels",
    "audio-delay",
    "audio-device",
    "audio-pitch-correction",
    "autocreate-playlist",
    "brightness",
    "chapter",
    "contrast",
    "deband",
    "deinterlace",
    "gamma",
    "hue",
    "keepaspect",
    "loop-file",
    "loop-playlist",
    "mute",
    "panscan",
    "pause",
    "playlist-pos",
    "prefetch-playlist",
    "resume-playback",
    "saturation",
    "screenshot-format",
    "secondary-sid",
    "shuffle",
    "sid",
    "speed",
    "stop-screensaver",
    "sub-align-x",
    "sub-ass-override",
    "sub-bold",
    "sub-border-style",
    "sub-delay",
    "sub-font",
    "sub-pos",
    "sub-scale",
    "sub-spacing",
    "sub-speed",
    "sub-visibility",
    "time-pos",
    "vid",
    "video-aspect-override",
    "video-crop",
    "video-margin-ratio-bottom",
    "video-margin-ratio-top",
    "video-pan-x",
    "video-pan-y",
    "video-rotate",
    "video-scale-x",
    "video-scale-y",
    "video-zoom",
    "volume",
];
const COMMANDS: &[&str] = &[
    "add",
    "cycle",
    "frame-back-step",
    "frame-step",
    "playlist-clear",
    "playlist-move",
    "playlist-next",
    "playlist-play-index",
    "playlist-prev",
    "playlist-remove",
    "playlist-shuffle",
    "playlist-unshuffle",
    "screenshot",
    "seek",
    "stop",
    "sub-seek",
    "sub-step",
];
/// Meant for one file; the next one starts without them.
const PER_FILE: &str = "ab-loop-a,ab-loop-b,audio-delay,brightness,contrast,gamma,hue,saturation,speed,sub-delay,\
    sub-speed,video-aspect-override,video-crop,video-pan-x,video-pan-y,video-rotate,video-scale-x,video-scale-y,video-zoom";
/// Media keys, also those of headsets and of Windows' own media controls.
const MEDIA_KEYS: &[(&str, &str)] = &[
    ("PLAY", "cycle pause"),
    ("PAUSE", "cycle pause"),
    ("PLAYPAUSE", "cycle pause"),
    ("PLAYONLY", "set pause no"),
    ("PAUSEONLY", "set pause yes"),
    ("FORWARD", "seek 5"),
    ("REWIND", "seek -5"),
    ("STOP", "stop"),
    ("NEXT", "playlist-next"),
    ("PREV", "playlist-prev"),
];
/// These change with every frame; the page needs them less often.
const FREQUENT: [&str; 3] = ["time-pos", "demuxer-cache-time", "video-bitrate"];
/// Shorter files (s) start from the beginning each time.
const WORTH_RESUMING: f64 = 180.0;
/// From here on (%), a film counts as seen.
const FINISHED: f64 = 95.0;
/// Part of the screen a window made for a video may take.
const SCREEN_SHARE: f64 = 0.8;
/// The controls need this much; the same as in tauri.conf.json.
const SMALLEST: (f64, f64) = (520.0, 340.0);

pub struct Player {
    pub mpv: Arc<Mpv>,
}

impl Player {
    /// `surface`: the window to draw on. `resume_dir`: where it is kept how far files were watched.
    pub fn new(surface: &str, resume_dir: &Path, pictures: &Path) -> Result<Player> {
        // Tests must not be heard.
        let silent = cfg!(debug_assertions) && std::env::var_os("TINY_PLAYER_SILENT").is_some();
        let mpv = Mpv::new(&[
            ("ao", if silent { "null" } else { "" }),
            ("wid", surface),
            ("vo", "gpu-next,gpu,direct3d"),
            // hardware decoding where that is as good as decoding by software
            ("hwdec", "auto-safe"),
            ("idle", "yes"),
            ("force-window", "yes"),
            ("background-color", "#101010"),
            ("keep-open", "yes"),
            ("autocreate-playlist", "same"),
            ("volume-max", "200"),
            ("hr-seek", "yes"),
            ("sub-auto", "fuzzy"),
            ("audio-file-auto", "fuzzy"),
            ("osd-level", "0"),
            ("osc", "no"),
            ("input-default-bindings", "no"),
            ("input-vo-keyboard", "no"),
            ("input-cursor", "no"),
            ("input-media-keys", "yes"),
            ("media-controls", "yes"),
            ("reset-on-next-file", PER_FILE),
            ("ytdl", "no"),
            ("load-stats-overlay", "no"),
            ("load-console", "no"),
            ("load-select", "no"),
            ("load-positioning", "no"),
            ("load-commands", "no"),
            ("watch-later-options", "start"),
            ("watch-later-dir", &resume_dir.to_string_lossy()),
            ("screenshot-format", "png"),
            ("screenshot-dir", &pictures.to_string_lossy()),
            ("screenshot-template", "%F %P"),
        ])?;
        PROPERTIES.iter().try_for_each(|name| mpv.observe(name))?;
        MEDIA_KEYS
            .iter()
            .try_for_each(|(key, does)| mpv.command(&["keybind", key, does]))?;
        mpv.tell_of_leaving()?;
        Ok(Player { mpv: Arc::new(mpv) })
    }

    /// Plays the first of these files, folders or addresses, the others after it.
    pub fn open(&self, items: &[String]) -> Result<()> {
        for (i, item) in items.iter().enumerate() {
            if !is_openable(item) {
                return Err(format!(
                    "“{item}” is neither a file on this PC nor an address that can be played."
                ));
            }
            self.mpv
                .command(&["loadfile", item, if i == 0 { "replace" } else { "append" }])?;
        }
        self.mpv.set("pause", "no")
    }
}

/// Keeps how far the current file was watched, before it is left. Not of short ones, nor when it is at its end.
pub fn remember(mpv: &Mpv) {
    if mpv.get("resume-playback").as_deref() == Some("no") {
        return;
    }
    // Not known: it never got as far as playing, and what was kept earlier still holds. So it is, for example, when
    // mpv opens a file a second time, as one of its folder.
    let Some((duration, percent)) = mpv.number("duration").zip(mpv.number("percent-pos")) else {
        return;
    };
    let command = if duration >= WORTH_RESUMING && percent < FINISHED {
        "write-watch-later-config"
    } else {
        "delete-watch-later-config"
    };
    // Best effort: at worst it starts from the beginning.
    let _ = mpv.command(&[command]);
}

/// The moves (from, to) that bring a list into this order, which names the old place of what comes first, second…
/// None if it doesn't name every place once.
fn moves(order: &[usize]) -> Option<Vec<(usize, usize)>> {
    let mut now: Vec<usize> = (0..order.len()).collect();
    let mut all = Vec::new();
    for (to, wanted) in order.iter().enumerate() {
        // what is before `to` is in its place already
        let from = to + now[to..].iter().position(|was| was == wanted)?;
        if from != to {
            now[to..=from].rotate_right(1);
            all.push((from, to));
        }
    }
    Some(all)
}

pub fn scheme(item: &str) -> Option<&str> {
    item.split_once("://").map(|(scheme, _)| scheme)
}

fn is_openable(item: &str) -> bool {
    match scheme(item) {
        Some(s) => SCHEMES.contains(&s.to_ascii_lowercase().as_str()),
        None => Path::new(item).exists(),
    }
}

pub fn has_extension(path: &Path, extensions: &[&str]) -> bool {
    path.extension()
        .is_some_and(|e| extensions.iter().any(|x| e.eq_ignore_ascii_case(x)))
}

/// Tells the page what happens, until the player ends. `on_leaving` is called when a file has ended or
/// another one is about to play.
pub fn report(handle: AppHandle, mpv: Arc<Mpv>, on_leaving: impl Fn()) {
    let mut frequent = FREQUENT.map(|name| (name, Throttle::default()));
    // A page that is gone needs to know nothing.
    let send = |event: &str, payload: serde_json::Value| drop(handle.emit(event, payload));
    let tell = |name: &str, value: Option<String>| {
        send(
            "property",
            serde_json::json!({ "name": name, "value": value }),
        )
    };
    // The file that is being left, if it was played to its end: the last one waits there until something else happens.
    let mut leaving = (None, false);
    mpv.events(|event| {
        let now = Instant::now();
        match event {
            Event::Property(name, value) => {
                match (frequent.iter_mut().find(|(f, _)| *f == name), value) {
                    (Some((_, throttle)), Some(value)) => {
                        if let Some(value) = throttle.offer(value, now) {
                            tell(&name, Some(value));
                        }
                    }
                    (known, value) => {
                        // no value any more: nor is one that was kept worth telling
                        if let Some((_, throttle)) = known {
                            *throttle = Throttle::default();
                        }
                        tell(&name, value);
                    }
                }
            }
            Event::Opening => {
                on_leaving();
                send("opening", serde_json::Value::Null);
            }
            Event::Loaded => send("loaded", serde_json::Value::Null),
            Event::Ended(end) => {
                on_leaving();
                let (path, waited) = std::mem::take(&mut leaving);
                if let Some(path) = path.filter(|_| waited || end == End::Finished)
                    && let Some(recycling) = handle.try_state::<Recycling>()
                {
                    let handle = handle.clone();
                    recycling.played(path, move |e| drop(handle.emit("problem", e)));
                }
                let error = match end {
                    End::Failed(e) => Some(e),
                    End::Finished | End::Stopped => None,
                };
                send("ended", serde_json::json!({ "error": error }));
            }
            Event::Leaving => {
                remember(&mpv);
                let waited = mpv.get("eof-reached").as_deref() == Some("yes");
                leaving = (mpv.get("path"), waited);
            }
            Event::Seeked | Event::Quiet | Event::Shutdown => {}
        }
        for (name, throttle) in &mut frequent {
            if let Some(value) = throttle.due(now) {
                tell(name, Some(value));
            }
        }
        frequent
            .iter()
            .filter_map(|(_, throttle)| throttle.wait(now))
            .min()
    });
}

/// A small picture (JPEG) of what is playing, at about this time; nothing if there can be none.
#[tauri::command(async)]
pub fn preview(
    player: State<Player>,
    previews: State<Previews>,
    time: f64,
) -> Result<tauri::ipc::Response> {
    let path = player.mpv.get("path").filter(|p| previews::is_possible(p));
    let film = player.mpv.get("current-tracks/video/image").as_deref() == Some("no");
    let picture = match path {
        Some(path) if film && time.is_finite() => previews.picture(&path, time)?,
        _ => Vec::new(),
    };
    Ok(tauri::ipc::Response::new(picture))
}

/// All properties as they are now, for a page that was just loaded.
#[tauri::command(async)]
pub fn properties(player: State<Player>) -> Vec<(&'static str, Option<String>)> {
    PROPERTIES
        .iter()
        .map(|name| (*name, player.mpv.get(name)))
        .collect()
}

#[tauri::command(async)]
pub fn set(player: State<Player>, name: String, value: String) -> Result<()> {
    if !SETTABLE.contains(&name.as_str()) {
        return Err(format!("“{name}” can't be set."));
    }
    player.mpv.set(&name, &value)
}

#[tauri::command(async)]
pub fn command(player: State<Player>, args: Vec<String>) -> Result<()> {
    let args: Vec<&str> = args.iter().map(String::as_str).collect();
    let allowed = match args.as_slice() {
        // these two name a property
        ["add" | "cycle", name, ..] => SETTABLE.contains(name),
        [name, ..] => COMMANDS.contains(name),
        [] => false,
    };
    if !allowed {
        return Err(format!("“{}” can't be done.", args.join(" ")));
    }
    player.mpv.command(&args)
}

/// Brings the playlist into this order; see `moves`.
#[tauri::command(async)]
pub fn arrange(player: State<Player>, order: Vec<usize>) -> Result<()> {
    let count = player.mpv.number("playlist-count").unwrap_or(0.0) as usize;
    let moves = moves(&order).filter(|_| order.len() == count);
    let moves = moves.ok_or("The playlist has changed meanwhile. Please try again.")?;
    moves.iter().try_for_each(|(from, to)| {
        let (from, to) = (from.to_string(), to.to_string());
        player.mpv.command(&["playlist-move", &from, &to])
    })
}

/// Opens what was dropped or typed. Subtitles belong to what is playing.
#[tauri::command(async)]
pub fn open(player: State<Player>, items: Vec<String>, add: bool) -> Result<()> {
    let playing = player.mpv.get("idle-active").as_deref() == Some("no");
    let (subtitles, others): (Vec<String>, Vec<String>) = items
        .into_iter()
        .partition(|i| playing && scheme(i).is_none() && has_extension(Path::new(i), SUBTITLES));
    for file in &subtitles {
        player.mpv.command(&["sub-add", file, "select"])?;
    }
    if others.is_empty() {
        return Ok(());
    }
    if !(add && playing) {
        return player.open(&others);
    }
    for item in others.iter().filter(|i| is_openable(i)) {
        player.mpv.command(&["loadfile", item, "append"])?;
    }
    Ok(())
}

pub fn paths(picked: Option<Vec<tauri_plugin_dialog::FilePath>>) -> Vec<String> {
    let files = picked
        .unwrap_or_default()
        .into_iter()
        .filter_map(|f| f.into_path().ok());
    files.map(|p| p.to_string_lossy().into_owned()).collect()
}

#[tauri::command(async)]
pub fn pick_files(handle: AppHandle) -> Vec<String> {
    let media = [VIDEO, AUDIO, PLAYLISTS].concat();
    let dialog = handle.dialog().file().set_title("Open files");
    paths(
        dialog
            .add_filter("Video and audio", &media)
            .add_filter("All files", &["*"])
            .blocking_pick_files(),
    )
}

#[tauri::command(async)]
pub fn pick_folder(handle: AppHandle) -> Vec<String> {
    paths(
        handle
            .dialog()
            .file()
            .set_title("Open a folder")
            .blocking_pick_folder()
            .map(|f| vec![f]),
    )
}

/// Asks for a subtitle or sound file to go with what is playing.
#[tauri::command(async)]
pub fn add_track(handle: AppHandle, player: State<Player>, kind: String) -> Result<()> {
    let (title, name, extensions, command) = match kind.as_str() {
        "sub" => ("Add subtitles", "Subtitles", SUBTITLES, "sub-add"),
        _ => ("Add a sound track", "Audio", AUDIO, "audio-add"),
    };
    let dialog = handle
        .dialog()
        .file()
        .set_title(title)
        .add_filter(name, extensions)
        .add_filter("All files", &["*"]);
    match paths(dialog.blocking_pick_file().map(|f| vec![f])).first() {
        Some(file) => player.mpv.command(&[command, file, "select"]),
        None => Ok(()),
    }
}

/// What the window shows beside the video, in px.
#[derive(serde::Deserialize)]
pub struct Around {
    width: f64,
    height: f64,
}

/// Makes the window as large as the video with what is around it, or as large as fits well on the screen. Leaves a maximized one alone.
#[tauri::command(async)]
pub fn fit_window(handle: AppHandle, width: f64, height: f64, around: Around) -> tauri::Result<()> {
    let Some(window) = handle.get_webview_window("main") else {
        return Ok(());
    };
    if window.is_maximized()? || window.is_fullscreen()? || !(width >= 1.0 && height >= 1.0) {
        return Ok(());
    }
    let Some(monitor) = window.current_monitor()? else {
        return Ok(());
    };
    let scale = monitor.scale_factor();
    let screen = monitor.work_area().size.to_logical::<f64>(scale);
    // a video pixel is a screen pixel
    let (width, height) = (width / scale, height / scale);
    let across = (screen.width * SCREEN_SHARE - around.width) / width;
    let down = (screen.height * SCREEN_SHARE - around.height) / height;
    let shrink = across.min(down).clamp(0.0, 1.0);
    let (width, height) = (
        (width * shrink + around.width).round(),
        (height * shrink + around.height).round(),
    );
    window.set_size(LogicalSize::new(
        width.max(SMALLEST.0),
        height.max(SMALLEST.1),
    ))
}

#[tauri::command(async)]
pub fn fullscreen(handle: AppHandle, on: bool) -> tauri::Result<()> {
    handle
        .get_webview_window("main")
        .map_or(Ok(()), |w| w.set_fullscreen(on))
}

/// Moves the window with the mouse, whose button is held down on the video.
#[tauri::command(async)]
pub fn drag(handle: AppHandle) -> tauri::Result<()> {
    handle
        .get_webview_window("main")
        .map_or(Ok(()), |w| w.start_dragging())
}

/// What the buttons of the title bar do, which is part of the page.
#[derive(serde::Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum WindowButton {
    Minimize,
    Maximize,
    Close,
}

#[tauri::command(async)]
pub fn window_button(handle: AppHandle, button: WindowButton) -> tauri::Result<()> {
    let Some(window) = handle.get_webview_window("main") else {
        return Ok(());
    };
    match button {
        WindowButton::Minimize => window.minimize(),
        WindowButton::Maximize if window.is_maximized()? => window.unmaximize(),
        WindowButton::Maximize => window.maximize(),
        WindowButton::Close => window.close(),
    }
}

#[tauri::command(async)]
pub fn on_top(handle: AppHandle, on: bool) -> tauri::Result<()> {
    handle
        .get_webview_window("main")
        .map_or(Ok(()), |w| w.set_always_on_top(on))
}

#[tauri::command(async)]
pub fn set_title(handle: AppHandle, title: String) -> tauri::Result<()> {
    handle
        .get_webview_window("main")
        .map_or(Ok(()), |w| w.set_title(&title))
}

/// The files named on a command line started in `dir`.
pub fn arguments(args: impl IntoIterator<Item = String>, dir: &Path) -> Vec<String> {
    let absolute = |arg: String| match scheme(&arg) {
        Some(_) => arg,
        None => dir.join(PathBuf::from(arg)).to_string_lossy().into_owned(),
    };
    args.into_iter()
        .skip(1)
        .map(absolute)
        .filter(|a| is_openable(a))
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn opens_files_and_addresses_but_not_mpvs_own_protocols() {
        assert!(is_openable(env!("CARGO_MANIFEST_DIR")));
        assert!(is_openable("https://example.com/a.mp4") && is_openable("RTSP://camera/1"));
        assert!(!is_openable("Z:/not/there.mkv"));
        for item in [
            "memory://x",
            "lavf://x",
            "av://lavfi:testsrc",
            "edl://x",
            "slice://1@x",
            "fd://1",
            "hex://00",
        ] {
            assert!(!is_openable(item), "{item}");
        }
    }

    #[test]
    fn command_lines_name_files_relative_to_their_folder() {
        let dir = tempfile::tempdir().unwrap();
        std::fs::write(dir.path().join("a b.mkv"), "").unwrap();
        let args = ["tiny-player.exe", "a b.mkv", "--gone", "http://x/y.mp4"].map(String::from);
        let file = dir.path().join("a b.mkv").to_string_lossy().into_owned();
        assert_eq!(arguments(args, dir.path()), [file, "http://x/y.mp4".into()]);
    }

    #[test]
    fn a_list_is_brought_into_order() {
        let order = [3, 0, 4, 2, 1];
        let mut list = vec!["a", "b", "c", "d", "e"];
        for (from, to) in moves(&order).unwrap() {
            let entry = list.remove(from);
            list.insert(to, entry);
        }
        assert_eq!(list, ["d", "a", "e", "c", "b"]);
        assert_eq!(moves(&[0, 1, 2]), Some(vec![]));
        assert_eq!(moves(&[0, 0]), None);
        assert_eq!(moves(&[0, 7]), None);
    }

    #[test]
    fn everything_the_page_may_add_to_can_be_set() {
        assert!(PROPERTIES.is_sorted() && SETTABLE.is_sorted() && COMMANDS.is_sorted());
        assert!(
            !SETTABLE.contains(&"af")
                && !COMMANDS.contains(&"run")
                && !COMMANDS.contains(&"loadfile")
        );
        assert!(FREQUENT.iter().all(|f| PROPERTIES.contains(f)));
    }
}
