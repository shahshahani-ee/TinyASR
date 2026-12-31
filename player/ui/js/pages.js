// The pages of the dialog: what needs more than a menu.

import * as act from "./actions.js";
import { addPages, closeDialog } from "./dialog.js";
import * as options from "./options.js";
import * as player from "./player.js";
import * as skip from "./skip.js";
import * as speech from "./speech.js";
import * as translation from "./translation.js";
import { clock, el, megabytes, nameOf, parseTime, saved, toast } from "./util.js";

const KEYS = [
  ["Space, double-click", "Play or pause"], ["F4", "Close playback"], ["Left, Right", "5 seconds back, forward"], ["Ctrl+Left, Right", "30 seconds back, forward"],
  ["Shift+Left, Right", "1 minute back, forward"], ["Ctrl+Alt+Left, Right", "5 minutes back, forward"], ["Backspace", "To the start"],
  ["Ctrl+Backspace, Shift+Backspace", "To the middle, 30 s before the end"], ["Home, End", "Previous, next subtitle"], ["D, F", "Previous, next frame"],
  ["Page Up, Down", "Previous, next file"], ["H", "Chapters and bookmarks"], ["P", "Add a bookmark"], ["Shift+Page Up, Down", "Previous, next bookmark or chapter"], ["G", "Jump to a time"], ["Ctrl+Shift+Left, Right", "Previous, next keyframe"], ["', Shift+'", "Skip intros: setup, on or off"], ["Up, Down, wheel", "Volume"], ["M", "Mute"], ["X, C, Z", "Slower, faster, normal speed"],
  ["[ and ]", "Repeat from here (A), up to here (B)"], ["\\", "Stop repeating"], ["B", "All about repeating a part"], ["Ctrl+\\", "Repeat this subtitle"], ["Enter, middle click", "Full screen and back"], ["Ctrl+Enter", "Full screen, stretched"], ["1 to 4", "Window 0.5×, 1×, 1.5×, 2×"],
  ["6, 8", "Maximize, fit the window to the video"], ["Ctrl+T", "Stay on top"], ["S", "Subtitles from speech"], ["Shift+S", "Translate the subtitles"], ["Alt+L, Alt+H", "Next subtitles, show or hide them"],
  ["Alt+O", "Load subtitles"], [", and .", "Subtitles earlier, later"], ["/", "Subtitles on time"], ["Alt+Up, Down", "Subtitles higher, lower"], ["Alt+Page Up, Down", "Subtitles larger, smaller"],
  ["A", "Next sound track"], ["Shift+, and Shift+.", "Sound earlier, later"], ["Shift+E", "Equalizer"], ["Shift+N, C, D, R, V, A, T", "Sound effects: normalizer, crystality, noise, reverb, no voice, more voice, swap sides"], ["W, E", "Brightness"], ["R, T", "Contrast"], ["Y, U", "Saturation"], ["I, O", "Hue"], ["Q", "Normal colors"],
  ["Ctrl+F6", "Next aspect ratio"], ["Alt+K", "Turn the picture"], ["Numpad 9, 1, 5", "Zoom in, out, normal"], ["Ctrl+E, Ctrl+C", "Save, copy the picture"], ["K, J", "Pictures of the film, 3D"], ["Ctrl+P, Z, B, R, L, H, N", "Picture effects: flip up, flip sideways, soften, sharpen, levels, deblock, denoise"], ["Ctrl+I", "Deinterlacing"], ["Ctrl+Alt+A", "What happens when the playlist ends"],
  ["F3, F2, Ctrl+U", "Open files, a folder, an address"], ["Ctrl+Y", "Open the last file again"], ["F5, F6, F7", "Preferences, playlist, Control Panel"], ["Ctrl+F1, F1", "Information, about"],
];

function preferences() {
  const auto = saved.get("speech-auto", false);
  const even = saved.get("even-loudness", false);
  return { title: "Preferences", items: [
    { label: "Decode on the graphics card", on: saved.get("hwdec", true), stay: true, run: act.toggleHardware },
    { label: "Even out loud and quiet sound", on: even, stay: true, run: () => act.evenLoudness(!even) },
    { label: "Make subtitles from speech for files without any", on: auto, stay: true, run: () => { saved.set("speech-auto", !auto); if (!auto) speech.startIfWanted(); } },
    { label: "Spoken language", hint: speech.chosen()?.name ?? "Find out by listening", page: "languages" },
    { label: "Translate subtitles", hint: translation.chosen() ? `Into ${translation.chosen().name}` : "", page: "translation" }, "-",
    { label: "Playback settings", page: "playback" }, { label: "Keys", page: "about" },
  ] };
}

