//! The part of libmpv's client API the player needs. The library is loaded from the program's own folder.

use std::ffi::{CStr, CString, c_char, c_int, c_void};
use std::path::PathBuf;
use std::sync::OnceLock;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Duration;

use libloading::Library;

const DLL: &str = "libmpv-2.dll";
const FORMAT_NONE: c_int = 0;
const FORMAT_STRING: c_int = 1;

#[repr(C)]
struct RawEvent {
    id: c_int,
    error: c_int,
    userdata: u64,
    data: *mut c_void,
}

#[repr(C)]
struct RawProperty {
    name: *const c_char,
    format: c_int,
    data: *mut c_void,
}

#[repr(C)]
struct RawEndFile {
    reason: c_int,
    error: c_int,
}

#[repr(C)]
struct RawHook {
    name: *const c_char,
    id: u64,
}

type Handle = *mut c_void;

struct Api {
    create: unsafe extern "C" fn() -> Handle,
    initialize: unsafe extern "C" fn(Handle) -> c_int,
    terminate_destroy: unsafe extern "C" fn(Handle),
    set_option_string: unsafe extern "C" fn(Handle, *const c_char, *const c_char) -> c_int,
    set_property_string: unsafe extern "C" fn(Handle, *const c_char, *const c_char) -> c_int,
    get_property_string: unsafe extern "C" fn(Handle, *const c_char) -> *mut c_char,
    observe_property: unsafe extern "C" fn(Handle, u64, *const c_char, c_int) -> c_int,
    command: unsafe extern "C" fn(Handle, *const *const c_char) -> c_int,
    hook_add: unsafe extern "C" fn(Handle, u64, *const c_char, c_int) -> c_int,
    hook_continue: unsafe extern "C" fn(Handle, u64) -> c_int,
    wait_event: unsafe extern "C" fn(Handle, f64) -> *const RawEvent,
    error_string: unsafe extern "C" fn(c_int) -> *const c_char,
    free: unsafe extern "C" fn(*mut c_void),
}

pub type Result<T> = std::result::Result<T, String>;

fn dll() -> PathBuf {
    let beside = std::env::current_exe()
        .ok()
        .and_then(|exe| Some(exe.parent()?.join(DLL)));
    match beside {
        Some(path) if path.is_file() || !cfg!(debug_assertions) => path,
        // tests run from another folder
        _ => PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("bin")
            .join(DLL),
    }
}

fn api() -> Result<&'static Api> {
    static API: OnceLock<Result<Api>> = OnceLock::new();
    API.get_or_init(|| {
        // SAFETY: this is libmpv, whose initialization has no requirements; the types above are those of its
        // client.h (API version 2). The library is never unloaded.
        unsafe {
            let library: &'static Library =
                Box::leak(Box::new(Library::new(dll()).map_err(|e| e.to_string())?));
            macro_rules! load {
                ($name:literal) => {
                    *library.get($name).map_err(|e| e.to_string())?
                };
            }
            Ok(Api {
                create: load!(b"mpv_create\0"),
                initialize: load!(b"mpv_initialize\0"),
                terminate_destroy: load!(b"mpv_terminate_destroy\0"),
                set_option_string: load!(b"mpv_set_option_string\0"),
                set_property_string: load!(b"mpv_set_property_string\0"),
                get_property_string: load!(b"mpv_get_property_string\0"),
                observe_property: load!(b"mpv_observe_property\0"),
                command: load!(b"mpv_command\0"),
                hook_add: load!(b"mpv_hook_add\0"),
                hook_continue: load!(b"mpv_hook_continue\0"),
                wait_event: load!(b"mpv_wait_event\0"),
                error_string: load!(b"mpv_error_string\0"),
                free: load!(b"mpv_free\0"),
            })
        }
    })
    .as_ref()
    .map_err(|e| format!("The video engine ({DLL}) couldn't be loaded: {e}"))
}

/// Why a file is no longer played.
#[derive(Debug, PartialEq)]
pub enum End {
    /// It was played to its end.
    Finished,
    /// Something else was asked for.
    Stopped,
    Failed(String),
}

#[derive(Debug, PartialEq)]
pub enum Event {
    /// A property as text; lists are JSON. None: it has no value now.
    Property(String, Option<String>),
    /// A file is going to be opened.
    Opening,
    Loaded,
    Ended(End),
    /// The picture (or sound) of a new place is there, after a jump or at the start.
    Seeked,
    /// The current file is about to be left, for whatever reason. mpv waits until this was handled.
    Leaving,
    /// Nothing happened in the time asked for.
    Quiet,
    Shutdown,
}

pub struct Mpv {
    api: &'static Api,
    handle: Handle,
    /// Whether a thread is in `events`.
    listening: AtomicBool,
}

// SAFETY: client.h: "the client API is generally fully thread-safe, unless otherwise noted". The exception is
// mpv_wait_event, which only `events` calls, and that lets in one thread.
unsafe impl Send for Mpv {}
unsafe impl Sync for Mpv {}

fn text(s: &str) -> Result<CString> {
    CString::new(s).map_err(|_| "A name contains a character that isn't allowed.".into())
}

