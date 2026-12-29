//! The surface mpv draws on: a window inside the app's, beneath the (transparent) page with the controls.

use std::collections::VecDeque;
use std::sync::Mutex;
use std::sync::atomic::{AtomicI32, Ordering};

use speech::error::lock;

use tauri::{State, WebviewWindow};
use windows::Win32::Foundation::{COLORREF, HWND, LPARAM, LRESULT, RECT, WPARAM};
use windows::Win32::Graphics::Gdi::CreateSolidBrush;
use windows::Win32::System::LibraryLoader::GetModuleHandleW;
use windows::Win32::UI::WindowsAndMessaging::{
    CreateWindowExW, DefWindowProcW, GetClientRect, HWND_BOTTOM, PostMessageW, RegisterClassW,
    SWP_NOACTIVATE, SWP_SHOWWINDOW, SetWindowPos, WINDOW_EX_STYLE, WM_APP, WNDCLASSW, WS_CHILD,
    WS_CLIPCHILDREN, WS_DISABLED,
};
use windows::core::{Result, w};

/// 0x00BBGGRR; the same as --ground in ui/style.css.
const GROUND: u32 = 0x0010_1010;

type Task = Box<dyn FnOnce() + Send>;
/// What `VideoWindow::run` was given and that wasn't done yet.
static TASKS: Mutex<VecDeque<Task>> = Mutex::new(VecDeque::new());

pub struct VideoWindow {
    parent: isize,
    surface: isize,
    /// Pixels at the right that belong to the playlist.
    beside: AtomicI32,
}

extern "system" fn procedure(window: HWND, message: u32, w: WPARAM, l: LPARAM) -> LRESULT {
    if message == WM_APP {
        let task = lock(&TASKS).pop_front();
        if let Some(task) = task {
            task();
        }
        return LRESULT(0);
    }
    // SAFETY: passes on what Windows gave.
    unsafe { DefWindowProcW(window, message, w, l) }
}

impl VideoWindow {
    /// To be called on the main thread, which then owns it.
    pub fn create(window: &WebviewWindow) -> std::result::Result<VideoWindow, String> {
        let parent = window.hwnd().map_err(|e| e.to_string())?;
        let surface = create_surface(parent).map_err(|e| e.message())?;
        let video = VideoWindow {
            parent: parent.0 as isize,
            surface: surface.0 as isize,
            beside: AtomicI32::new(0),
        };
        video.fit();
        Ok(video)
    }

    /// What mpv calls "wid".
    pub fn id(&self) -> String {
        self.surface.to_string()
    }

    /// Does this on the window's thread, but not from within Tauri's event loop, as `run_on_main_thread` would: what
    /// takes long there, like a menu, would keep every other event waiting.
    pub fn run(&self, task: impl FnOnce() + Send + 'static) -> Result<()> {
        lock(&TASKS).push_back(Box::new(task));
        // SAFETY: the surface lives as long as the app.
        unsafe { PostMessageW(Some(HWND(self.surface as _)), WM_APP, WPARAM(0), LPARAM(0)) }
    }

    /// Fills the window but for the playlist, below everything else in it.
    pub fn fit(&self) {
        let mut area = RECT::default();
        // SAFETY: both windows live as long as the app; a failure leaves the surface as it is.
        unsafe {
            if GetClientRect(HWND(self.parent as _), &mut area).is_ok() {
                let flags = SWP_NOACTIVATE | SWP_SHOWWINDOW;
                let _ = SetWindowPos(
                    HWND(self.surface as _),
                    Some(HWND_BOTTOM),
                    0,
                    0,
                    (area.right - self.beside.load(Ordering::Relaxed)).max(1),
                    area.bottom,
                    flags,
                );
            }
        }
    }
}

/// Leaves room for the playlist at the right, so that neither the picture nor subtitles are beneath it.
#[tauri::command(async)]
pub fn leave_room(
    window: WebviewWindow,
    video: State<VideoWindow>,
    width: f64,
) -> std::result::Result<(), String> {
    let scale = window.scale_factor().map_err(|e| e.to_string())?;
    video
        .beside
        .store((width.max(0.0) * scale).round() as i32, Ordering::Relaxed);
    video.fit();
    Ok(())
}

fn create_surface(parent: HWND) -> Result<HWND> {
    let class = w!("TinyPlayerVideo");
    // SAFETY: the class name and procedure are static; registering it a second time fails harmlessly.
    unsafe {
        let module = GetModuleHandleW(None)?.into();
        RegisterClassW(&WNDCLASSW {
            lpfnWndProc: Some(procedure),
            hInstance: module,
            lpszClassName: class,
            hbrBackground: CreateSolidBrush(COLORREF(GROUND)),
            ..Default::default()
        });
        // Disabled: the mouse is the page's. Not WS_CLIPSIBLINGS: nothing would be drawn, as the page covers it all.
        let style = WS_CHILD | WS_DISABLED | WS_CLIPCHILDREN;
        CreateWindowExW(
            WINDOW_EX_STYLE(0),
            class,
            w!(""),
            style,
            0,
            0,
            1,
            1,
            Some(parent),
            None,
            Some(module),
            None,
        )
    }
}
