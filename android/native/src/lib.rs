//! What Native.kt calls. Recognition runs on the calling thread: it asks the app for audio (AudioSource.next, null at
//! the end) and tells it the words (WordSink). An exception thrown by either stops it and reaches the caller.
//! Translation takes a text and returns it in another language.

mod engine;
mod translator;
mod words;

use std::panic::{AssertUnwindSafe, catch_unwind};
use std::time::Instant;

use jni::JNIEnv;
use jni::objects::{JClass, JObject, JShortArray, JString, JValue};
use tinyasr::{Event, Options, Session, Transcription, Word};

const EXCEPTION: &str = "app/tinyasr/notes/engine/EngineException";

enum Failure {
    /// Thrown by the app's own code, and still on its way.
    Thrown,
    Engine(String),
}

impl From<jni::errors::Error> for Failure {
    fn from(e: jni::errors::Error) -> Failure {
        match e {
            jni::errors::Error::JavaException => Failure::Thrown,
            e => Failure::Engine(e.to_string()),
        }
    }
}

impl From<String> for Failure {
    fn from(e: String) -> Failure {
        Failure::Engine(e)
    }
}

type Result<T> = std::result::Result<T, Failure>;

/// Runs `work`, turning failures and panics into exceptions.
fn guarded<'a>(env: &mut JNIEnv<'a>, work: impl FnOnce(&mut JNIEnv<'a>) -> Result<()>) {
    let failure = match catch_unwind(AssertUnwindSafe(|| work(env))) {
        Ok(Ok(()) | Err(Failure::Thrown)) => return,
        Ok(Err(Failure::Engine(message))) => message,
        Err(_) => "the engine panicked".into(),
    };
    if !env.exception_check().unwrap_or(true) {
        // If even throwing fails there is nobody left to tell.
        let _ = env.throw_new(EXCEPTION, failure);
    }
}

/// The app's end of a recognition.
struct Host<'e, 'a> {
    env: &'e mut JNIEnv<'a>,
    source: &'e JObject<'a>,
    sink: &'e JObject<'a>,
}

impl Host<'_, '_> {
    /// The next 16 kHz mono audio; None at the end.
    fn audio(&mut self) -> Result<Option<Vec<f32>>> {
        let source = self.source;
        self.env.with_local_frame(4, |env| {
            let block = JShortArray::from(env.call_method(source, "next", "()[S", &[])?.l()?);
            if block.is_null() {
                return Ok(None);
            }
            let mut samples = vec![0i16; env.get_array_length(&block)? as usize];
            env.get_short_array_region(&block, 0, &mut samples)?;
            Ok(Some(samples.into_iter().map(|s| f32::from(s) / 32768.0).collect()))
        })
    }

    fn words(&mut self, method: &str, words: &[Word]) -> Result<()> {
        let sink = self.sink;
        self.env.with_local_frame(4, |env| {
            let text = env.new_string(words::encode(words))?;
            env.call_method(sink, method, "(Ljava/lang/String;)V", &[JValue::Object(&text)])?;
            Ok(())
        })
    }

    fn position(&mut self, seconds: f32) -> Result<()> {
        self.env.call_method(self.sink, "onPosition", "(F)V", &[JValue::Float(seconds)])?;
        Ok(())
    }

    fn event(&mut self, event: Event) -> Result<()> {
        match event {
            Event::Commit(words) => self.words("onCommit", &words),
            Event::Replace(words) => self.words("onReplace", &words),
            Event::Partial { open, tail } => {
                let words: Vec<Word> = open.into_iter().chain(tail).collect();
                self.words("onPartial", &words)
            }
            Event::Eou { .. } => Ok(()),
        }
    }
}

fn string(env: &mut JNIEnv, s: &JString) -> Result<String> {
    Ok(env.get_string(s)?.into())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_app_tinyasr_notes_engine_Native_load<'a>(mut env: JNIEnv<'a>, _: JClass<'a>, model: JString<'a>) {
    guarded(&mut env, |env| {
        let model = string(env, &model)?;
        engine::models(&model)?;
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_app_tinyasr_notes_engine_Native_unload<'a>(_: JNIEnv<'a>, _: JClass<'a>) {
    engine::unload();
    translator::unload();
}

/// Null together with an exception.
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_tinyasr_notes_engine_Native_translate<'a>(
    mut env: JNIEnv<'a>,
    _: JClass<'a>,
    folder: JString<'a>,
    from: JString<'a>,
    to: JString<'a>,
    locale: JString<'a>,
    text: JString<'a>,
) -> JString<'a> {
    let mut translated = JString::default();
    guarded(&mut env, |env| {
        let (folder, from, to) = (string(env, &folder)?, string(env, &from)?, string(env, &to)?);
        let (locale, text) = (string(env, &locale)?, string(env, &text)?);
        translated = env.new_string(translator::translate(&folder, &from, &to, &locale, &text)?)?;
        Ok(())
    });
    translated
}

/// Live audio: words come while it is being spoken.
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_tinyasr_notes_engine_Native_listen<'a>(
    mut env: JNIEnv<'a>,
    _: JClass<'a>,
    model: JString<'a>,
    language: JString<'a>,
    source: JObject<'a>,
    sink: JObject<'a>,
) {
    guarded(&mut env, |env| {
        let models = engine::models(&string(env, &model)?)?;
        let start = Instant::now();
        let options = Options { clock: Some(Box::new(move || start.elapsed().as_secs_f64())), ..Options::default() };
        let mut session = Session::new(&models, &string(env, &language)?, options)?;
        let mut host = Host { env, source: &source, sink: &sink };
        while let Some(audio) = host.audio()? {
            for event in session.push(&audio) {
                host.event(event)?;
            }
        }
        for event in session.finish() {
            host.event(event)?;
        }
        Ok(())
    });
}

/// A finished recording: more accurate, as every sentence is heard whole.
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_tinyasr_notes_engine_Native_transcribe<'a>(
    mut env: JNIEnv<'a>,
    _: JClass<'a>,
    model: JString<'a>,
    language: JString<'a>,
    source: JObject<'a>,
    sink: JObject<'a>,
) {
    guarded(&mut env, |env| {
        let models = engine::models(&string(env, &model)?)?;
        let mut recognition = Transcription::new(&models, &string(env, &language)?, tinyasr::DEFAULT_BEAM)?;
        let mut host = Host { env, source: &source, sink: &sink };
        while let Some(audio) = host.audio()? {
            recognition.push(&audio);
            report(&mut recognition, &mut host)?;
        }
        recognition.finish();
        report(&mut recognition, &mut host)
    });
}

fn report(recognition: &mut Transcription, host: &mut Host) -> Result<()> {
    while let Some(words) = recognition.next() {
        if !words.is_empty() {
            host.words("onCommit", &words)?;
        }
        host.position(Transcription::position(recognition))?;
    }
    Ok(())
}
