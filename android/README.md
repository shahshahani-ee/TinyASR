# Tiny Notes

Voice notes for Android 8 and later that write themselves down, with [tinyasr](https://github.com/dkaraush/tinyasr) on
the phone itself. The network is used only to download languages, to look for new versions (once a day on GitHub, can be
turned off) and, if you turn it on, to ask an AI about your notes.

- **Speak** and read along; pause, go on, or leave the app: recording continues, with its controls in a notification.
- **Listen again**: the word being spoken is marked, and a tap on a word goes there.
- **Correct** the text. Words that stay keep their place in the recording.
- **Write down again** in another language, or more accurately than while speaking.
- **Search**, share the text or the sound, delete with undo.
- **Reminders and lists** you say in a note, in English and Persian: “remind me tomorrow at five to call Ali”, “لیست خرید: شیر،
  نون و پنیر”. Reminders ring; lists can be ticked off.
- **Ask your notes**: “What did I promise Sara?” is answered from your notes, with what you said and a way to that moment of
  the recording. Off until you turn it on with your own key from Anthropic, Google, or a server that speaks like OpenAI's.
  Each question then goes there with up to 40,000 characters of notes, chosen on the phone: what fits the question best, and
  the newest. Recordings never leave the phone; the key is encrypted, and stays on it.
- **Voice messages**: share one from WhatsApp, Telegram or any other app to Tiny Notes and read it as a note, without
  playing it. Sound files and videos work too.
- **Live captions**: what people around you say, in large letters, for someone hard of hearing or a noisy room. Works
  offline; neither the sound nor the words are kept. From Android 10 on they can also be made of what the phone plays,
  even with the volume at zero (not of calls, or apps that forbid it), and shown in a small window over other apps.
- **Translate** a note, or live captions while people speak, between 82 languages with
  [tinytranslate](https://github.com/dkaraush/tinytranslate). Works offline after a download of about 46 MB for the first
  pair of languages, and 10 MB or so for each further one and direction.
- **Voice keyboard**: speak instead of typing in any app. “Voice keyboard” in the settings leads through switching it on.
  It listens as soon as you switch to it, and your other keyboard comes back when you are done.
  It can also type what you say in another language, translated on the phone.
- **Colors**: five palettes for the glass, light and dark, in the settings.
- **New versions** announce themselves with a notification; a tap downloads one, and Android asks before installing it. The
  switch for it is in the settings. A copy you built yourself can't be updated this way, as it has another key.

A note can be up to 3 hours long. Notes are not part of cloud backups; from Android 12 on they move along to a new
phone.

## Building

Needs the Android SDK (platform 37) with NDK 25.2.9519653, JDK 17+, and Rust with
`rustup target add aarch64-linux-android x86_64-linux-android`. Put the SDK's folder into `local.properties`
(`sdk.dir=...`).

```powershell
.\gradlew :app:assembleRelease      # app\build\outputs\apk\release\app-release.apk
```

Without a `keystore.properties` (storeFile, storePassword, keyAlias, keyPassword) the release is signed with the debug
key. The versions under Releases are built and signed by GitHub (`../.github/workflows/android.yml`) with a key of their
own, so they don't install over one that was built here, nor the other way round.

## Layout

| | |
|---|---|
| `native/` | Rust: runs tinyasr and tinytranslate (`../vendor/`) for the app; Gradle builds it |
| `app/.../engine` | calls it; words, their times, and what happens to them when the text is edited |
| `app/.../language` | the catalog (`../speech/assets/catalog.json`), downloads and the chosen language |
| `app/.../audio` | microphone, AAC writing and reading |
| `app/.../record` | recording with live recognition, writing down afterwards, rescue after a crash |
| `app/.../note` | the database |
| `app/.../todo` | finds reminders and lists in what was said, keeps them, and rings |
| `app/.../ask` | asks an AI: which parts of the notes, the providers, the answer and its sources, the key |
| `app/.../keyboard` | the voice keyboard: dictation into the text field of another app, and its setup |
| `app/.../captions` | live captions: lines of what was said last, their size and language |
| `app/.../translate` | languages to translate between (`assets/translation.json`, made by `../tools/make_translation_catalog.py`), their downloads |
| `app/.../update` | looks for new versions among the releases on GitHub, tells about them, downloads them |
| `app/.../ui` | the screens (Compose) |

While recording, the sound goes to a file that is readable up to its last moment. If recognition fails or falls behind,
or the app dies, the note is written down from that file.

## Tests

```powershell
.\gradlew :app:testDebugUnitTest
cargo test --manifest-path native\Cargo.toml   # native\src\translator.rs says how to run the one that needs packs
.\gradlew :app:connectedDebugAndroidTest   # on every connected device; needs English downloaded in the app
```

## License

GPL-3.0-or-later, like tinyasr and its models. tinytranslate and its models are under the Apache License 2.0
(`../vendor/tinytranslate/LICENSE`).
