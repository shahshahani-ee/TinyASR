// The player's page: the controls over the picture, and what the mouse does to it.

import * as act from "./actions.js";
import { startControl } from "./control-panel.js";
import { isOpen, startDialog } from "./dialog.js";
import { applySound } from "./equalizer.js";
import { startKeys } from "./keys.js";
import { isMenuOpen, popUp, startMenus } from "./menu-parts.js";
import { mainMenu, streams } from "./menus.js";
import { startFinished } from "./finished.js";
import { applyOptions } from "./options.js";
import { startOnTop } from "./on-top.js";
import { addAllPages, kind } from "./pages.js";
import * as player from "./player.js";
import { startPlaylist } from "./playlist.js";
import * as recent from "./recent.js";
import { startRoom } from "./room.js";
import { isSeeking, startSeekbar } from "./seekbar.js";
import { resetSkip, startSkip } from "./skip.js";
import * as speech from "./speech.js";
import { subtitlePosition } from "./subtitle-position.js";
import * as translation from "./translation.js";
import { startWaiting } from "./waiting.js";
import { $, clock, clockLong, complain, invoke, listen, nameOf, saved, setIcon, toast } from "./util.js";

const REST = 2500; // ms without the mouse until the controls go
const EDGE = { top: 40, bottom: 70 }; // px where the mouse brings the controls
const DRAG = 5; // px
const RESUMED = 5; // s

const body = document.body;
let resting;
let atEdge = false;
let fitted = false;
let opening = "";

// ---- controls that come and go ----

/** A video is running in full screen: nothing but it is to be seen. The next file being opened doesn't change that. */
const isWatching = () => body.classList.contains("full") && player.isPlaying() && !player.flag("pause") && (player.hasVideo() || !!opening);

/** In use, wherever the mouse is. */
const isInUse = () => isOpen() || isMenuOpen() || isSeeking() || !!document.querySelector("#bar:active, :is(#bar, #top) :focus-visible");

function showControls(show) {
  body.classList.toggle("controls", show);
  subtitlePosition.cover(show && player.isPlaying());
}

function rest() {
  if (isWatching() && isInUse()) return wake();
  if (!isWatching()) return;
  atEdge = false;
  body.classList.remove("awake");
  showControls(false);
}

/** The mouse pointer is seen for a while; the controls too, if the mouse is where they are. */
function wake() {
  body.classList.add("awake");
  if (!isWatching() || atEdge) showControls(true);
  else if (!isInUse()) showControls(false);
  clearTimeout(resting);
  resting = setTimeout(rest, REST);
}

function startWaking() {
  let last = "";
  const onMouse = (event) => {
    // the page moving under the mouse is no movement of the mouse
    const at = `${event.screenX},${event.screenY}`;
    if (event.type === "pointermove" && at === last) return;
    last = at;
    atEdge = event.clientY < EDGE.top || event.clientY > innerHeight - EDGE.bottom;
    wake();
  };
  for (const name of ["pointermove", "pointerdown"]) addEventListener(name, onMouse);
  addEventListener("focusin", () => { if (document.querySelector(":is(#bar, #top) :focus-visible")) showControls(true); wake(); });
  document.addEventListener("pointerleave", () => { atEdge = false; if (!isInUse()) rest(); });
  player.watch(["pause", "idle-active", "track-list"], wake);
  document.addEventListener("full", () => { atEdge = false; wake(); });
}

// ---- the mouse on the picture ----

/** Moves the window when the mouse is dragged on `node`. */
function dragsWindow(node) {
  let from = null;
  node.onpointerdown = (event) => { if (event.button === 0 && !event.target.closest("button")) from = { x: event.clientX, y: event.clientY }; };
  node.onpointerup = () => { from = null; };
  node.onpointermove = (event) => {
    if (!from || Math.hypot(event.clientX - from.x, event.clientY - from.y) < DRAG) return;
    from = null;
    if (!body.classList.contains("full")) invoke("drag");
  };
}

