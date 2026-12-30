// Keyboard shortcuts, mostly those of PotPlayer.

import * as act from "./actions.js";
import * as marks from "./bookmarks.js";
import { toggleControl } from "./control-panel.js";
import { openDialog } from "./dialog.js";
import { nextFinishedAction } from "./finished.js";
import { popUp } from "./menu-parts.js";
import { chapters, repeats } from "./menu-playback.js";
import { captures, threeD } from "./menus.js";
import { cycleTop } from "./on-top.js";
import * as player from "./player.js";
import { togglePlaylist } from "./playlist.js";
import { toggleSkip } from "./skip.js";
import { toggle as toggleSpeech } from "./speech.js";
import { toggle as toggleTranslation } from "./translation.js";

const seek = (seconds) => () => act.seekBy(seconds);
const color = (name, by) => () => act.adjust(name, by);

/** With the names of modifiers in the order Ctrl, Alt, Shift; "Num" is the number pad. */
const KEYS = {
  " ": act.playPause, F4: act.stop,
  ArrowLeft: seek(-5), ArrowRight: seek(5), "Ctrl+ArrowLeft": seek(-30), "Ctrl+ArrowRight": seek(30),
  "Shift+ArrowLeft": seek(-60), "Shift+ArrowRight": seek(60), "Ctrl+Alt+ArrowLeft": seek(-300), "Ctrl+Alt+ArrowRight": seek(300),
  Backspace: () => act.seekTo(0), "Ctrl+Backspace": () => act.seekTo(0.5), "Shift+Backspace": act.nearEnd,
  Home: () => player.command("sub-seek", -1), End: () => player.command("sub-seek", 1),
  f: () => act.step(), d: () => act.step(true),
  PageUp: () => player.command("playlist-prev"), PageDown: () => player.command("playlist-next"),
  h: () => { if (player.isPlaying()) popUp(chapters()); }, p: marks.addBookmark, "Shift+PageUp": () => marks.toMark(-1), "Shift+PageDown": () => marks.toMark(1),
  "Ctrl+Shift+ArrowLeft": () => act.toKeyframe(-1), "Ctrl+Shift+ArrowRight": () => act.toKeyframe(1), "Ctrl+Home": () => player.command("sub-seek", 0), g: () => openDialog("jump"),
  "'": () => openDialog("skip"), '"': toggleSkip,
  x: () => act.changeSpeed(-0.1), c: () => act.changeSpeed(0.1), z: () => act.setSpeed(1),
  "[": act.loopFrom, "]": act.loopTo, "\\": act.clearLoop, b: () => { if (player.isPlaying()) popUp(repeats()); }, "Ctrl+\\": act.loopSubtitle,
  "{": () => act.resetLoop("a"), "}": () => act.resetLoop("b"), "Ctrl+[": () => act.moveLoop(["a"], -0.1), "Alt+[": () => act.moveLoop(["a"], 0.1), "Ctrl+]": () => act.moveLoop(["b"], -0.1), "Alt+]": () => act.moveLoop(["b"], 0.1),
  "Ctrl+Alt+[": () => act.moveLoop(["a", "b"], -0.1), "Ctrl+Alt+]": () => act.moveLoop(["a", "b"], 0.1),
  ArrowUp: () => act.changeVolume(5), ArrowDown: () => act.changeVolume(-5), m: act.toggleMute,
  Enter: () => act.toggleFull(), "Alt+Enter": () => act.toggleFull(), F11: () => act.toggleFull(), "Ctrl+Enter": act.toggleStretched,
  Escape: () => { if (document.body.classList.contains("full")) act.toggleFull(false); else { togglePlaylist(false); toggleControl(false); } },
  1: () => act.fitWindow(0.5), 2: () => act.fitWindow(1), 3: () => act.fitWindow(1.5), 4: () => act.fitWindow(2), 6: () => act.windowButton("maximize"), 8: act.fitToVideo,
  "Ctrl+t": cycleTop, "Ctrl+Alt+a": nextFinishedAction,
  s: toggleSpeech, "Shift+s": toggleTranslation, l: () => act.nextTrack("sub"), "Alt+l": () => act.nextTrack("sub"), "Alt+h": act.toggleSubtitles, "Alt+o": act.addSubtitles, "Alt+b": () => act.toggleSaved("sub-bold"),
  ",": () => act.subtitleDelay(-0.5), ".": () => act.subtitleDelay(0.5), "/": act.subtitlesOnTime,
  "Alt+ArrowUp": () => act.moveSubtitles(-2), "Alt+ArrowDown": () => act.moveSubtitles(2), "Alt+Home": () => act.moveSubtitles(100),
  "Alt+PageUp": () => act.subtitleSize(0.1), "Alt+PageDown": () => act.subtitleSize(-0.1),
  a: () => act.nextTrack("audio"), "<": () => act.soundDelay(-0.05), ">": () => act.soundDelay(0.05), "?": act.soundOnTime, "Shift+e": act.toggleEqualizer,
  "Shift+n": act.toggleEven, "Shift+c": () => act.toggleSound("crystality"), "Shift+d": () => act.toggleSound("noise-reduction"), "Shift+r": () => act.toggleSound("reverb"), "Shift+v": () => act.toggleSound("voice-removal"), "Shift+a": () => act.toggleSound("voice-emphasis"), "Shift+t": () => act.toggleSound("swap-channels"),
  w: color("brightness", -1), e: color("brightness", 1), r: color("contrast", -1), t: color("contrast", 1), y: color("saturation", -1), u: color("saturation", 1), i: color("hue", -1), o: color("hue", 1), q: act.resetColors,
  "Ctrl+F6": act.nextAspect, "Alt+k": act.rotate, "Ctrl+i": act.nextDeinterlacing, "Ctrl+e": () => act.screenshot(), "Ctrl+Alt+e": () => act.screenshot(true), "Ctrl+c": act.copyFrame, k: () => popUp(captures()), j: () => { if (player.isPlaying()) popUp(threeD()); }, "Alt+v": act.nextVideo,
  "Ctrl+p": () => act.togglePicture("flip-vertical"), "Ctrl+z": () => act.togglePicture("flip-horizontal"), "Ctrl+b": () => act.togglePicture("soften"), "Ctrl+r": () => act.togglePicture("sharpen"), "Ctrl+l": () => act.togglePicture("auto-levels"), "Ctrl+h": () => act.togglePicture("deblock"), "Ctrl+n": () => act.togglePicture("denoise"),
  Num9: () => act.zoom(0.05), Num1: () => act.zoom(-0.05), Num5: act.resetFrame, Num6: () => act.stretch("x", 0.02), Num4: () => act.stretch("x", -0.02), Num8: () => act.stretch("y", 0.02), Num2: () => act.stretch("y", -0.02),
  "Ctrl+Num6": () => act.move("x", 0.01), "Ctrl+Num4": () => act.move("x", -0.01), "Ctrl+Num8": () => act.move("y", -0.01), "Ctrl+Num2": () => act.move("y", 0.01),
  F3: () => player.pickFiles(), "Ctrl+o": () => player.pickFiles(), F2: () => player.pickFolder(), "Ctrl+u": () => openDialog("address"), "Ctrl+y": act.reopen, "Alt+Insert": act.favorite, "Ctrl+Insert": act.favoriteFolder,
  F5: () => openDialog("preferences"), F6: () => togglePlaylist(), F7: () => toggleControl(), "Ctrl+F1": () => openDialog("information"), F1: () => openDialog("about"),
};
/** Doing these again and again while the key is held makes sense; anything else is done once. */
const REPEATED = /Arrow|Page|^(Home|End)$|Num|^[dfxcwertyuio,.<>]$|\+[[\]]$/;

