// The menus, with the entries of PotPlayer's in its order. They are menus of Windows, so they may reach out of the window.

import * as act from "./actions.js";
import { isShown as isControlShown, toggleControl } from "./control-panel.js";
import { openDialog } from "./dialog.js";
import * as effects from "./effects.js";
import * as equalizer from "./equalizer.js";
import * as finished from "./finished.js";
import { LINE, item, sub } from "./menu-parts.js";
import { option, playback } from "./menu-playback.js";
import { MODES, cycleTop, setTop, topMode } from "./on-top.js";
import * as player from "./player.js";
import { isShown as isListShown, togglePlaylist } from "./playlist.js";
import * as recent from "./recent.js";
import * as speech from "./speech.js";
import { subtitlePosition } from "./subtitle-position.js";
import * as translation from "./translation.js";
import { nameOf, saved } from "./util.js";

const files = (paths) => paths.map((path) => item(nameOf(path) || path, "", () => player.open([path])));

function opening() {
  const on = player.isPlaying();
  const last = recent.recent()[0];
  return [item("Open File(s)...", "Ctrl+O", () => player.pickFiles()), item("Open URL...", "Ctrl+U", () => openDialog("address")), item("Open Folder...", "F2", () => player.pickFolder()), LINE,
    item("Load Subtitle...", "Alt+O", act.addSubtitles, { off: !on }), item("Load External Audio...", "", act.addSound, { off: !on }), LINE,
    item("Reopen Current/Last Item", "Ctrl+Y", act.reopen, { off: !last })];
}

function favorites() {
  const [all, latest, path] = [recent.favorites(), recent.recent(), player.text("path")];
  return [item("Add Current Item to Favorites", "Alt+Insert", act.favorite, { off: !path, on: path ? all.includes(path) : undefined }), item("Add Current Folder to Favorites", "Ctrl+Insert", act.favoriteFolder, { off: !recent.folderOf(path), on: path ? all.includes(recent.folderOf(path)) : undefined }), item("Remove All Favorites", "", recent.forgetFavorites, { off: !all.length }),
    all.length ? LINE : null, ...files(all), latest.length ? LINE : null, ...files(latest), latest.length ? item("Clear Recent Items", "", recent.forgetRecent) : null];
}

/** One of several values of a property, which is kept for the next start. */
const choice = (label, name, value) => item(label, "", () => act.setSaved(name, value), { on: player.text(name) === value });
const trackItems = (type, property) => player.tracks(type).map((t) => item(act.trackName(t), "", () => player.set(property, t.id), { on: t.selected }));
const subtitleTracks = () => [item("Off", "", () => player.set("sid", "no"), { on: !player.tracks("sub").some((t) => t.selected) }), ...trackItems("sub", "sid")];

export const streams = () => [sub("Audio", trackItems("audio", "aid"), !player.tracks("audio").length), sub("Subtitles", subtitleTracks()), player.tracks("video").length > 1 ? sub("Video", trackItems("video", "vid")) : null];

