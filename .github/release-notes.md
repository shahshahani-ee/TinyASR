For 64-bit Windows 10 and 11.

| Download | |
|---|---|
| **TinyASR_…_x64-setup.exe** | Speech to text on your own PC: from the microphone, from other apps, or from files |
| **TinyPlayer_…_x64-setup.exe** | Video player that can write subtitles from speech while it plays, and translate subtitles into 82 languages |

**New in Tiny Player 0.1.3:** many more of the options known from PotPlayer. Bookmarks (P), skipping intros and endings ('), jumping to a time (G), finer A-B repeat (B), opening, saving and sorting playlists; effects for picture and sound, 3D films, cropping, choosing the sound device; and closing, sleeping or shutting down when the playlist ends. All of them are in the right-click menu. TinyASR is unchanged.

The two work independently of each other; install either or both. Languages are downloaded when you first choose them: 30–40 MB each for speech, about 45 MB for the first translation and 10 MB for each further language. After that, no internet connection is needed, and neither audio nor subtitles leave your PC.

**Windows may warn you** that the publisher is unknown, because the installers are not signed. Choose *More info*, then *Run anyway*. To check a download first, compare the output of `Get-FileHash <file>` with `SHA256SUMS.txt`.

Tiny Notes for Android is in the sources, but not part of this release.

Licensed under GPL-3.0-or-later. Subtitles are translated by [TinyTranslate](https://github.com/dkaraush/tinytranslate) (Apache-2.0). Tiny Player includes libmpv with FFmpeg, unchanged, from [zhongfly/mpv-winbuild](https://github.com/zhongfly/mpv-winbuild) (build `20261228-git-ec8b33a694`); sources: [mpv](https://github.com/mpv-player/mpv), [FFmpeg](https://github.com/FFmpeg/FFmpeg).