/** What the sign keys of an American keyboard give, without and with Shift. */
const SIGNS = { BracketLeft: "[{", BracketRight: "]}", Backslash: "\\|", Comma: ",<", Period: ".>", Slash: "/?" };

/** Layouts for other scripts (Cyrillic, Persian…) don't have the letters of the shortcuts: there, the place of the key counts. */
function letterOf(event) {
  if (event.key.length !== 1 || event.key.charCodeAt(0) < 128) return event.key;
  const place = /^(?:Key|Digit)(.)$/.exec(event.code)?.[1];
  return place?.toLowerCase() ?? SIGNS[event.code]?.[event.shiftKey ? 1 : 0] ?? event.key;
}

function nameOfKey(event) {
  const pad = /^Numpad(\d)$/.exec(event.code);
  const typed = letterOf(event);
  const letter = typed.length === 1;
  const key = pad ? `Num${pad[1]}` : letter ? typed.toLowerCase() : typed;
  // of signs, only the sign counts: which of them need Shift differs between keyboards
  const shift = event.shiftKey && (!letter || /[a-z]/.test(key));
  return `${event.ctrlKey ? "Ctrl+" : ""}${event.altKey ? "Alt+" : ""}${shift ? "Shift+" : ""}${key}`;
}

export function startKeys() {
  addEventListener("keydown", (event) => {
    // the browser's own: load the page again, search, print
    if (event.ctrlKey && ["r", "f", "p", "g"].includes(letterOf(event).toLowerCase())) event.preventDefault();
    if (event.metaKey || event.getModifierState("AltGraph") && /^[a-z]$/i.test(event.key)) return;
    const name = nameOfKey(event);
    if (event.target.matches("input:not([type=range])")) return;
    // a button chosen with the keyboard is pressed, a slider moved
    if (["Enter", " "].includes(event.key) && event.target.matches("button:focus-visible")) return;
    if (event.key.startsWith("Arrow") && event.target.matches("input")) return;
    if (!Object.hasOwn(KEYS, name)) return;
    event.preventDefault();
    if (!event.repeat || REPEATED.test(name)) KEYS[name]();
  });
}