const RATES = [23.976, 24, 25, 29.97, 30];
function subtitles() {
  const running = speech.isRunning();
  const translating = translation.isOn();
  const boxed = player.text("sub-border-style") === "opaque-box";
  const own = player.text("sub-ass-override") === "force";
  return [sub("Add/Select Subtitles", [item("Load Subtitle...", "Alt+O", act.addSubtitles), item("Cycle Subtitle", "Alt+L", () => act.nextTrack("sub")), LINE, ...subtitleTracks()]),
    item("Show/Hide Subtitles", "Alt+H", act.toggleSubtitles, { on: player.flag("sub-visibility") }), LINE,
    sub("Subtitles from Speech", [item(running ? "Stop" : "Start", "S", running ? speech.stop : speech.start), item("Settings and Language...", "", () => openDialog("speech")), item("Save as File...", "", speech.save, { off: !speech.hasText() })]),
    sub("Translate Subtitles", [item(translating ? "Stop" : "Start", "Shift+S", translation.toggle), item("Settings and Language...", "", () => openDialog("translation")), item("Show the Original Too", "", translation.toggleBoth, { on: translation.showsBoth() }), item("Save as File...", "", translation.save, { off: !translation.hasText() })]), LINE,
    sub("Subtitle Style", [item("Use Bold Font", "Alt+B", () => act.toggleSaved("sub-bold"), { on: player.flag("sub-bold") }), item("Increase Font Size", "Alt+PgUp", () => act.subtitleSize(0.1)), item("Decrease Font Size", "Alt+PgDn", () => act.subtitleSize(-0.1)), sub("Font", fonts()), LINE,
      choice("Align Left", "sub-align-x", "left"), choice("Align Center", "sub-align-x", "center"), choice("Align Right", "sub-align-x", "right"), LINE,
      item("Default Position", "Alt+Home", () => subtitlePosition.move(100)), item("Move Up", "Alt+Up", () => subtitlePosition.move(-2)), item("Move Down", "Alt+Down", () => subtitlePosition.move(2)), LINE,
      item("Increase Letter Spacing", "", () => act.setSaved("sub-spacing", (player.number("sub-spacing") ?? 0) + 1)), item("Decrease Letter Spacing", "", () => act.setSaved("sub-spacing", (player.number("sub-spacing") ?? 0) - 1)), LINE,
      item("Use Opaque Box", "", () => act.setSaved("sub-border-style", boxed ? "outline-and-shadow" : "opaque-box"), { on: boxed }), item("Use This Style for Styled Subtitles Too (ASS)", "", () => act.setSaved("sub-ass-override", own ? "scale" : "force"), { on: own })]),
    sub("Subtitle Sync", [item("Increase Subtitle Sync by 0.5 Sec.", ".", () => act.subtitleDelay(0.5)), item("Decrease Subtitle Sync by 0.5 Sec.", ",", () => act.subtitleDelay(-0.5)), item("Default Subtitle Sync", "/", act.subtitlesOnTime), LINE,
      sub("Made for a Film with", [item("The Same Speed", "", () => act.subtitlesMadeFor(0), { on: player.number("sub-speed") === 1 }), ...RATES.map((rate) => item(`${rate} FPS`, "", () => act.subtitlesMadeFor(rate), { on: player.number("sub-speed") !== 1 && act.isMadeFor(rate) }))])]),
    item("Copy Current Subtitle to Clipboard", "", () => act.copyText(player.text("sub-text"), "Subtitle"), { off: !player.text("sub-text") })];
}

export const fonts = () => act.FONTS.map((font) => item(font, "", () => act.setFont(font), { on: player.text("sub-font") === font }));

function video() {
  const turned = player.number("video-rotate") ?? 0;
  const pairs = [["Brightness", "brightness", "W", "E"], ["Contrast", "contrast", "R", "T"], ["Saturation", "saturation", "Y", "U"], ["Hue", "hue", "I", "O"]];
  const several = player.tracks("video").length > 1;
  return [several ? sub("Select Video Stream", [item("Cycle Video Stream", "Alt+V", act.nextVideo), LINE, ...trackItems("video", "vid")]) : null, several ? LINE : null, sub("3D Video Mode", threeD()),
    item("Decode on the Graphics Card (H/W)", "", act.toggleHardware, { on: saved.get("hwdec", true) }), 
    sub("Deinterlacing", [item("Cycle Deinterlacing Mode", "Ctrl+I", act.nextDeinterlacing), LINE, ...act.DEINTERLACING.map(([label, value]) => item(label, "", () => player.set("deinterlace", value), { on: player.text("deinterlace") === value }))]), sub("Crop", crops()),
    sub("Video Effects", [...names(effects.PICTURE, PICTURE_KEYS).map(([name, label, key]) => item(label, key, () => act.togglePicture(name), { on: effects.isActive(name) })), item("Deband", "", () => player.toggle("deband"), { on: player.flag("deband") })]),
    sub("Screen Rotation", [item("Cycle Screen Rotation", "Alt+K", act.rotate), LINE, ...[0, 90, 180, 270].map((d) => item(d ? `${d} degrees Rotation` : "Do nothing", "", () => player.set("video-rotate", d), { on: turned === d }))]),
    sub("Video Capture", captures()), LINE, item("Default Colors", "Q", act.resetColors),
    ...pairs.flatMap(([label, name, less, more]) => [item(`Decrease ${label} by 1%`, less, () => act.adjust(name, -1)), item(`Increase ${label} by 1%`, more, () => act.adjust(name, 1))])];
}

export const presets = () => Object.keys(equalizer.PRESETS).map((name) => item(name, "", () => equalizer.setGains(equalizer.PRESETS[name]), { on: equalizer.presetName() === name }));

