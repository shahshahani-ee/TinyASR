// What keys, buttons and menus do, with a note over the picture of what came of it.

import * as effects from "./effects.js";
import * as equalizer from "./equalizer.js";
import { isOn } from "./options.js";
import * as player from "./player.js";
import { folderOf, recent, toggleFavorite } from "./recent.js";
import { around } from "./room.js";
import { subtitlePosition } from "./subtitle-position.js";
import { clamp, clock, complain, invoke, nameOf, saved, toast } from "./util.js";

const VOLUME_MAX = 200;
export const ASPECTS = [["Default Display AR (Recommended)", "no"], ["4:3", "4:3"], ["16:9", "16:9"], ["16:10", "16:10"], ["1.85:1", "1.85"], ["2.35:1", "2.35"]];
const SHAPES_OF_FILMS = ["4:3", "16:9", "16:10", "1.85:1", "2.35:1"];
export const SHAPES = SHAPES_OF_FILMS.map((name) => [name, name.split(":").reduce((a, b) => a / b)]);
export const FONTS = ["sans-serif", "Segoe UI", "Arial", "Calibri", "Tahoma", "Verdana", "Georgia", "Times New Roman"];
const COLORS = ["brightness", "contrast", "saturation", "gamma", "hue"];
export const SPEEDS = [0.25, 0.5, 0.75, 1, 1.25, 1.5, 1.75, 2, 3, 4];

/** With nothing open, the last file is played, or one can be chosen. */
export function playPause() {
  if (!player.isPlaying()) return reopen();
  if (player.flag("eof-reached")) player.command("seek", 0, "absolute");
  player.toggle("pause");
}

export function reopen() {
  const last = player.text("path") ?? recent()[0];
  return last ? player.open([last]) : player.pickFiles();
}
export const stop = () => player.command("stop");
export const addSubtitles = () => invoke("add_track", { kind: "sub" }).catch(complain);
export const addSound = () => invoke("add_track", { kind: "audio" }).catch(complain);
export const windowButton = (button) => invoke("window_button", { button }).catch(complain);

export function favorite() {
  const path = player.text("path");
  if (path) toast(toggleFavorite(path) ? "Added to favorites" : "Removed from favorites");
}

export function favoriteFolder() {
  const folder = folderOf(player.text("path"));
  if (folder) toast(toggleFavorite(folder) ? "Folder added to favorites" : "Folder removed from favorites");
}

/** `part`: 0 is the start, 1 the end. */
export function seekTo(part) {
  const total = player.number("duration");
  if (total) player.command("seek", (part * total).toFixed(3), "absolute+exact");
}
export const nearEnd = () => { const total = player.number("duration"); if (total) seekTo(Math.max(0, 1 - 30 / total)); };

export function seekBy(seconds) {
  if (!player.isPlaying()) return;
  player.command("seek", seconds, isOn("keyframes") ? "relative+keyframes" : "relative+exact");
  const to = clamp((player.number("time-pos") ?? 0) + seconds, 0, player.number("duration") ?? Infinity);
  toast(`${seconds > 0 ? "+" : "−"}${Math.abs(seconds)} s   ${clock(to)}`);
}

/** To the next (1) or last (-1) picture that is stored whole. */
export const toKeyframe = (direction) => { if (player.isPlaying()) player.command("seek", direction, "relative+keyframes"); };

export function setVolume(volume) {
  const v = clamp(Math.round(volume), 0, VOLUME_MAX);
  player.set("volume", v);
  if (v && player.flag("mute")) player.set("mute", "no");
  saved.set("volume", v);
  toast(`Volume ${v}%`);
}
export const changeVolume = (by) => setVolume((player.number("volume") ?? 100) + by);

export function toggleMute() {
  toast(player.flag("mute") ? "Sound on" : "Muted");
  player.toggle("mute");
}

export function setSpeed(speed) {
  const s = clamp(Math.round(speed * 100) / 100, 0.1, 8);
  player.set("speed", s);
  toast(`Speed ${s}×`);
}
export const changeSpeed = (by) => setSpeed((player.number("speed") ?? 1) + by);

export function toggleFull(on = !document.body.classList.contains("full")) {
  document.body.classList.toggle("full", on);
  if (!on) player.set("keepaspect", "yes");
  invoke("fullscreen", { on }).catch(complain);
  document.dispatchEvent(new Event("full"));
}