const optionItem = (name) => ({ label: options.label(name), on: options.isOn(name), stay: true, run: () => options.toggle(name) });

const playbackPage = () => ({ title: "Playback settings", items: [
  ...options.PLAYBACK.map((name) => (name ? optionItem(name) : "-")), "-", ...["keyframes", "keep-pitch", "preload"].map(optionItem), "-",
  { label: "Skip intro and ending", hint: skip.setup().on ? "On" : "Off", page: "skip" },
  { note: "Files are only sent to the Recycle Bin after they were played to their end, and only until Tiny Player is closed." },
] });

function skipPage() {
  const { on, intro, ending, chapters } = skip.setup();
  const field = (label, name, value) => {
    const input = el("input", { type: "text", value: clock(value), "aria-label": label, placeholder: "0:00" });
    input.onchange = () => {
      const time = parseTime(input.value);
      if (time === null) toast("A time looks like 1:30");
      // who gives a time wants it to be used
      else skip.change({ [name]: time, ...(time ? { on: true } : {}) });
      input.value = clock(skip.setup()[name]);
    };
    // the time is taken over when the field is left
    input.onkeydown = (event) => { if (event.key === "Enter") input.blur(); };
    return el("label", { className: "field" }, el("span", { textContent: label }), input);
  };
  return { title: "Skip intro and ending", items: [
    { note: "Each part is left out once per file; go back and it is played." },
    { label: "Skip", on, stay: true, run: skip.toggleSkip }, field("Length of the intro", "intro", intro), field("Length of the ending", "ending", ending),
    { label: "Chapters called Intro, Opening, Ending, Credits or Preview too", on: chapters, stay: true, run: () => skip.change({ chapters: !chapters }) },
  ] };
}

function jump() {
  const total = player.number("duration") ?? 0;
  const input = el("input", { type: "text", placeholder: clock(player.number("time-pos") ?? 0), "aria-label": "Time" });
  const field = el("form", { className: "field" }, input, el("button", { className: "flat", textContent: "Jump" }));
  field.onsubmit = (event) => {
    event.preventDefault();
    const time = parseTime(input.value, total);
    if (time === null) return toast("A time looks like 1:02:03, 90 or 50%");
    closeDialog();
    player.command("seek", total ? Math.min(time, total) : time, "absolute+exact");
  };
  return { title: "Jump to time", items: [{ note: `Hours, minutes and seconds like 1:02:03, seconds like 90, or a part like 50%.${total ? ` The length is ${clock(total)}.` : ""}` }, field] };
}

function speechPage() {
  const running = speech.isRunning();
  const chosen = speech.chosen();
  const auto = saved.get("speech-auto", false);
  return { title: "Subtitles from speech", items: [
    { note: "Made on this PC from what is said. Nothing is sent anywhere." },
    running ? { label: "Stop", hint: speech.summary(), stay: true, run: speech.stop } : { label: speech.hasText() ? "Start again" : "Start", hint: "S", disabled: !player.isPlaying(), run: speech.start },
    { label: "Language", hint: chosen ? chosen.name : "Find out", page: "languages" },
    { label: "For every file without subtitles", on: auto, stay: true, run: () => { saved.set("speech-auto", !auto); if (!auto) speech.startIfWanted(); } },
    { label: "Save as a file…", disabled: !speech.hasText(), run: speech.save },
  ] };
}

function translationPage() {
  const chosen = translation.chosen();
  return { title: "Translate subtitles", items: [
    { note: "Translated on this PC, with TinyTranslate. Nothing is sent anywhere. Files without subtitles get them from speech first." },
    translation.isOn() ? { label: "Stop", hint: translation.summary(), stay: true, run: translation.stop } : { label: "Start", hint: "Shift+S", disabled: !player.isPlaying(), run: translation.start },
    { label: "Translate into", hint: chosen ? chosen.name : "Choose", page: "targets" },
    { label: "Show the original too", on: translation.showsBoth(), stay: true, run: translation.toggleBoth },
    { label: "For every file with subtitles", on: translation.isAuto(), stay: true, run: translation.toggleAuto },
    { label: "Save as a file…", disabled: !translation.hasText(), run: translation.save },
  ] };
}