function audio() {
  return [sub("Select Audio Stream", [item("Cycle Audio Stream", "A", () => act.nextTrack("audio")), item("Load External Audio...", "", act.addSound), LINE, ...trackItems("audio", "aid"), LINE,
      item("Both Channels", "", () => act.setChannel(null), { on: !effects.activeOf(effects.CHANNELS).length }), ...names(effects.CHANNELS).map(([name, label]) => item(label, "", () => act.setChannel(name), { on: effects.isActive(name) }))], !player.isPlaying()),
    sub("Audio Output Device", devices()), sub("Output Speakers", SPEAKERS.map(([label, value]) => choice(label, "audio-channels", value))), LINE,
    item("Increase Volume", "Up", () => act.changeVolume(5)), item("Decrease Volume", "Down", () => act.changeVolume(-5)), item("Mute", "M", act.toggleMute, { on: player.flag("mute") }), LINE,
    item("Use Equalizer", "Shift+E", act.toggleEqualizer, { on: equalizer.isOn() }), sub("Equalizer Presets", presets()), LINE,
    sub("Audio Effects", [item("Normalizer (Evens Out Loud and Quiet)", "Shift+N", act.toggleEven, { on: saved.get("even-loudness", false) }), ...names(effects.SOUND, SOUND_KEYS).map(([name, label, key]) => item(label, key, () => act.toggleSound(name), { on: effects.isActive(name) }))]),
    sub("Audio Sync", [item("Decrease audio sync by 0.05 Sec.", "Shift+,", () => act.soundDelay(-0.05)), item("Increase audio sync by 0.05 Sec.", "Shift+.", () => act.soundDelay(0.05)), item("Default Audio Sync", "Shift+/", act.soundOnTime)])];
}

const frameSize = () => [item("Default Size", "Numpad 5", act.resetFrame), LINE, item("Zoom In", "Numpad 9", () => act.zoom(0.05)), item("Zoom Out", "Numpad 1", () => act.zoom(-0.05)),
  item("Stretch Horizontally", "Numpad 6", () => act.stretch("x", 0.02)), item("Compress Horizontally", "Numpad 4", () => act.stretch("x", -0.02)), item("Stretch Vertically", "Numpad 8", () => act.stretch("y", 0.02)), item("Compress Vertically", "Numpad 2", () => act.stretch("y", -0.02)), LINE,
  item("Move Right", "Ctrl+Numpad 6", () => act.move("x", 0.01)), item("Move Left", "Ctrl+Numpad 4", () => act.move("x", -0.01)), item("Move Up", "Ctrl+Numpad 8", () => act.move("y", -0.01)), item("Move Down", "Ctrl+Numpad 2", () => act.move("y", 0.01))];

export function aspects() {
  const keeps = player.flag("keepaspect");
  const fills = (player.number("panscan") ?? 0) > 0;
  const how = (keep, fill) => () => { player.set("keepaspect", keep); player.set("panscan", fill); };
  return [item("Keep Aspect Ratio (Recommended)", "", how("yes", 0), { on: keeps && !fills }), item("Stretch by Keeping Aspect Ratio", "", how("yes", 1), { on: keeps && fills }), item("Stretch", "", how("no", 0), { on: !keeps }), LINE,
    item("Cycle Aspect Ratio", "Ctrl+F6", act.nextAspect), ...act.ASPECTS.map(([label, v]) => item(label, "", () => act.setAspect(v), { on: act.isAspect(v) }))];
}

const windowSize = () => [item("Minimize", "", () => act.windowButton("minimize")), LINE, ...[[0.5, "1"], [1, "2"], [1.5, "3"], [2, "4"]].map(([s, key]) => item(`${s.toFixed(1)}x video output size`, key, () => act.fitWindow(s), { off: !player.hasVideo() })),
  item("Fit to video aspect ratio", "8", act.fitToVideo, { off: !player.hasVideo() }), LINE, item("Maximize / Restore", "6", () => act.windowButton("maximize"))];

const AT_END = () => Object.entries(finished.ACTIONS).map(([name, label]) => item(label, "", () => finished.setFinishedAction(name), { on: finished.finishedAction() === name }));
const OPENED = [["Play Only the Selected Files", "no"], ["Add Files of the Same Kind in the Folder", "same"], ["Add All Media Files in the Folder", "filter"]];

