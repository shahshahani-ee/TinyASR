//! TinyASR for Windows: offline transcription of recordings, the microphone and whatever the PC is playing.

mod commands;
mod float;
mod title_bar;

use std::path::PathBuf;

use tauri::Manager;

/// Where models are kept instead of the app's local data folder (for tests and portable use).
const DATA_DIR_VAR: &str = "TINYASR_DATA_DIR";

pub fn run() {
    tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| {
            float::show_main(app.clone());
        }))
        .plugin(tauri_plugin_dialog::init())
        .setup(|app| {
            let dir = match std::env::var_os(DATA_DIR_VAR) {
                Some(dir) => PathBuf::from(dir),
                None => app.path().app_local_data_dir()?,
            };
            app.manage(float::Float::new(&dir));
            app.manage(commands::App::new(speech::store::Store::new(dir)));
            if let Some(window) = app.get_webview_window("main") {
                title_bar::paint(&window);
            }
            Ok(())
        })
        .on_window_event(float::on_window_event)
        .invoke_handler(tauri::generate_handler![
            commands::library,
            commands::sources,
            commands::download_model,
            commands::cancel_download,
            commands::remove_model,
            commands::pick_file,
            commands::start_file,
            commands::start_live,
            commands::stop,
            commands::reset,
            commands::save_transcript,
            float::float,
            float::show_main,
        ])
        .run(tauri::generate_context!())
        .expect("the TinyASR window could not be created");
}
