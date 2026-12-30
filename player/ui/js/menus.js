// The menus, with the entries of PotPlayer's in its order. They are menus of Windows, so they may reach out of the window.

import * as act from "./actions.js";
import { isShown as isControlShown, toggleControl } from "./control-panel.js";
import { openDialog } from "./dialog.js";
import * as equalizer from "./equalizer.js";
import { MODES, cycleTop, setTop, topMode } from "./on-top.js";
import * as player from "./player.js";
import { isShown as isListShown, togglePlaylist } from "./playlist.js";
import * as recent from "./recent.js";
import * as speech from "./speech.js";
import { subtitlePosition } from "./subtitle-position.js";
import * as translation from "./translation.js";
import { clock, complain, invoke, listen, nameOf, saved } from "./util.js";

const LONGEST = 70; // characters of a name in a menu
/** What the entries of the menu shown last do, by their number. */
let actions = [];
let open = false;
export const isMenuOpen = () => open;

const LINE = "-";
/** `key` is only shown; what keys do is in keys.js. `on`: with a check mark when true. */
const item = (label, key, run, { on, off = false } = {}) => ({ label, key, run, on, off });
const sub = (label, items, off = false) => ({ label, items, off });
const short = (text) => (text.length > LONGEST ? `${text.slice(0, LONGEST - 1)}…` : text);

/** As src/menu.rs wants it; `does` collects what the entries do. */
function toWindows(entry, does) {
  if (entry === LINE) return {};
  // & would underline the next letter
  const text = short(entry.label).replaceAll("&", "&&");
  const enabled = !entry.off;
  if (entry.items) return { text, enabled, items: entry.items.filter(Boolean).map((e) => toWindows(e, does)) };
  const id = does.push(entry.run) - 1;
  return { text: entry.key ? `${text}\t${entry.key}` : text, id, enabled, checked: entry.on };
}

export async function popUp(entries) {
  // over another one, Windows shows none
  if (open) return;
  open = true;
  const does = [];
  const all = entries.filter(Boolean).map((e) => toWindows(e, does));
  actions = does;
  await invoke("popup_menu", { entries: all }).catch(complain);
  open = false;
}

export const startMenus = () => listen("menu", (id) => actions[id]?.());

const files = (paths) => paths.map((path) => item(nameOf(path) || path, "", () => player.open([path])));
const near = (name, value) => Math.abs((player.number(name) ?? 0) - value) < 0.005;

function opening() {
  const on = player.isPlaying();
  const last = recent.recent()[0];
  return [item("Open File(s)...", "Ctrl+O", () => player.pickFiles()), item("Open URL...", "Ctrl+U", () => openDialog("address")), item("Open Folder...", "F2", player.pickFolder), LINE,
    item("Load Subtitle...", "Alt+O", act.addSubtitles, { off: !on }), item("Load External Audio...", "", act.addSound, { off: !on }), LINE,
    item("Reopen Current/Last Item", "Ctrl+Y", act.reopen, { off: !last })];
}

function favorites() {
  const [all, latest, path] = [recent.favorites(), recent.recent(), player.text("path")];
  return [item("Add Current Item to Favorites", "Alt+Insert", act.favorite, { off: !path, on: path ? all.includes(path) : undefined }), item("Remove All Favorites", "", recent.forgetFavorites, { off: !all.length }),
    all.length ? LINE : null, ...files(all), latest.length ? LINE : null, ...files(latest), latest.length ? item("Clear Recent Items", "", recent.forgetRecent) : null];
}

export const chapters = () => player.json("chapter-list", []).map((c, i) =>
  item(`${clock(c.time)}  ${c.title || `Chapter ${i + 1}`}`, "", () => player.set("chapter", i), { on: player.number("chapter") === i }));