impl Mpv {
    /// Starts an mpv with these options.
    pub fn new(options: &[(&str, &str)]) -> Result<Mpv> {
        let api = api()?;
        // SAFETY: see `api`.
        let handle = unsafe { (api.create)() };
        if handle.is_null() {
            return Err("The video engine couldn't be started.".into());
        }
        let mpv = Mpv {
            api,
            handle,
            listening: AtomicBool::new(false),
        };
        for (name, value) in options {
            let (n, v) = (text(name)?, text(value)?);
            // SAFETY: the handle is alive as long as `mpv`; the strings are copied. The same goes for all below.
            mpv.check(unsafe { (api.set_option_string)(handle, n.as_ptr(), v.as_ptr()) })
                .map_err(|e| format!("Option {name}: {e}"))?;
        }
        mpv.check(unsafe { (api.initialize)(handle) })?;
        Ok(mpv)
    }

    fn check(&self, code: c_int) -> Result<()> {
        if code >= 0 {
            Ok(())
        } else {
            Err(self.error(code))
        }
    }

    fn error(&self, code: c_int) -> String {
        // SAFETY: always a static string.
        unsafe { CStr::from_ptr((self.api.error_string)(code)) }
            .to_string_lossy()
            .into_owned()
    }

    pub fn command(&self, args: &[&str]) -> Result<()> {
        let args = args.iter().map(|a| text(a)).collect::<Result<Vec<_>>>()?;
        let mut pointers: Vec<_> = args.iter().map(|a| a.as_ptr()).collect();
        pointers.push(std::ptr::null());
        self.check(unsafe { (self.api.command)(self.handle, pointers.as_ptr()) })
    }

    pub fn set(&self, name: &str, value: &str) -> Result<()> {
        let (n, v) = (text(name)?, text(value)?);
        self.check(unsafe { (self.api.set_property_string)(self.handle, n.as_ptr(), v.as_ptr()) })
    }

    pub fn get(&self, name: &str) -> Option<String> {
        let name = text(name).ok()?;
        // SAFETY: the result is null or a string that is ours to free.
        unsafe {
            let value = (self.api.get_property_string)(self.handle, name.as_ptr());
            if value.is_null() {
                return None;
            }
            let copy = CStr::from_ptr(value).to_string_lossy().into_owned();
            (self.api.free)(value.cast());
            Some(copy)
        }
    }

    pub fn number(&self, name: &str) -> Option<f64> {
        self.get(name)?.parse().ok()
    }

    /// Changes of this property come as events, the first with its value now.
    pub fn observe(&self, name: &str) -> Result<()> {
        let n = text(name)?;
        self.check(unsafe {
            (self.api.observe_property)(self.handle, 0, n.as_ptr(), FORMAT_STRING)
        })
    }

    /// Asks for `Event::Leaving`. Then somebody has to be in `events`, or no file is ever left.
    pub fn tell_of_leaving(&self) -> Result<()> {
        self.check(unsafe { (self.api.hook_add)(self.handle, 0, c"on_unload".as_ptr(), 0) })
    }

    /// Hands every event to `on`, until mpv shuts down. It answers how long to wait for the next one
    /// before it is called with `Quiet`; None: as long as it takes. Only the first caller gets them.
    pub fn events(&self, mut on: impl FnMut(Event) -> Option<Duration>) {
        if self.listening.swap(true, Ordering::AcqRel) {
            return;
        }
        let mut wait = None;
        loop {
            let mut waiting = None;
            // SAFETY: an event and what it points to are valid until the next call; all is copied here.
            let event = unsafe {
                let raw = &*(self.api.wait_event)(
                    self.handle,
                    wait.map_or(-1.0, |w: Duration| w.as_secs_f64()),
                );
                match raw.id {
                    0 => Event::Quiet,
                    1 => Event::Shutdown,
                    6 => Event::Opening,
                    7 => {
                        const FINISHED: c_int = 0;
                        const FAILED: c_int = 4;
                        let end = &*raw.data.cast::<RawEndFile>();
                        Event::Ended(match end.reason {
                            FINISHED => End::Finished,
                            FAILED => End::Failed(self.error(end.error)),
                            _ => End::Stopped,
                        })
                    }
                    8 => Event::Loaded,
                    21 => Event::Seeked,
                    25 => {
                        waiting = Some((*raw.data.cast::<RawHook>()).id);
                        Event::Leaving
                    }
                    22 => {
                        let property = &*raw.data.cast::<RawProperty>();
                        let name = CStr::from_ptr(property.name).to_string_lossy().into_owned();
                        debug_assert!(
                            property.format == FORMAT_STRING || property.format == FORMAT_NONE
                        );
                        let value = (property.format == FORMAT_STRING).then(|| {
                            CStr::from_ptr(*property.data.cast::<*const c_char>())
                                .to_string_lossy()
                                .into_owned()
                        });
                        Event::Property(name, value)
                    }
                    _ => continue,
                }
            };
            let last = event == Event::Shutdown;
            wait = on(event);
            if let Some(id) = waiting {
                // SAFETY: the id is that of the hook just handled, which is continued once.
                unsafe { (self.api.hook_continue)(self.handle, id) };
            }
            if last {
                return;
            }
        }
    }
}

impl Drop for Mpv {
    fn drop(&mut self) {
        // SAFETY: nobody else can use the handle any more.
        unsafe { (self.api.terminate_destroy)(self.handle) }
    }
}