/** A list of languages that can be searched. `first`: buttons above it. */
function picker(title, languages, isChosen, choose, first = []) {
  const list = el("div");
  const input = el("input", { type: "search", placeholder: "Search languages", "aria-label": "Search languages" });
  const fill = () => {
    const wanted = input.value.trim().toLowerCase();
    const all = languages.filter((l) => `${l.name} ${l.native} ${l.code}`.toLowerCase().includes(wanted));
    const row = (l) => {
      const label = l.native && l.native !== l.name ? `${l.name}, ${l.native}` : l.name;
      const button = el("button", { type: "button", className: "item", onclick: () => { closeDialog(); choose(l); } },
        el("span", { textContent: label }), l.installed ? null : el("small", { textContent: `Download ${megabytes(l.bytes)}` }));
      button.setAttribute("aria-pressed", isChosen(l));
      return button;
    };
    const group = (title, some) => (some.length ? [el("h3", { textContent: title }), ...some.map(row)] : []);
    list.replaceChildren(...(wanted ? [] : first), ...group("On this PC", all.filter((l) => l.installed)), ...group("To download", all.filter((l) => !l.installed)),
      ...(all.length ? [] : [el("p", { className: "note", textContent: "No language found." })]));
  };
  input.oninput = fill;
  fill();
  return { title, items: [el("div", { className: "field" }, input), list] };
}

function languages() {
  const chosen = speech.chosen();
  const auto = el("button", { type: "button", className: "item", "aria-pressed": !chosen, onclick: () => { closeDialog(); speech.choose(null); } }, el("span", { textContent: "Find out by listening" }));
  return picker("Spoken language", speech.languages(), (l) => chosen?.code === l.code && chosen?.model === l.model, speech.choose, [auto]);
}

function targets() {
  const all = translation.languages().map((l) => ({ ...l, installed: !l.bytes }));
  return picker("Translate into", all, (l) => translation.chosen()?.code === l.code, translation.choose);
}

function address(add = false) {
  const input = el("input", { type: "url", placeholder: "https://", "aria-label": "Address of a video or stream" });
  const field = el("form", { className: "field" }, input, el("button", { className: "flat", textContent: "Open" }));
  field.onsubmit = (event) => {
    event.preventDefault();
    const url = input.value.trim();
    if (!url) return;
    closeDialog();
    player.open([url], add);
  };
  field.noValidate = true;
  return { title: add ? "Add URL" : "Open URL", items: [{ note: "The address of a video file or stream itself, not of a page that shows one." }, field] };
}

/** "MP4" for a file that is what its name says, else what it really is. */
export function kind() {
  const formats = (player.text("file-format") ?? "").split(",");
  const extension = (player.text("path") ?? "").split(".").pop().toLowerCase();
  return (formats.includes(extension) ? extension : formats[0]).toUpperCase();
}

function information() {
  const path = player.text("path") ?? "";
  const v = player.json("video-params");
  const a = player.json("audio-params");
  const fps = player.number("container-fps");
  const rate = player.number("video-bitrate");
  const hardware = player.text("hwdec-current");
  const facts = [
    ["Name", player.text("media-title")], ["Folder", path.slice(0, -nameOf(path).length)],
    ["Kind", kind()], ["Size", player.number("file-size") && megabytes(player.number("file-size"))],
    ["Length", player.number("duration") && clock(player.number("duration"))],
    ["Video", player.hasVideo() && player.text("video-codec")], ["Picture", v && `${v.w} × ${v.h}${fps ? `, ${Math.round(fps * 100) / 100} per second` : ""}`],
    ["Colors", v && [v["hw-pixelformat"] ?? v.pixelformat, v.primaries, v.gamma].filter(Boolean).join(", ")],
    ["Data rate", rate && `${(rate / 1e6).toFixed(1)} Mbit/s`], ["Decoded by", player.hasVideo() && (hardware && hardware !== "no" ? `graphics card (${hardware})` : "processor")],
    ["Sound", player.text("audio-codec-name")], ["Channels", a && `${a["hr-channels"]}, ${a.samplerate / 1000} kHz`],
  ];
  const known = facts.filter(([, value]) => value).map(([fact, value]) => ({ fact, value }));
  return { title: "Playback/System Info", items: player.isPlaying() ? known : [{ note: "Nothing is playing." }] };
}

const about = () => ({ title: "About Tiny Player", items: [
  { note: "Tiny Player 0.1.4. Plays with mpv, and makes subtitles from speech with TinyASR and translates them with TinyTranslate. Free software under the GPL, version 3." },
  ...KEYS.map(([value, fact]) => ({ fact, value })),
] });

export function addAllPages() {
  addPages({ preferences, speech: speechPage, languages, translation: translationPage, targets, address: () => address(), "add-address": () => address(true), playback: playbackPage, skip: skipPage, jump, information, about });
}
