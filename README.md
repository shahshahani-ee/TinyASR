# TinyASR for Windows

A desktop app for [tinyasr](https://github.com/dkaraush/tinyasr): speech to text on your own PC, in 75+ languages and
script variants. Audio never leaves the machine; the network is used only to download language models.

- **Listen** to a microphone, to what other apps are playing (calls, videos), or to both, with text appearing as
  people speak. With both on, as for a meeting, each is recognized separately and lines are marked **You** (microphone)
  or **Others** (apps). Use headphones: otherwise the microphone hears the others too, and their words also appear
  under You.
- **Float on top**: a small window with the newest lines stays above videos and meetings. Drag it anywhere; its text
  grows with its size. It has its own start and stop button.
- **Transcribe files**: drop a recording or video on the window. Any format Windows can play works.
- **Detects the language** of files, and offers to download the model it needs.
- **Saves** plain text, `.srt` or `.vtt` subtitles.

Languages are downloaded when you first choose them (30–40 MB each), checked against the hashes in tinyasr's
repository, and kept in `%LOCALAPPDATA%\app.tinyasr.desktop\models`. Set `TINYASR_DATA_DIR` to keep them elsewhere.

| Shortcut | |
|---|---|
| Ctrl+Enter | Start or stop listening |
| Ctrl+O | Open a file |
| Ctrl+L | Choose the language |
| Ctrl+Shift+C | Copy the text |
| Ctrl+Shift+F | Show or hide the floating window |

## Tiny Player

[`player/`](player/README.md) is a video player that uses the same speech recognition for subtitles, and
translates them.

## Tiny Notes

[`android/`](android/README.md) is a voice note taker for Android that uses the same recognizer and language models.

## Download

[For Windows: TinyASR and Tiny Player](https://github.com/shahshahani-ee/TinyASR/releases/latest) ·
[For Android: Tiny Notes](https://github.com/shahshahani-ee/TinyASR/releases?q=Tiny+Notes)

## Building

Needs Rust 1.88+ with the MSVC toolchain, and WebView2 (part of Windows 11).

```powershell
cargo run --release                            # run it
npx @tauri-apps/cli@2 build                    # target\release\tinyasr-desktop.exe and an installer
```

## Releases

GitHub tests every change and builds the releases (`.github/workflows/`). For a new version, set it in `tauri.conf.json`,
`player/tauri.conf.json` and both `Cargo.toml` files, commit, then push a tag with the same number:

```powershell
git tag v0.2.0
git push origin main v0.2.0
```

Tiny Notes has its own versions: raise `versionCode` and `versionName` in `android/app/build.gradle.kts`, commit, then do
the same with a tag like `notes-v0.4.0`.

## Layout

| | |
|---|---|
| `speech/src/engine.rs` | runs tinyasr over recordings and live audio |
| `speech/src/conversation.rs` | puts what You and Others said in order |
| `speech/src/capture.rs`, `speech/src/decode.rs`, `speech/src/resample.rs` | sound from devices (WASAPI) and files (Media Foundation), at 16 kHz |
| `speech/src/store.rs`, `speech/src/catalog.rs` | downloading and checking models; what there is to download |
| `speech/src/export.rs` | text and subtitles |
| `src/float.rs` | the small window on top of others with the newest lines |
| `src/commands.rs` | what the window can ask for |
| `speech/src/library.rs` | the languages on this PC and their downloads |
| `ui/` | the window: plain HTML, CSS and JavaScript, no build step |
| `vendor/tinyasr/` | the library, unchanged, at the commit named in `speech/assets/catalog.json` (vendored because its repository carries ~2 GB of models) |
| `vendor/tinytranslate/` | the library that translates subtitles, unchanged (Apache-2.0), at the commit named in `player/assets/translation.json` |

To move to a newer tinyasr, replace `vendor/tinyasr` and the small models in `speech/assets/`, update the commit in
`tools/make_catalog.py` and run it.

## Tests

`cargo test` covers everything that needs no models. `speech/tests/recognition.rs` explains how to run the ones that do.

## License

GPL-3.0-or-later, like tinyasr and its models. Voice detection is [Silero VAD](https://github.com/snakers4/silero-vad) (MIT).
