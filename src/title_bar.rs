//! The window's title bar in the color of the frame below it.

use std::ffi::c_void;

use windows::Win32::Graphics::Dwm::{DWMWA_CAPTION_COLOR, DWMWA_TEXT_COLOR, DWMWINDOWATTRIBUTE, DwmSetWindowAttribute};

/// The same as --frame and --on-frame in ui/theme.css.
pub const FRAME: (u8, u8, u8) = (0x1b, 0x1f, 0x4b);
const ON_FRAME: (u8, u8, u8) = (0xf1, 0xf1, 0xfb);

/// Only Windows 11 can do this; elsewhere the title bar stays as it is.
pub fn paint(window: &tauri::WebviewWindow) {
    let Ok(hwnd) = window.hwnd() else { return };
    let set = |attribute: DWMWINDOWATTRIBUTE, (red, green, blue): (u8, u8, u8)| {
        let color = u32::from_le_bytes([red, green, blue, 0]);
        // SAFETY: the window is alive, and the pointer and size are those of a u32, as both attributes require.
        let _ = unsafe { DwmSetWindowAttribute(hwnd, attribute, (&raw const color).cast::<c_void>(), 4) };
    };
    set(DWMWA_CAPTION_COLOR, FRAME);
    set(DWMWA_TEXT_COLOR, ON_FRAME);
}
