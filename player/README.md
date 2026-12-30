# Tiny Player

A video player for Windows, in the spirit of PotPlayer: it plays nearly any file, and can make subtitles from what is
said in it and translate them, on your PC.

Playing is done by [mpv](https://mpv.io) with FFmpeg's decoders (build `20261228-git-ec8b33a694` of
[zhongfly/mpv-winbuild](https://github.com/zhongfly/mpv-winbuild)). Speech is recognized by
[tinyasr](https://github.com/dkaraush/tinyasr), as in TinyASR; both apps share the languages that were downloaded.
Subtitles are translated by [TinyTranslate](https://github.com/dkaraush/tinytranslate).

## Subtitles from speech

Press **S** or the button in the bar. The language is found out by itself, or chosen under Subtitles > Make from speech.
Recognizing starts where you are watching, runs far ahead of the playback, follows you when you jump, and then does the
rest. The result is a normal subtitle track (size, height and timing can be changed) and can be saved as .srt, .vtt or
.txt. It can also start by itself for every file without subtitles.

## Translated subtitles

Press **Shift+S** or the button in the bar, and choose one of 82 languages. What is shown is translated: subtitles in the
film, a file beside it, or those made from speech, which are made first if there are none. Subtitles that are pictures
(as on DVD and Blu-ray) can't be translated.

It is done on your PC and nothing is sent anywhere; only the languages are downloaded, once: about 45 MB for the first
pair and 10 MB for each further language. Like recognizing, it starts where you are watching and runs ahead. The
original can be shown beneath, the result can be saved, and it can start by itself for every file with subtitles
(Preferences > Translate subtitles).

## Window, menu and keys

The layout, the menu and the keys follow PotPlayer's; the icons are its own. In a window the bars are always there. In full
screen they hide while a video plays, and come back when the mouse is moved to the top or bottom edge. A double click
plays or pauses, a single one does nothing, a right click shows the menu, and the middle button switches
between full screen and the size the window had.

All keys are listed under Preferences (F5) > Keys. The most used: Space, arrows (5 s; Ctrl 30 s; Shift 1 min), Up/Down or
the wheel for the volume, Enter for full screen, X/C/Z for the speed, D/F for single frames, [ and ] to repeat a part,
L/A for the next subtitles/sound, F6 for the playlist, F7 for the Control Panel (equalizer, colors, subtitles).
Media keys and Windows' own media controls work too. On keyboards for other scripts, the place of a letter counts.

Beyond playing: bookmarks (P; H lists them with the chapters), leaving out intros and endings ('), jumping to a time (G),
repeating a part or a subtitle (B), effects for picture and sound, 3D films, cropping, choosing the sound device, sorting
and saving playlists, and what happens when the playlist ends (Misc > When Playback Finished). What is on or off is
under Preferences > Playback settings. Effects stay until they are turned off or the player is closed. So do "Send
Played Files to Recycle Bin" and shutting down the PC, which are never on when the player starts.

Files longer than 3 minutes go on where they were left. Speed, delays, colors, size, rotation and the repeated part are
only for the file they were set in.

## Building

`libmpv-2.dll` is not in the sources (125 MB). Take it from `mpv-dev-x86_64-20261228-git-ec8b33a694.7z` of the build
above (SHA-256 of the archive: `dc3d2b71e8e854aa7f9b63f773145100dc62270824e915bda7300ef4e148f643`) and put it in
`player/bin/`. Then, in this folder:

```powershell
npx @tauri-apps/cli@2 build      # ..\target\release\tiny-player.exe and an installer
```

| | |
|---|---|
| `src/mpv.rs` | the part of libmpv's interface that is used |
| `src/video_window.rs` | the surface mpv draws on, beneath the page with the controls |
| `src/player.rs` | what the page can ask of mpv: only listed properties and commands |
| `src/previews.rs` | the small pictures over the seek bar, by an mpv of its own |
| `src/menu.rs` | the menus, which are real ones of Windows |
| `src/sound.rs`, `src/picture.rs` | the equalizer and the effects |
| `src/files.rs` | saving and sorting playlists, the Recycle Bin, showing files in their folder |
| `src/power.rs` | shutting down or sleeping when everything was played |
| `src/tap.rs` | the sound of a file for the recognizer, decoded by a second mpv |
| `src/subtitles.rs`, `src/coverage.rs` | recognizing ahead of the playback; which parts are done |
| `src/translation/` | translating: reading a track's lines, putting sentences together, the languages |
| `src/track.rs` | the subtitle tracks the player makes itself |
| `assets/translation.json` | the languages to translate, made by `tools/make_player_translation_catalog.py` |
| `ui/` | the controls: plain HTML, CSS and JavaScript modules, no build step |

`cargo test -p tiny-player` runs what needs no files; `tests/formats.rs`, `tests/speech.rs` and `tests/translation.rs` say how to run the rest.
With `TINY_PLAYER_SILENT` set, a debug build makes no sound; with `TINY_PLAYER_NO_POWER`, it only says that it would shut down the PC.

## License

GPL-3.0-or-later. The mpv build it comes with is under the GPL too; its source is at the links above.
TinyTranslate (`vendor/tinytranslate`) is under the Apache License 2.0.