/** Full screen without black bars, the picture pulled into shape; and back. */
export function toggleStretched() {
  const on = !document.body.classList.contains("full");
  player.set("keepaspect", on ? "no" : "yes");
  toggleFull(on);
}

/** "sub" or "audio": shows or plays the next track of the kind. */
export function nextTrack(type) {
  const tracks = player.tracks(type);
  if (!tracks.length) return toast(type === "sub" ? "There are no subtitles" : "There is no sound");
  const at = tracks.findIndex((t) => t.selected);
  const next = tracks[at + 1] ?? (type === "sub" ? null : tracks[0]);
  player.set(type === "sub" ? "sid" : "aid", next?.id ?? "no");
  toast(`${type === "sub" ? "Subtitles" : "Sound"}: ${next ? trackName(next) : "off"}`);
}

const languages = new Intl.DisplayNames(["en"], { type: "language", fallback: "code" });
export function trackName(track) {
  if (player.isFromSpeech(track)) return "From speech";
  if (player.isTranslation(track)) return "Translation";
  let language = "";
  try { language = track.lang && track.lang !== "und" ? languages.of(track.lang) : ""; } catch { /* not a language code */ }
  // the title of a file is only the end of its name
  const title = track.external && track.title ? (language ? "" : nameOf(track["external-filename"])) : track.title;
  return [...new Set([title, language])].filter(Boolean).join(", ") || `Track ${track.id}`;
}

/** The part that is repeated starts here. */
export function loopFrom() {
  if (!player.isPlaying()) return;
  const now = player.number("time-pos") ?? 0;
  if ((player.number("ab-loop-b") ?? Infinity) <= now) player.set("ab-loop-b", "no");
  player.set("ab-loop-a", now);
  toast(`A: ${clock(now)}`);
}
/** It ends here. */
export function loopTo() {
  if (!player.isPlaying()) return;
  const now = player.number("time-pos") ?? 0;
  if ((player.number("ab-loop-a") ?? 0) >= now) return toast("B has to be after A");
  if (player.number("ab-loop-a") === null) player.set("ab-loop-a", 0);
  player.set("ab-loop-b", now);
  toast(`B: ${clock(now)}`);
}
/** Moves the start (a), the end (b) or both of the repeated part. */
export function moveLoop(points, by) {
  const at = Object.fromEntries(["a", "b"].map((p) => [p, player.number(`ab-loop-${p}`)]));
  if (points.some((p) => at[p] === null)) return toast("There is no repeated part yet");
  for (const p of points) at[p] = clamp(at[p] + by, 0, player.number("duration") ?? Infinity);
  if (at.b !== null && at.a >= at.b) return toast("B has to be after A");
  for (const p of points) player.set(`ab-loop-${p}`, at[p].toFixed(3));
  toast(points.map((p) => `${p.toUpperCase()}: ${clock(at[p])}.${Math.floor((at[p] % 1) * 10)}`).join("   "));
}
export const resetLoop = (point) => player.set(`ab-loop-${point}`, "no");
export function loopSubtitle() {
  const [from, to] = [player.number("sub-start"), player.number("sub-end")];
  if (from === null || to === null) return toast("No subtitle is shown now");
  player.set("ab-loop-a", from);
  player.set("ab-loop-b", to);
  toast(`Repeats ${clock(from)} to ${clock(to)}`);
}
export function clearLoop() {
  player.set("ab-loop-a", "no");
  player.set("ab-loop-b", "no");
  toast("No longer repeats a part");
}

export function step(back = false) {
  player.command(back ? "frame-back-step" : "frame-step");
}

const REPEATS = [["Repeat off", "no", "no"], ["Repeats the playlist", "no", "inf"], ["Repeats this file", "inf", "no"]];
export function setRepeat([label, file, list]) {
  player.set("loop-file", file);
  player.set("loop-playlist", list);
  toast(label);
}
export const isRepeat = ([, file, list]) => (player.text("loop-file") === "inf") === (file === "inf") && (file === "inf" || (player.text("loop-playlist") === "inf") === (list === "inf"));
export const [NO_REPEAT, REPEAT_LIST, REPEAT_FILE] = REPEATS;
export const nextRepeat = () => setRepeat(REPEATS[(REPEATS.findIndex(isRepeat) + 1) % REPEATS.length]);

