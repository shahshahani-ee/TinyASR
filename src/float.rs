//! The floating window: the newest lines, on top of whatever else is on the screen.

use std::fs;
use std::path::PathBuf;
use std::sync::Mutex;

use serde::{Deserialize, Serialize};
use tauri::{
    AppHandle, Emitter, Manager, Monitor, PhysicalPosition, PhysicalSize, WebviewUrl, WebviewWindow,
    WebviewWindowBuilder, Window, WindowEvent,
};

use speech::error::{Error, Result, lock};

pub const LABEL: &str = "float";
const MAIN: &str = "main";
/// Tells the main window whether the floating one is there.
const EVENT: &str = "float";
/// Logical pixels.
const SIZE: (f64, f64) = (720.0, 168.0);
const MIN_SIZE: (f64, f64) = (340.0, 110.0);
/// From the bottom of the screen, when it was never moved.
const MARGIN: f64 = 48.0;
/// At least this much of it (physical pixels, both ways) must be on a screen, to be able to grab it.
const GRIP: i32 = 80;

/// Where it was last, in physical pixels.
#[derive(Clone, Copy, Debug, Deserialize, PartialEq, Serialize)]
struct Place {
    x: i32,
    y: i32,
    width: u32,
    height: u32,
}

impl Place {
    /// Whether it can be seen on a screen at `position` of `size`; screens come and go.
    fn is_on(&self, position: PhysicalPosition<i32>, size: PhysicalSize<u32>) -> bool {
        let shared = |a: i32, a_len: u32, b: i32, b_len: u32| {
            let end = |start: i32, len: u32| start.saturating_add_unsigned(len);
            end(a, a_len).min(end(b, b_len)).saturating_sub(a.max(b))
        };
        shared(self.x, self.width, position.x, size.width) >= GRIP
            && shared(self.y, self.height, position.y, size.height) >= GRIP
    }
}

pub struct Float {
    /// Remembers the place between runs.
    file: PathBuf,
    /// One change at a time.
    changing: Mutex<()>,
}

impl Float {
    pub fn new(data_dir: &std::path::Path) -> Float {
        Float { file: data_dir.join("float.json"), changing: Mutex::default() }
    }

    fn place(&self) -> Option<Place> {
        serde_json::from_slice(&fs::read(&self.file).ok()?).ok()
    }

    /// Best effort: without it the window opens at its usual place.
    fn keep(&self, window: &WebviewWindow) {
        let (Ok(position), Ok(size)) = (window.outer_position(), window.inner_size()) else { return };
        let place = Place { x: position.x, y: position.y, width: size.width, height: size.height };
        if let (Some(dir), Ok(json)) = (self.file.parent(), serde_json::to_vec(&place)) {
            let _ = fs::create_dir_all(dir).and_then(|()| fs::write(&self.file, json));
        }
    }
}

/// Shows or hides the floating window.
#[tauri::command(async)]
pub fn float(handle: AppHandle, show: bool) -> Result<()> {
    let float = handle.state::<Float>();
    let _one = lock(&float.changing);
    match (handle.get_webview_window(LABEL), show) {
        (Some(window), true) => window.show(),
        (Some(window), false) => {
            float.keep(&window);
            window.hide()
        }
        (None, true) => open(&handle, float.place()),
        (None, false) => Ok(()),
    }
    .and_then(|()| handle.emit(EVENT, show))
    .map_err(|e| Error::Window(e.to_string()))
}

/// Brings the main window to the front.
#[tauri::command]
pub fn show_main(handle: AppHandle) {
    if let Some(window) = handle.get_webview_window(MAIN) {
        // Best effort: a window that can't be raised is still running.
        let _ = window.unminimize();
        let _ = window.set_focus();
    }
}

fn open(handle: &AppHandle, place: Option<Place>) -> tauri::Result<()> {
    let window = WebviewWindowBuilder::new(handle, LABEL, WebviewUrl::App("float.html".into()))
        .title("TinyASR live text")
        .inner_size(SIZE.0, SIZE.1)
        .min_inner_size(MIN_SIZE.0, MIN_SIZE.1)
        .decorations(false)
        .shadow(true)
        .always_on_top(true)
        .maximizable(false)
        .minimizable(false)
        .skip_taskbar(true)
        .focused(false)
        .visible(false)
        .background_color(crate::title_bar::FRAME.into())
        .build()?;
    let monitors = window.available_monitors()?;
    match place.filter(|p| monitors.iter().any(|m| p.is_on(*m.position(), *m.size()))) {
        Some(place) => {
            window.set_position(PhysicalPosition::new(place.x, place.y))?;
            window.set_size(PhysicalSize::new(place.width, place.height))?;
        }
        None => {
            let main = handle.get_webview_window(MAIN).and_then(|w| w.current_monitor().ok().flatten());
            if let Some(monitor) = main.or(window.primary_monitor()?) {
                window.set_position(usual_place(&monitor))?;
            }
        }
    }
    window.show()
}

/// Bottom center, where captions are expected.
fn usual_place(monitor: &Monitor) -> PhysicalPosition<i32> {
    let (area, scale) = (monitor.work_area(), monitor.scale_factor());
    let x = f64::from(area.position.x) + (f64::from(area.size.width) - SIZE.0 * scale) / 2.0;
    let y = f64::from(area.position.y) + f64::from(area.size.height) - (SIZE.1 + MARGIN) * scale;
    PhysicalPosition::new(x as i32, y as i32)
}

/// The floating window goes with the main one, and closing it only hides it.
pub fn on_window_event(window: &Window, event: &WindowEvent) {
    let handle = window.app_handle();
    match (window.label(), event) {
        (LABEL, WindowEvent::CloseRequested { api, .. }) => {
            api.prevent_close();
            let handle = handle.clone();
            // Not from here: this is the thread that has to carry it out.
            std::thread::spawn(move || float(handle, false));
        }
        (MAIN, WindowEvent::Destroyed) => {
            if let Some(window) = handle.get_webview_window(LABEL) {
                if window.is_visible().unwrap_or(false) {
                    handle.state::<Float>().keep(&window);
                }
                let _ = window.destroy();
            }
        }
        _ => {}
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const SCREEN: (PhysicalPosition<i32>, PhysicalSize<u32>) =
        (PhysicalPosition { x: 0, y: 0 }, PhysicalSize { width: 1920, height: 1080 });

    fn at(x: i32, y: i32) -> bool {
        Place { x, y, width: 720, height: 168 }.is_on(SCREEN.0, SCREEN.1)
    }

    #[test]
    fn a_place_counts_only_if_the_window_can_be_grabbed_there() {
        assert!(at(600, 860));
        assert!(at(-600, 500), "partly outside is fine");
        assert!(!at(-700, 500));
        assert!(!at(1900, 500));
        assert!(!at(2500, 300), "on a screen that is gone");
        assert!(!at(600, 1050));
        assert!(!at(i32::MAX, i32::MAX));
    }

    #[test]
    fn an_unreadable_place_is_ignored() {
        let dir = tempfile::tempdir().unwrap();
        let float = Float::new(dir.path());
        assert_eq!(float.place(), None);
        fs::write(&float.file, "{").unwrap();
        assert_eq!(float.place(), None);
        fs::write(&float.file, r#"{"x":-5,"y":7,"width":400,"height":120}"#).unwrap();
        assert_eq!(float.place(), Some(Place { x: -5, y: 7, width: 400, height: 120 }));
    }
}