const misc = () => [sub("Stay on Top", [item("Cycle Stay on Top", "Ctrl+T", cycleTop), LINE, ...Object.entries(MODES).map(([mode, label]) => item(label, "", () => setTop(mode), { on: topMode() === mode }))]),
  sub("When Playback Finished", [item("Cycle Playback Finished Action", "Ctrl+Alt+A", finished.nextFinishedAction), LINE, ...AT_END()]),
  sub("When Files Opened", OPENED.map(([label, value]) => choice(label, "autocreate-playlist", value))), LINE,
  item("Copy Current Item's Name to Clipboard", "", () => act.copyText(nameOf(player.text("path")), "Name"), { off: !player.text("path") }), item("Copy Current Item's Path to Clipboard", "", () => act.copyText(player.text("path"), "Path"), { off: !player.text("path") }), item("Show Current Item in Its Folder", "", act.showInFolder, { off: !recent.folderOf(player.text("path")) })];

const names = (group, key = {}) => Object.entries(group).map(([name, label]) => [name, label, key[name]]);
const PICTURE_KEYS = { "flip-vertical": "Ctrl+P", "flip-horizontal": "Ctrl+Z", soften: "Ctrl+B", sharpen: "Ctrl+R", deblock: "Ctrl+H", denoise: "Ctrl+N", "auto-levels": "Ctrl+L" };
const SOUND_KEYS = { crystality: "Shift+C", "noise-reduction": "Shift+D", reverb: "Shift+R", "voice-removal": "Shift+V", "voice-emphasis": "Shift+A", "swap-channels": "Shift+T" };

export const threeD = () => [item("Disable 3D Video Mode", "", () => act.setThreeD(null), { on: !effects.activeOf(effects.THREE_D).length }), LINE, ...names(effects.THREE_D).map(([name, label]) => item(label, "", () => act.setThreeD(name), { on: effects.isActive(name) }))];

function crops() {
  const now = player.text("video-crop") ?? "";
  return [item("Do Nothing", "", () => act.setCrop(null), { on: !now }), ...act.SHAPES.map(([label, shape]) => item(`${label} Cropping`, "", () => act.setCrop(shape), { on: !!now && now === act.cropTo(shape) }))];
}

export const captures = () => [item("Copy Current Source Frame to Clipboard", "Ctrl+C", act.copyFrame, { off: !player.hasPicture() }), item("Save Current Source Frame", "Ctrl+E", () => act.screenshot(), { off: !player.hasPicture() }), item("Save Current Screen Frame", "Ctrl+Alt+E", () => act.screenshot(true), { off: !player.hasPicture() }), LINE,
  item("Save Images in JPEG Format", "", () => act.setPictureFormat("jpg"), { on: player.text("screenshot-format") === "jpg" }), item("Save Images in PNG Format", "", () => act.setPictureFormat("png"), { on: player.text("screenshot-format") === "png" }), option("picture-subtitles"), LINE, item("Open Image Storage Folder", "", act.openPictures)];

const SPEAKERS = [["Same as the File", "auto-safe"], ["Stereo", "stereo"], ["Mono", "mono"], ["4.0", "4.0"], ["5.1", "5.1"], ["7.1", "7.1"]];
const devices = () => player.json("audio-device-list", []).map((d) => choice(d.name === "auto" ? "Default Audio Device (Recommended)" : d.description || d.name, "audio-device", d.name));

export function mainMenu() {
  const off = !player.isPlaying();
  const full = document.body.classList.contains("full");
  return [item("Open File(s)...", "F3", () => player.pickFiles()), sub("Open", opening()), sub("Album/Favorites", favorites()), item("Close Playback", "F4", act.stop, { off }), LINE,
    sub("Playback", playback()), sub("Subtitles", subtitles(), off), sub("Video", video(), off), sub("Audio", audio()), sub("Misc", misc()), LINE,
    sub("Frame Size", frameSize(), off), sub("Aspect Ratio", aspects(), off), sub("Window Size", windowSize()), item("Fullscreen (Keep AR)", "Enter", () => act.toggleFull(), { on: full }), item("Fullscreen (Stretch)", "Ctrl+Enter", act.toggleStretched), LINE,
    item("Preferences...", "F5", () => openDialog("preferences")), item("Playlist...", "F6", () => togglePlaylist(), { on: isListShown() }), item("Control Panel...", "F7", () => toggleControl(), { on: isControlShown() }),
    item("Playback/System Info...", "Ctrl+F1", () => openDialog("information")), item("About...", "F1", () => openDialog("about")), LINE, item("Exit", "Alt+F4", () => act.windowButton("close"))];
}
