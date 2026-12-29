//! Menus of Windows for the page. Built and shown on the window's thread as a whole: Tauri's own way for pages
//! locks its table of resources in one thread while it waits for the other, and both can wait for ever.

use std::sync::mpsc::channel;

use serde::Deserialize;
use tauri::menu::{
    CheckMenuItemBuilder, IsMenuItem, Menu, MenuEvent, MenuItemBuilder, PredefinedMenuItem, Submenu,
};
use tauri::{AppHandle, Emitter, Manager, State, WebviewWindow};

use crate::video_window::VideoWindow;

/// A line if it has no text, a submenu if it has entries.
#[derive(Deserialize)]
pub struct Entry {
    #[serde(default)]
    text: String,
    /// What the page is told when it is chosen.
    #[serde(default)]
    id: u32,
    #[serde(default)]
    enabled: bool,
    checked: Option<bool>,
    items: Option<Vec<Entry>>,
}

type Item = Box<dyn IsMenuItem<tauri::Wry>>;

fn item(app: &AppHandle, entry: &Entry) -> tauri::Result<Item> {
    if entry.text.is_empty() {
        return Ok(Box::new(PredefinedMenuItem::separator(app)?));
    }
    if let Some(entries) = &entry.items {
        let submenu = Submenu::new(app, &entry.text, entry.enabled)?;
        entries
            .iter()
            .try_for_each(|e| submenu.append(&*item(app, e)?))?;
        return Ok(Box::new(submenu));
    }
    let id = entry.id.to_string();
    Ok(match entry.checked {
        Some(on) => Box::new(
            CheckMenuItemBuilder::with_id(id, &entry.text)
                .checked(on)
                .enabled(entry.enabled)
                .build(app)?,
        ),
        None => Box::new(
            MenuItemBuilder::with_id(id, &entry.text)
                .enabled(entry.enabled)
                .build(app)?,
        ),
    })
}

fn show(window: &WebviewWindow, entries: &[Entry]) -> tauri::Result<()> {
    let app = window.app_handle();
    let menu = Menu::new(app)?;
    entries
        .iter()
        .try_for_each(|e| menu.append(&*item(app, e)?))?;
    window.popup_menu(&menu)
}

/// Shows a menu at the mouse. Returns when it is closed; what was chosen comes as a "menu" event.
#[tauri::command(async)]
pub fn popup_menu(
    window: WebviewWindow,
    video: State<VideoWindow>,
    entries: Vec<Entry>,
) -> Result<(), String> {
    let (send, closed) = channel();
    // If nobody waits any more, the app is about to end.
    video
        .run(move || drop(send.send(show(&window, &entries))))
        .map_err(|e| e.message())?;
    closed
        .recv()
        .map_err(|e| e.to_string())?
        .map_err(|e| e.to_string())
}

pub fn chosen(app: &AppHandle, event: MenuEvent) {
    if let Ok(id) = event.id().as_ref().parse::<u32>() {
        // A page that is gone needs to know nothing.
        let _ = app.emit("menu", id);
    }
}