const jumps = () => [item("Previous frame", "D", () => act.step(true)), item("Next frame", "F", () => act.step()), LINE,
  item("5 Sec. Backward", "Left", () => act.seekBy(-5)), item("5 Sec. Forward", "Right", () => act.seekBy(5)), item("30 Sec. Backward", "Ctrl+Left", () => act.seekBy(-30)), item("30 Sec. Forward", "Ctrl+Right", () => act.seekBy(30)),
  item("1 Min. Backward", "Shift+Left", () => act.seekBy(-60)), item("1 Min. Forward", "Shift+Right", () => act.seekBy(60)), item("5 Min. Backward", "Ctrl+Alt+Left", () => act.seekBy(-300)), item("5 Min. Forward", "Ctrl+Alt+Right", () => act.seekBy(300)), LINE,
  item("Starting point", "BackSpace", () => act.seekTo(0)), item("Middle point", "Ctrl+BackSpace", () => act.seekTo(0.5)), item("30 Sec. before ending", "Shift+BackSpace", act.nearEnd), LINE,
  item("Previous subtitle position", "Home", () => player.command("sub-seek", -1)), item("Next subtitle position", "End", () => player.command("sub-seek", 1))];

function playback() {
  const [one, all] = [player.text("loop-file") === "inf", player.text("loop-playlist") === "inf"];
  const repeat = (file, list) => () => { player.set("loop-file", file); player.set("loop-playlist", list); };
  const marks = chapters();
  return [item("Play/Pause Playback", "Space", act.playPause), LINE, item("Play Previous Item", "PgUp", () => player.command("playlist-prev")), item("Play Next Item", "PgDn", () => player.command("playlist-next")), LINE,
    sub("Chapter/Bookmark", marks, !marks.length), sub("Jump (to)", jumps()),
    sub("Speed", [item("Default", "Z", () => act.setSpeed(1)), item("Decrease speed", "X", () => act.changeSpeed(-0.1)), item("Increase speed", "C", () => act.changeSpeed(0.1)), LINE, ...act.SPEEDS.map((s) => item(`${s}x`, "", () => act.setSpeed(s), { on: near("speed", s) }))]),
    LINE, sub("A-B Repeat", [item("Set Starting Point (A)", "[", act.loopFrom), item("Set Ending Point (B)", "]", act.loopTo), item("Stop A-B Section Repeat", "\\", act.clearLoop, { off: player.number("ab-loop-a") === null })]),
    sub("Repeat Playback", [item("Disable", "", repeat("no", "no"), { on: !one && !all }), item("Enable: Repeat playlist", "", repeat("no", "inf"), { on: all && !one }), item("Enable: Repeat playing item", "", repeat("inf", "no"), { on: one })])];
}

const trackItems = (type, property) => player.tracks(type).map((t) => item(act.trackName(t), "", () => player.set(property, t.id), { on: t.selected }));
const subtitleTracks = () => [item("Off", "", () => player.set("sid", "no"), { on: !player.tracks("sub").some((t) => t.selected) }), ...trackItems("sub", "sid")];

export const streams = () => [sub("Audio", trackItems("audio", "aid"), !player.tracks("audio").length), sub("Subtitles", subtitleTracks()), player.tracks("video").length > 1 ? sub("Video", trackItems("video", "vid")) : null];

function subtitles() {
  const running = speech.isRunning();
  const translating = translation.isOn();
  return [sub("Add/Select Subtitles", [item("Load Subtitle...", "Alt+O", act.addSubtitles), item("Cycle Subtitle", "Alt+L", () => act.nextTrack("sub")), LINE, ...subtitleTracks()]),
    item("Show/Hide Subtitles", "Alt+H", act.toggleSubtitles, { on: player.flag("sub-visibility") }), LINE,
    sub("Subtitles from Speech", [item(running ? "Stop" : "Start", "S", running ? speech.stop : speech.start), item("Settings and Language...", "", () => openDialog("speech")), item("Save as File...", "", speech.save, { off: !speech.hasText() })]),
    sub("Translate Subtitles", [item(translating ? "Stop" : "Start", "Shift+S", translation.toggle), item("Settings and Language...", "", () => openDialog("translation")), item("Show the Original Too", "", translation.toggleBoth, { on: translation.showsBoth() }), item("Save as File...", "", translation.save, { off: !translation.hasText() })]), LINE,
    sub("Subtitle Style", [item("Use Bold Font", "Alt+B", () => act.toggleSaved("sub-bold"), { on: player.flag("sub-bold") }), item("Increase Font Size", "Alt+PgUp", () => act.subtitleSize(0.1)), item("Decrease Font Size", "Alt+PgDn", () => act.subtitleSize(-0.1)), sub("Font", fonts()), LINE,
      item("Default Position", "Alt+Home", () => subtitlePosition.move(100)), item("Move Up", "Alt+Up", () => subtitlePosition.move(-2)), item("Move Down", "Alt+Down", () => subtitlePosition.move(2))]),
    sub("Subtitle Sync", [item("Increase Subtitle Sync by 0.5 Sec.", ".", () => act.subtitleDelay(0.5)), item("Decrease Subtitle Sync by 0.5 Sec.", ",", () => act.subtitleDelay(-0.5)), item("Default Subtitle Sync", "/", act.subtitlesOnTime)])];
}

