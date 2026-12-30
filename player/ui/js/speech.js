// Subtitles from speech: the button, the note about how far it is, languages and their download.

import { chip } from "./chip.js";
import * as player from "./player.js";
import { goTo, openDialog, redraw } from "./dialog.js";
import { $, clock, complain, invoke, listen, megabytes, saved, toast } from "./util.js";

/** phase: off, detecting, starting, downloading, working or done */
const state = { phase: "off", job: Math.floor(Date.now() / 1000), // grows, also when the page is loaded again
  language: null, done: 0, downloaded: 0, text: false };
let library = [];
let note;
let tell = () => {};

const BUSY = ["detecting", "starting", "downloading", "working"];
export const isRunning = () => BUSY.includes(state.phase);
/** Words are coming, or will soon: the language is there and known, or being found out. */
export const isRecognizing = () => ["starting", "working"].includes(state.phase);
export const hasText = () => state.text;
/** Calls `on` with "started" when recognizing begins, and "off" when nothing comes of it. */
export const onPhase = (on) => { tell = on; };

const same = (a, b) => a && b && a.model === b.model && a.code === b.code;
/** Every language with each model that has it. */
export const languages = () => library
  .flatMap((m) => m.langs.map((l) => ({ ...l, name: l.variant ? `${l.name} (${l.variant})` : l.name, model: m.id, bytes: m.bytes, installed: m.installed })))
  .sort((a, b) => a.name.localeCompare(b.name));
const lookUp = (language) => languages().find((l) => same(l, language));
/** The language to listen for; null: to be found out. */
export const chosen = () => lookUp(saved.get("speech-language", null)) ?? null;

export function summary() {
  const name = lookUp(state.language)?.name ?? "";
  const total = player.number("duration");
  switch (state.phase) {
    case "detecting": return "Finding out the language";
    case "starting": return `Starting: ${name}`;
    case "downloading": return `Downloading ${name}: ${megabytes(state.downloaded)} of ${megabytes(lookUp(state.language)?.bytes ?? 0)}`;
    case "working": return `${name}: ${total ? `${Math.min(99, Math.floor((state.done / total) * 100))}%` : clock(state.done)}`;
    case "done": return `${name}: done`;
    default: return "";
  }
}

function change(next) {
  Object.assign(state, next);
  const running = isRunning();
  const total = state.phase === "downloading" ? lookUp(state.language)?.bytes : player.number("duration");
  const part = state.phase === "downloading" ? state.downloaded : state.phase === "working" ? state.done : 0;
  note.show(running ? summary() : "", total ? part / total : 0, state.phase === "working");
  $("speech").classList.toggle("on", running || state.phase === "done");
  $("speech").setAttribute("aria-pressed", running || state.phase === "done");
  redraw();
  if (state.phase === "off") tell("off");
}

function run(language) {
  change({ phase: language ? "starting" : "detecting", job: state.job + 1, language, done: 0, text: false });
  const { job } = state;
  invoke("start_speech", { job, language: language && { model: language.model, code: language.code } })
    .catch((error) => { if (job === state.job) { change({ phase: "off" }); complain(error); } });
}

export function start() {
  if (!player.isPlaying()) return;
  run(chosen());
}

export function stop() {
  if (state.phase === "downloading") invoke("cancel_download", { model: state.language.model });
  invoke("stop_speech", { job: state.job });
  change({ phase: "off", job: state.job + 1 });
}

export function toggle() {
  if (!player.isPlaying()) return;
  if (isRunning()) { stop(); toast("Stopped making subtitles"); } else if (state.phase === "done") showOrHide(); else start();
}

/** With all subtitles made, the button shows and hides them. */
function showOrHide() {
  const track = player.tracks("sub").find(player.isFromSpeech);
  if (!track) return start();
  player.set("sid", track.selected ? "no" : track.id);
  toast(track.selected ? "Subtitles off" : "Subtitles from speech");
}

export function choose(language) {
  saved.set("speech-language", language && { model: language.model, code: language.code });
  if (player.isPlaying()) run(language);
}

/** Another file is about to play. */
export function reset() {
  if (state.phase === "downloading") return; // goes on; only its subtitles are not wanted any more
  change({ phase: "off", job: state.job + 1, language: null, text: false });
}

export function startIfWanted() {
  const wanted = saved.get("speech-auto", false) && player.tracks("audio").length && !player.tracks("sub").length;
  if (wanted && !isRunning()) start();
}

export function save() {
  invoke("save_speech").then((path) => { if (path) toast(`Saved: ${path}`, 3000); }).catch(complain);
}

async function onReport({ job, type, ...report }) {
  if (job !== state.job) return;
  if (type === "language") {
    change({ language: report, phase: report.installed ? "starting" : "downloading", downloaded: 0 });
    if (report.installed) tell("started");
    else invoke("download_model", { model: report.model }).catch((e) => { change({ phase: "off" }); complain(e); });
  } else if (type === "progress") change({ phase: "working", done: report.done, text: true });
  else if (type === "done") {
    change({ phase: "done", text: report.words > 0 });
    if (!report.words) toast("No speech was found", 4000);
  } else if (type === "undetected") {
    change({ phase: "off" });
    toast("Couldn't tell which language is spoken. Please choose it.", 5000);
    openDialog("speech");
    goTo("languages");
  } else if (type === "failed") { change({ phase: "off" }); complain(report.message); } else if (type === "off") change({ phase: "off" });
}

async function onDownload({ type, model, bytes, message }) {
  const ours = state.phase === "downloading" && state.language.model === model;
  if (type === "progress") { if (ours) change({ downloaded: bytes }); return; }
  library = await invoke("library");
  if (!ours) return;
  if (type === "done") { if (player.isPlaying()) run(state.language); else change({ phase: "off" }); } else {
    change({ phase: "off" });
    if (type === "failed") complain(message);
  }
}

export async function startSpeech() {
  note = chip("speech", stop);
  await Promise.all([listen("speech", onReport), listen("download", onDownload)]);
  library = await invoke("library");
  $("speech").onclick = toggle;
  $("speech").oncontextmenu = (event) => { event.preventDefault(); event.stopPropagation(); openDialog("speech"); };
}
