//! What the PC does when everything was played.

use std::os::windows::process::CommandExt;
use std::process::Command;

use serde::Deserialize;
use windows::Win32::System::Power::SetSuspendState;
use windows::Win32::System::Threading::CREATE_NO_WINDOW;

use crate::mpv::Result;

/// Until the PC is off (s): time to change one's mind.
const GRACE: &str = "60";
/// Tests must not turn off the PC; they find what would be done in the log.
const DRY_RUN_VAR: &str = "TINY_PLAYER_NO_POWER";

#[derive(Deserialize, Clone, Copy, Debug)]
#[serde(rename_all = "kebab-case")]
pub enum Power {
    ShutDown,
    /// Doesn't shut down after all.
    Stay,
    Sleep,
    Hibernate,
}

fn shutdown(args: &[&str]) -> Result<()> {
    let done = Command::new("shutdown.exe")
        .args(args)
        .creation_flags(CREATE_NO_WINDOW.0)
        .status();
    match done {
        Ok(status) if status.success() => Ok(()),
        _ => Err("Windows refused.".into()),
    }
}

fn suspend(hibernate: bool) -> Result<()> {
    // SAFETY: takes no pointers. Returns when the PC is awake again.
    if unsafe { SetSuspendState(hibernate, false, false) } {
        Ok(())
    } else {
        Err("This PC can't do that.".into())
    }
}

#[tauri::command(async)]
pub fn power(action: Power) -> Result<()> {
    if cfg!(debug_assertions) && std::env::var_os(DRY_RUN_VAR).is_some() {
        eprintln!("power: {action:?}");
        return Ok(());
    }
    match action {
        Power::ShutDown => shutdown(&["/s", "/t", GRACE]),
        Power::Stay => shutdown(&["/a"]),
        Power::Sleep => suspend(false),
        Power::Hibernate => suspend(true),
    }
}