export const fonts = () => act.FONTS.map((font) => item(font, "", () => act.setFont(font), { on: player.text("sub-font") === font }));

function video() {
  const turned = player.number("video-rotate") ?? 0;
  const pairs = [["Brightness", "brightness", "W", "E"], ["Contrast", "contrast", "R", "T"], ["Saturation", "saturation", "Y", "U"], ["Hue", "hue", "I", "O"]];
  const several = player.tracks("video").length > 1;
  return [several ? sub("Select Video Stream", trackItems("video", "vid")) : null, several ? LINE : null,
    item("Decode on the Graphics Card (H/W)", "", act.toggleHardware, { on: saved.get("hwdec", true) }), item("Deinterlacing", "Ctrl+I", () => player.toggle("deinterlace"), { on: player.flag("deinterlace") }),
    sub("Screen Rotation", [item("Cycle Screen Rotation", "Alt+K", act.rotate), LINE, ...[0, 90, 180, 270].map((d) => item(d ? `${d} degrees Rotation` : "Do nothing", "", () => player.set("video-rotate", d), { on: turned === d }))]),
    item("Save Current Source Frame", "Ctrl+E", act.screenshot), LINE, item("Default Colors", "Q", act.resetColors),
    ...pairs.flatMap(([label, name, less, more]) => [item(`Decrease ${label} by 1%`, less, () => act.adjust(name, -1)), item(`Increase ${label} by 1%`, more, () => act.adjust(name, 1))])];
}

export const presets = () => Object.keys(equalizer.PRESETS).map((name) => item(name, "", () => equalizer.setGains(equalizer.PRESETS[name]), { on: equalizer.presetName() === name }));

function audio() {
  const even = saved.get("even-loudness", false);
  return [sub("Select Audio Stream", [item("Cycle Audio Stream", "A", () => act.nextTrack("audio")), item("Load External Audio...", "", act.addSound), LINE, ...trackItems("audio", "aid")], !player.isPlaying()), LINE,
    item("Increase Volume", "Up", () => act.changeVolume(5)), item("Decrease Volume", "Down", () => act.changeVolume(-5)), item("Mute", "M", act.toggleMute, { on: player.flag("mute") }), LINE,
    item("Use Equalizer", "Shift+E", act.toggleEqualizer, { on: equalizer.isOn() }), sub("Equalizer Presets", presets()), item("Even Out Loud and Quiet", "", () => act.evenLoudness(!even), { on: even }), LINE,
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

const misc = () => [sub("Stay on Top", [item("Cycle Stay on Top", "Ctrl+T", cycleTop), LINE, ...Object.entries(MODES).map(([mode, label]) => item(label, "", () => setTop(mode), { on: topMode() === mode }))])];

export function mainMenu() {
  const off = !player.isPlaying();
  const full = document.body.classList.contains("full");
  return [item("Open File(s)...", "F3", () => player.pickFiles()), sub("Open", opening()), sub("Album/Favorites", favorites()), item("Close Playback", "F4", act.stop, { off }), LINE,
    sub("Playback", playback(), off), sub("Subtitles", subtitles(), off), sub("Video", video(), off), sub("Audio", audio()), sub("Misc", misc()), LINE,
    sub("Frame Size", frameSize(), off), sub("Aspect Ratio", aspects(), off), sub("Window Size", windowSize()), item("Fullscreen (Keep AR)", "Enter", () => act.toggleFull(), { on: full }), item("Fullscreen (Stretch)", "Ctrl+Enter", act.toggleStretched), LINE,
    item("Preferences...", "F5", () => openDialog("preferences")), item("Playlist...", "F6", () => togglePlaylist(), { on: isListShown() }), item("Control Panel...", "F7", () => toggleControl(), { on: isControlShown() }),
    item("Playback/System Info...", "Ctrl+F1", () => openDialog("information")), item("About...", "F1", () => openDialog("about")), LINE, item("Exit", "Alt+F4", () => act.windowButton("close"))];
}