export const showInFolder = () => invoke("show_in_folder").catch(complain);
export function nextVideo() {
  const all = player.tracks("video");
  if (all.length > 1) player.set("vid", all[(all.findIndex((t) => t.selected) + 1) % all.length].id);
}

/** Of the film as it is, or of what is on the screen (`window`), with zoom and colors. */
export function screenshot(window = false) {
  if (!player.hasPicture()) return;
  player.command("screenshot", window === true ? "window" : isOn("picture-subtitles") ? "subtitles" : "video");
  toast("Picture saved in Pictures, Tiny Player");
}

export function setPictureFormat(format) {
  player.set("screenshot-format", format);
  saved.set("screenshot-format", format);
}
export const openPictures = () => invoke("open_pictures").catch(complain);

export async function copyFrame() {
  if (!player.hasPicture()) return;
  try {
    const picture = new Blob([await invoke("frame")], { type: "image/png" });
    await navigator.clipboard.write([new ClipboardItem({ "image/png": picture })]);
    toast("Picture copied");
  } catch (e) { complain(e); }
}
export function copyText(text, what) {
  if (text) navigator.clipboard.writeText(text).then(() => toast(`${what} copied`), complain);
}

export function subtitleDelay(by) {
  const delay = Math.round(((player.number("sub-delay") ?? 0) + by) * 10) / 10;
  player.set("sub-delay", delay);
  toast(delay ? `Subtitles ${Math.abs(delay)} s ${delay > 0 ? "later" : "earlier"}` : "Subtitles on time");
}

export function fitWindow(scale = 1) {
  const video = player.json("video-params");
  if (!video) return;
  const turned = (player.number("video-rotate") ?? 0) % 180 !== 0;
  const [width, height] = turned ? [video.dh, video.dw] : [video.dw, video.dh];
  invoke("fit_window", { width: width * scale, height: height * scale, around: around() }).catch(complain);
}

/** The height that goes with the picture, for the window's width now. */
export function fitToVideo() {
  const video = player.json("video-params");
  if (video) fitWindow(((innerWidth - around().width) * devicePixelRatio) / video.dw);
}

export function evenLoudness(on) {
  saved.set("even-loudness", on);
  equalizer.applySound();
}

export function toggleEqualizer() {
  equalizer.turnOn(!equalizer.isOn());
  toast(`Equalizer ${equalizer.isOn() ? "on" : "off"}`);
}

let applying = Promise.resolve();
/** Sets who decodes and the effects, one change after the other. */
export function applyPicture() {
  applying = applying.then(() => invoke("picture_filters", { onGraphicsCard: saved.get("hwdec", true), effects: effects.activeOf(effects.THREE_D, effects.PICTURE) }).catch(complain));
  return applying;
}

export function toggleHardware() {
  const on = !saved.get("hwdec", true);
  saved.set("hwdec", on);
  applyPicture();
}

// ---- the picture ----

export function togglePicture(name) {
  effects.toggleEffect(name);
  applyPicture();
  toast(`${effects.PICTURE[name]} ${effects.isActive(name) ? "on" : "off"}`);
}
export function setThreeD(name) {
  effects.choose(effects.THREE_D, name);
  applyPicture();
}
/** From off over by itself to always. */
export const DEINTERLACING = [["Auto", "auto"], ["Enabled", "yes"], ["Disabled", "no"]];
export function nextDeinterlacing() {
  const [label, value] = DEINTERLACING[(DEINTERLACING.findIndex(([, v]) => player.text("deinterlace") === v) + 1) % DEINTERLACING.length];
  player.set("deinterlace", value);
  toast(`Deinterlacing: ${label.toLowerCase()}`);
}

/** What mpv wants to cut the middle of the picture out in this shape (width / height). */
export function cropTo(shape) {
  const video = player.json("video-params");
  if (!video?.dw) return "";
  const now = video.dw / video.dh;
  const [width, height] = shape < now ? [video.w * (shape / now), video.h] : [video.w, video.h * (now / shape)];
  // colors are stored for two pixels at a time
  const [w, h] = [width, height].map((n) => Math.round(n / 2) * 2);
  return `${w}x${h}+${Math.floor((video.w - w) / 4) * 2}+${Math.floor((video.h - h) / 4) * 2}`;
}
export const setCrop = (shape) => player.set("video-crop", shape ? cropTo(shape) : "");

