//! Tiny Player: plays nearly any video or audio file with mpv, and can make subtitles from what is said in it.

mod coverage;
mod files;
mod menu;
pub mod mpv;
mod picture;
mod player;
mod power;
pub mod previews;
mod sound;
mod speech_commands;
pub mod subtitles;
pub mod tap;
mod throttle;
mod track;
pub mod translation;
mod translation_commands;
mod video_window;

use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, PoisonError};
use std::time::Duration;

use speech::library::Library;
use speech::store::Store;
use tauri::{AppHandle, Manager, RunEvent, State, Window, WindowEvent};
use windows::Win32::UI::WindowsAndMessaging::EndMenu;

use crate::player::Player;
use crate::previews::Previews;
use crate::subtitles::Subtitles;
use crate::translation::Translation;
use crate::translation::packs::Packs;
use crate::video_window::VideoWindow;

/// Where languages are kept instead of TinyASR's data folder (for tests and portable use).
const DATA_DIR_VAR: &str = "TINYASR_DATA_DIR";
/// Both apps use the languages either has downloaded.
const TINYASR: &str = "app.tinyasr.desktop";
/// Should the page fail to load, an empty window is still better than none.
const LONGEST_KEPT_BACK: Duration = Duration::from_secs(8);

fn setup(app: &mut tauri::App) -> Result<(), Box<dyn std::error::Error>> {
    let window = app
        .get_webview_window("main")
        .ok_or("The window is missing.")?;
    let languages = match std::env::var_os(DATA_DIR_VAR) {
        Some(dir) => PathBuf::from(dir),
        None => app.path().local_data_dir()?.join(TINYASR),
    };
    let translation = Translation::new(Packs::new(languages.clone()));
    let library = Arc::new(Library::new(Store::new(languages)));
    let resume = app.path().app_local_data_dir()?.join("positions");
    let pictures = app
        .path()
        .picture_dir()
        .unwrap_or_else(|_| std::env::temp_dir())
        .join("Tiny Player");
    let surface = VideoWindow::create(&window)?;
    let player = Player::new(&surface.id(), &resume, &pictures)?;
    std::thread::spawn({
        let (handle, mpv) = (app.handle().clone(), player.mpv.clone());
        move || {
            let speech = handle.clone();
            // What is recognized and translated belongs to the file before.
            let stop = || {
                if let Some(subtitles) = speech.try_state::<Subtitles>() {
                    subtitles.stop();
                }
                if let Some(translation) = speech.try_state::<Translation>() {
                    translation.leave();
                }
                if let Some(previews) = speech.try_state::<Previews>() {
                    previews.close();
                }
            };
            player::report(handle, mpv, stop)
        }
    });
    let files = player::arguments(std::env::args(), &std::env::current_dir()?);
    app.manage(surface);
    app.manage(KeptBack(AtomicBool::new(true)));
    let handle = app.handle().clone();
    std::thread::spawn(move || {
        std::thread::sleep(LONGEST_KEPT_BACK);
        show(&handle);
    });
    app.manage(player);
    app.manage(Previews::default());
    app.manage(files::Recycling::default());
    app.manage(Subtitles::new(library.clone()));
    app.manage(library);
    app.manage(translation);
    app.manage(First(Mutex::new(files)));
    Ok(())
}

/// Not on the window's thread, which mpv may be waiting for while it does this. The same goes for `close`.
fn open_later(app: &AppHandle, files: Vec<String>) {
    if files.is_empty() {
        return;
    }
    let app = app.clone();
    std::thread::spawn(move || {
        if let Some(player) = app.try_state::<Player>() {
            // The page tells of files that can't be played.
            let _ = player.open(&files);
        }
    });
}

/// Whether the window is still kept back. It is transparent, so before anything is drawn one would see through it.
struct KeptBack(AtomicBool);

fn show(app: &AppHandle) {
    let kept_back = app.state::<KeptBack>();
    if kept_back.0.swap(false, Ordering::AcqRel)
        && let Some(window) = app.get_webview_window("main")
    {
        let _ = window.show();
        let _ = window.set_focus();
    }
}

/// The page has drawn its controls.
#[tauri::command(async)]
fn drawn(app: AppHandle) {
    show(&app);
}

/// The files the player was started with, until the page has put back its settings and asks for them.
struct First(Mutex<Vec<String>>);

#[tauri::command]
fn open_first(app: AppHandle, first: State<First>) {
    let mut files = first.0.lock().unwrap_or_else(PoisonError::into_inner);
    open_later(&app, std::mem::take(&mut *files));
}

fn close(window: &Window) {
    // SAFETY: only ends a menu of this thread, which is the window's. An open one would keep the app from ending.
    let _ = unsafe { EndMenu() };
    window.state::<KeptBack>().0.store(false, Ordering::Release);
    // Gone at once for the viewer, whatever is still to be done.
    let _ = window.hide();
    let app = window.app_handle().clone();
    std::thread::spawn(move || {
        if let Some(player) = app.try_state::<Player>() {
            player::remember(&player.mpv);
            let _ = player.mpv.command(&["quit"]);
        }
        app.exit(0);
    });
}

pub fn run() {
    let app = tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|app, args, dir| {
            let files = player::arguments(args, Path::new(&dir));
            open_later(app, files);
            if let Some(window) = app.get_webview_window("main") {
                let _ = window.unminimize();
                let _ = window.set_focus();
            }
        }))
        .plugin(tauri_plugin_dialog::init())
        .setup(setup)
        .on_menu_event(menu::chosen)
        .on_window_event(|window, event| match event {
            WindowEvent::Resized(_) => {
                if let Some(surface) = window.try_state::<VideoWindow>() {
                    surface.fit();
                }
            }
            WindowEvent::CloseRequested { api, .. } => {
                api.prevent_close();
                close(window);
            }
            _ => {}
        })
        .invoke_handler(tauri::generate_handler![
            drawn,
            open_first,
            player::properties,
            player::preview,
            player::set,
            player::command,
            sound::sound_filters,
            picture::picture_filters,
            power::power,
            files::save_playlist,
            files::pick_playlist,
            files::playlist_facts,
            files::show_in_folder,
            files::open_pictures,
            files::frame,
            files::recycle_played,
            player::open,
            player::arrange,
            player::pick_files,
            player::pick_folder,
            player::add_track,
            player::fit_window,
            player::fullscreen,
            player::drag,
            player::window_button,
            player::on_top,
            menu::popup_menu,
            video_window::leave_room,
            player::set_title,
            speech_commands::library,
            speech_commands::download_model,
            speech_commands::cancel_download,
            speech_commands::start_speech,
            speech_commands::stop_speech,
            speech_commands::save_speech,
            translation_commands::translation_languages,
            translation_commands::start_translation,
            translation_commands::stop_translation,
            translation_commands::save_translation,
        ])
        .build(tauri::generate_context!());
    match app {
        Ok(app) => app.run(|app, event| {
            if !matches!(event, RunEvent::Exit) {
                return;
            }
            if let Some(subtitles) = app.try_state::<Subtitles>() {
                subtitles.clean_up();
            }
            if let Some(translation) = app.try_state::<Translation>() {
                translation.clean_up();
            }
        }),
        Err(e) => {
            eprintln!("{e}");
            std::process::exit(1);
        }
    }
}