/** The middle button on `node` switches between full screen and the size the window had. */
function middleFullScreen(node) {
  // without this the page would start to scroll with the mouse
  node.addEventListener("mousedown", (event) => { if (event.button === 1) event.preventDefault(); });
  node.addEventListener("auxclick", (event) => {
    if (event.button === 1 && !event.target.closest("button")) act.toggleFull();
  });
}

function startTitleBar() {
  for (const button of ["minimize", "maximize", "close"]) $(`window-${button}`).onclick = () => act.windowButton(button);
  dragsWindow($("top"));
  middleFullScreen($("top"));
  $("top").ondblclick = (event) => { if (!event.target.closest("button") && !body.classList.contains("full")) act.windowButton("maximize"); };
  $("main-menu").onclick = () => popUp(mainMenu());
}

function startStage() {
  const stage = $("stage");
  dragsWindow(stage);
  middleFullScreen(stage);
  // a single click does nothing, on purpose
  stage.ondblclick = (event) => { act.playPause(); };
  addEventListener("wheel", (event) => {
    if (event.target.closest("#dialog, #playlist, #control") || !event.deltaY) return;
    act.changeVolume(event.deltaY < 0 ? 5 : -5);
  }, { passive: true });
  addEventListener("contextmenu", (event) => {
    if (event.target.closest("input:not([type=range])")) return;
    event.preventDefault();
    if (!event.target.closest("#dialog, #control")) popUp(mainMenu());
  });
}

// ---- the bar ----

function drawTime() {
  const [now, total] = [player.number("time-pos") ?? 0, player.number("duration")];
  $("position").textContent = saved.get("time-left", false) && total ? `−${clockLong(total - now)}` : clockLong(now);
  $("duration").textContent = total ? `  /  ${clockLong(total)}` : "";
}

function drawPlay() {
  const paused = player.flag("pause") || !player.isPlaying();
  setIcon($("play"), paused ? "play" : "pause");
  $("play").setAttribute("aria-label", paused ? "Play" : "Pause");
  $("play").title = `${paused ? "Play" : "Pause"} (Space)`;
  for (const id of ["stop", "previous", "next", "time", "speech", "translate", "subtitles", "streams"]) $(id).disabled = !player.isPlaying();
}

function drawVolume() {
  const volume = player.number("volume") ?? 100;
  const muted = player.flag("mute") || !volume;
  $("volume").value = volume;
  $("volume").style.setProperty("--part", `${Math.min(volume, 100)}%`);
  setIcon($("mute"), muted ? "muted" : "volume");
  $("mute").setAttribute("aria-pressed", muted);
}

/** What the file is made of, as short as possible. */
function drawBadges() {
  const badge = (id, text) => { $(id).hidden = !text; $(id).textContent = text || ""; };
  const [film, sound] = [player.film(), player.tracks("audio").find((t) => t.selected)];
  const hardware = player.text("hwdec-current");
  const channels = player.json("audio-params")?.["channel-count"];
  badge("hardware", film && (hardware && hardware !== "no" ? "H/W" : "S/W"));
  badge("hdr", film && ["pq", "hlg"].includes(player.json("video-params")?.gamma) && "HDR");
  badge("video-codec", film?.codec?.toUpperCase());
  badge("audio-codec", sound?.codec?.toUpperCase());
  badge("channels", sound && channels && `${channels}CH`);
}

function startBar() {
  const other = (id, run) => { $(id).oncontextmenu = (event) => { event.preventDefault(); event.stopPropagation(); run(); }; };
  $("play").onclick = act.playPause;
  $("stop").onclick = act.stop;
  $("previous").onclick = () => act.seekBy(-5);
  $("next").onclick = () => act.seekBy(5);
  other("previous", () => player.command("playlist-prev"));
  other("next", () => player.command("playlist-next"));
  $("open").onclick = () => player.pickFiles();
  $("mute").onclick = act.toggleMute;
  $("volume").oninput = () => act.setVolume(Number($("volume").value));
  $("time").onclick = () => { saved.set("time-left", !saved.get("time-left", false)); drawTime(); };
  $("hardware").onclick = act.toggleHardware;
  $("subtitles").onclick = act.toggleSubtitles;
  $("streams").onclick = () => popUp(streams());
  $("full").onclick = () => act.toggleFull();
  player.watch(["time-pos", "duration"], drawTime);
  player.watch(["pause", "idle-active"], drawPlay);
  player.watch(["volume", "mute"], drawVolume);
  player.watch(["track-list", "hwdec-current", "video-params", "audio-params"], drawBadges);
  player.watch(["track-list", "sub-visibility"], () => $("subtitles").classList.toggle("on", player.flag("sub-visibility") && player.tracks("sub").some((t) => t.selected)));
  document.addEventListener("full", () => setIcon($("full"), body.classList.contains("full") ? "window" : "full"));
}