export function adjust(name, by) {
  const value = clamp((player.number(name) ?? 0) + by, -100, 100);
  player.set(name, value);
  toast(`${name[0].toUpperCase()}${name.slice(1)} ${value > 0 ? "+" : ""}${value}%`);
}
export function resetColors() {
  for (const name of COLORS) player.set(name, 0);
  toast("Default colors");
}

export function rotate() {
  const degrees = ((player.number("video-rotate") ?? 0) + 90) % 360;
  player.set("video-rotate", degrees);
  toast(`Turned by ${degrees}°`);
}

const ratio = (v) => (v === "no" ? -1 : v.includes(":") ? v.split(":").reduce((a, b) => a / b) : Number(v));
export function isAspect(v) {
  const now = player.number("video-aspect-override") ?? -1;
  return v === "no" ? now <= 0 : Math.abs(now - ratio(v)) < 0.01;
}
export function setAspect(v) {
  player.set("video-aspect-override", v);
  toast(`Aspect ratio: ${ASPECTS.find(([, value]) => value === v)[0]}`);
}
export const nextAspect = () => setAspect(ASPECTS[(ASPECTS.findIndex(([, v]) => isAspect(v)) + 1) % ASPECTS.length][1]);

export const zoom = (by) => player.set("video-zoom", ((player.number("video-zoom") ?? 0) + by).toFixed(3));
export const stretch = (axis, by) => player.set(`video-scale-${axis}`, clamp((player.number(`video-scale-${axis}`) ?? 1) + by, 0.2, 5).toFixed(3));
export const move = (axis, by) => player.set(`video-pan-${axis}`, clamp((player.number(`video-pan-${axis}`) ?? 0) + by, -1, 1).toFixed(3));
export function resetFrame() {
  for (const [name, value] of [["video-zoom", 0], ["video-scale-x", 1], ["video-scale-y", 1], ["video-pan-x", 0], ["video-pan-y", 0]]) player.set(name, value);
}

// ---- subtitles and sound ----

export function toggleSubtitles() {
  toast(player.flag("sub-visibility") ? "Subtitles hidden" : "Subtitles shown");
  player.toggle("sub-visibility");
}
export function subtitleSize(by) {
  const scale = clamp(Math.round(((player.number("sub-scale") ?? 1) + by) * 10) / 10, 0.3, 4);
  player.set("sub-scale", scale);
  saved.set("sub-scale", scale);
  toast(`Subtitles ${Math.round(scale * 100)}%`);
}
export function moveSubtitles(by) {
  subtitlePosition.move(by);
}
export function setFont(font) {
  player.set("sub-font", font);
  saved.set("sub-font", font);
}
/** Turns a property on or off, also for the next time. */
export function toggleSaved(name) {
  saved.set(name, player.flag(name) ? "no" : "yes");
  player.toggle(name);
}
/** Properties that are kept for the next start. */
export function setSaved(name, value) {
  player.set(name, value);
  saved.set(name, value);
}
/** For subtitles made for a film that ran at another speed. */
export function subtitlesMadeFor(rate) {
  const film = player.number("container-fps");
  if (!film) return toast("The speed of this film isn't known");
  player.set("sub-speed", rate ? rate / film : 1);
  toast(rate ? `Subtitles for ${rate} pictures per second` : "Subtitles at their own speed");
}
export const isMadeFor = (rate) => Math.abs((player.number("sub-speed") ?? 1) - rate / (player.number("container-fps") || Infinity)) < 0.0005;
export const subtitlesOnTime = () => subtitleDelay(-(player.number("sub-delay") ?? 0));

export function soundDelay(by) {
  const delay = Math.round(((player.number("audio-delay") ?? 0) + by) * 100) / 100;
  player.set("audio-delay", delay);
  toast(delay ? `Sound ${Math.abs(delay)} s ${delay > 0 ? "later" : "earlier"}` : "Sound on time");
}
export function toggleSound(name) {
  effects.toggleEffect(name);
  equalizer.applySound();
  toast(`${effects.SOUND[name]} ${effects.isActive(name) ? "on" : "off"}`);
}
export function setChannel(name) {
  effects.choose(effects.CHANNELS, name);
  equalizer.applySound();
}
export const toggleEven = () => {
  evenLoudness(!saved.get("even-loudness", false));
  toast(`Normalizer ${saved.get("even-loudness", false) ? "on" : "off"}`);
};
export const soundOnTime = () => soundDelay(-(player.number("audio-delay") ?? 0));
