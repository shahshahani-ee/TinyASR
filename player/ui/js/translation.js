// Translated subtitles: the button, the note about how far it is, and the languages to translate into.

import { chip } from "./chip.js";
import { goTo, openDialog, redraw } from "./dialog.js";
import * as player from "./player.js";
import * as speech from "./speech.js";
import { $, complain, invoke, listen, megabytes, saved, toast } from "./util.js";

/** phase: off, waiting (for subtitles from speech), starting, downloading, working or done. `asked`: by the viewer, who is told what goes wrong. */
const state = { phase: "off", job: Math.floor(Date.now() / 1000), // grows, also when the page is loaded again
  asked: false, bytes: 0, part: 0, text: false };
let all = [];
let note;

const BUSY = ["waiting", "starting", "downloading", "working"];
export const isRunning = () => BUSY.includes(state.phase);
/** Also when all is translated, unless other subtitles were chosen since. */
export const isOn = () => isRunning() || (state.phase === "done" && player.tracks("sub").some((t) => t.selected && player.isTranslation(t)));
export const hasText = () => state.text;

export const languages = () => all;
/** The language to translate into; null: none was chosen yet. */
export const chosen = () => all.find((l) => l.code === saved.get("translation-language", null)) ?? null;
export const showsBoth = () => saved.get("translation-both", false);
export const isAuto = () => saved.get("translation-auto", false);

export function summary() {
  const name = chosen()?.name ?? "";
  switch (state.phase) {
    case "waiting": case "starting": return `Translating into ${name}`;
    case "downloading": return `Downloading ${name}: ${megabytes(state.part * state.bytes)} of ${megabytes(state.bytes)}`;
    case "working": return `Translating into ${name}${state.part ? `: ${Math.min(99, Math.floor(state.part * 100))}%` : ""}`;
    case "done": return `${name}: done`;
    default: return "";
  }
}

function change(next) {
  Object.assign(state, next);
  // while it waits for speech, the note about that says enough
  note.show(isRunning() && state.phase !== "waiting" ? summary() : "", state.part, state.phase === "working");
  drawButton();
  redraw();
}

function drawButton() {
  $("translate").classList.toggle("on", isOn());
  $("translate").setAttribute("aria-pressed", isOn());
}

function run() {
  change({ phase: "starting", job: state.job + 1, part: 0, text: false });
  const { job } = state;
  invoke("start_translation", { job, to: chosen().code, both: showsBoth() }).catch((error) => { if (job === state.job) fail(error); });
}

function fail(error) {
  change({ phase: "off", part: 0 });
  if (state.asked) complain(error);
}

const hasSubtitles = () => player.tracks("sub").length > 0;

/** Translates what is shown. Without any subtitles, they are made from speech first. */
export function start() {
  if (!player.isPlaying()) return;
  state.asked = true;
  if (!chosen()) { openDialog("translation"); goTo("targets"); return; }
  if (hasSubtitles() || speech.isRecognizing()) return run();
  if (!player.tracks("audio").length) return complain("There are no subtitles to translate, and no sound to make them from.");
  change({ phase: "waiting" });
  if (!speech.isRunning()) speech.start();
}

export function stop() {
  change({ phase: "off", job: state.job + 1, part: 0, text: false });
  invoke("stop_translation", { job: state.job });
}

export function toggle() {
  if (!player.isPlaying()) return;
  if (!isOn()) return start();
  stop();
  toast("Translation off");
}

export function choose(language) {
  saved.set("translation-language", language.code);
  if (player.isPlaying()) start();
}

export function toggleBoth() {
  saved.set("translation-both", !showsBoth());
  if (isOn() && state.phase !== "waiting") run(); else redraw();
}

export function toggleAuto() {
  saved.set("translation-auto", !isAuto());
  if (isAuto() && !isOn()) startIfWanted(); else redraw();
  if (isAuto() && !chosen()) goTo("targets");
}

/** Another file is about to play. */
export function reset() {
  change({ phase: "off", job: state.job + 1, asked: false, part: 0, text: false });
}

export function startIfWanted() {
  if (!isAuto() || !chosen() || isOn() || !player.isPlaying()) return;
  state.asked = false;
  if (hasSubtitles()) run();
}

/** Speech is recognized from now on, perhaps anew: what is shown until then is of no use any more. */
function onSpeech(phase) {
  if (phase === "off" && state.phase === "waiting") return change({ phase: "off" });
  if (phase === "started" && (isOn() || (isAuto() && chosen()))) run();
}

export function save() {
  invoke("save_translation", { to: chosen().code }).then((path) => { if (path) toast(`Saved: ${path}`, 3000); }).catch(complain);
}

function onReport({ job, type, ...report }) {
  if (job !== state.job) return;
  if (type === "language") change({ phase: report.bytes ? "downloading" : "starting", bytes: report.bytes, part: 0 });
  else if (type === "download") change({ part: report.bytes / state.bytes });
  // of speech, nobody knows yet how much there will be
  else if (type === "progress") {
    if (state.phase === "downloading") loadLanguages();
    change({ phase: "working", part: report.all && report.total ? report.done / report.total : 0, text: state.text || report.done > 0 });
  } else if (type === "done") change({ phase: "done", part: 1, text: report.lines > 0 });
  else if (type === "same") {
    change({ phase: "off" });
    if (state.asked) toast(`The subtitles are in ${chosen()?.name} already`, 4000);
  } else if (type === "failed") fail(report.message);
  else if (type === "off") change({ phase: "off", part: 0 });
}

async function loadLanguages() {
  const list = await invoke("translation_languages");
  all = list.map((l) => ({ ...l, name: l.variant ? `${l.name} (${l.variant})` : l.name })).sort((a, b) => a.name.localeCompare(b.name));
}

export async function startTranslation() {
  note = chip("translate", stop);
  $("translate").onclick = toggle;
  $("translate").oncontextmenu = (event) => { event.preventDefault(); event.stopPropagation(); openDialog("translation"); };
  speech.onPhase(onSpeech);
  player.watch("track-list", drawButton);
  await listen("translation", onReport);
  await loadLanguages();
}