// ---- files ----

function drawStage() {
  const idle = !player.isPlaying();
  const soundOnly = !idle && !opening && !player.hasPicture();
  body.classList.toggle("idle", idle);
  body.classList.toggle("blank", soundOnly);
}

function drawTitle() {
  const title = player.isPlaying() && player.text("media-title");
  $("title").textContent = title || "";
  $("kind").textContent = title ? kind() : "";
  invoke("set_title", { title: title ? `${title} - Tiny Player` : "Tiny Player" });
}

/** Fits the window to the first film. Its size is known a little later than the file, and not all of it at once. */
function fitOnce() {
  if (fitted || opening || !player.hasVideo() || !player.json("video-params")?.dw) return;
  fitted = true;
  act.fitWindow();
}

async function onLoaded() {
  opening = "";
  await player.refresh();
  const path = player.text("path");
  if (!path) return;
  recent.remember(path);
  drawStage();
  wake();
  const from = player.number("time-pos") ?? 0;
  toast(from > RESUMED ? `${nameOf(path)}   goes on at ${clock(from)}` : nameOf(path), 2500, true);
  fitOnce();
  speech.startIfWanted();
  translation.startIfWanted();
}

async function startFiles() {
  await listen("opening", () => { opening = "…"; resetSkip(); speech.reset(); translation.reset(); });
  await listen("loaded", onLoaded);
  await listen("ended", ({ error }) => {
    opening = "";
    if (error) complain(`${nameOf(player.text("path")) || "This file"} can't be played: ${error}.`);
  });
  await listen("problem", complain);
  await listen("tauri://drag-drop", ({ paths }) => player.open(paths));
  player.watch(["idle-active", "track-list", "media-title"], drawStage);
  player.watch(["idle-active", "media-title", "file-format"], drawTitle);
  player.watch("video-params", fitOnce);
}

const KEPT = ["sub-scale", "sub-font", "sub-bold", "sub-align-x", "sub-spacing", "sub-border-style", "sub-ass-override", "audio-channels", "autocreate-playlist", "screenshot-format"];

/** Done before the first file is opened, which some of these are about. */
async function restoreSettings() {
  applySound();
  await Promise.all([
    player.set("volume", saved.get("volume", 100)),
    ...KEPT.filter((name) => saved.get(name, null) !== null).map((name) => player.set(name, saved.get(name))),
    act.applyPicture(),
    applyOptions(),
  ]);
}

/** Only if it is connected: else nothing would be heard. */
function restoreDevice() {
  const device = saved.get("audio-device", "auto");
  if (device !== "auto" && player.json("audio-device-list", []).some((d) => d.name === device)) return player.set("audio-device", device);
}

async function start() {
  addAllPages();
  startDialog();
  startBar();
  startSeekbar();
  startPlaylist();
  startControl();
  startOnTop();
  startStage();
  startTitleBar();
  startWaking();
  startKeys();
  startSkip(() => !opening);
  startFinished();
  // a button that was clicked must not take the space bar
  addEventListener("click", (event) => { if (event.detail && event.target.closest("#bar button, #top button, #control button")) document.activeElement?.blur(); });
  // until now the window is hidden, as one would see through it (src/lib.rs)
  invoke("drawn").catch(complain);
  await startMenus();
  await startFiles();
  await startWaiting();
  await speech.startSpeech();
  await translation.startTranslation();
  await player.start();
  await restoreSettings();
  await restoreDevice();
  if (player.isPlaying()) await onLoaded();
  else await invoke("open_first").catch(complain);
  startRoom();
  addEventListener("resize", () => subtitlePosition.apply());
  wake();
}

start();
