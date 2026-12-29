"use strict";

const { invoke } = window.__TAURI__.core;
const { listen, emitTo } = window.__TAURI__.event;
const $ = (id) => document.getElementById(id);

/** A word: {text, start, end, join, speaker}; speaker: "you", "others" or none. A language: {model, code}, or null to detect it (files only). */
const state = {
  models: [],
  language: null,
  sources: [],
  /** The running transcription: {id, kind: "live" | "file", stopping, base, offset, ready} */
  job: null,
  // not from 0: a job of the page before a reload may still be ending
  jobs: Math.floor(Math.random() * 2 ** 31),
  words: [],
  open: [],
  /** What Clear and new files replaced, newest last: {words, name} */
  past: [],
  name: "Transcript",
  /** model id → bytes so far */
  downloads: new Map(),
  /** Whether the floating window is there. */
  floating: false,
  /** What to do once the model with this id is there: {model, run} */
  waiting: null,
};

// ---- languages ----

const modelOf = (id) => state.models.find((m) => m.id === id);
const infoOf = (l) => modelOf(l.model)?.langs.find((x) => x.code === l.code);
const megabytes = (bytes) => `${Math.round(bytes / 1e6)} MB`;
const fullName = (info) => (info.variant ? `${info.name} (${info.variant})` : info.name);

function firstLanguage() {
  const all = state.models.flatMap((m) => m.langs.map((l) => ({ model: m.id, code: l.code })));
  try {
    const saved = JSON.parse(localStorage.getItem("language"));
    if (saved === null && localStorage.getItem("language")) return null;
    if (saved && infoOf(saved)) return saved;
  } catch { /* not something this version wrote: choose anew */ }
  const system = navigator.language.split("-")[0].toLowerCase();
  return all.find((l) => l.code === system) ?? all.find((l) => l.code.split(/[-_]/)[0] === system) ?? all[0];
}

function setLanguage(language) {
  state.language = language;
  state.waiting = null; // whatever waited for the language chosen before
  localStorage.setItem("language", JSON.stringify(language));
  showLanguage();
}

function showLanguage() {
  const info = state.language && infoOf(state.language);
  $("language-name").textContent = info ? fullName(info) : "Detect (files only)";
}

/** Runs `run` once the language's model is on this PC, downloading it if needed. */
async function withModel(language, run) {
  const model = modelOf(language.model);
  if (model.installed) return run();
  state.waiting = { model: model.id, run };
  if (!state.downloads.has(model.id)) {
    state.downloads.set(model.id, 0);
    try {
      await invoke("download_model", { model: model.id });
    } catch (e) {
      state.downloads.delete(model.id);
      state.waiting = null;
      notify(String(e), { error: true });
    }
  }
  refresh();
}

function onDownload({ payload: e }) {
  if (e.type === "progress") {
    state.downloads.set(e.model, e.bytes);
    showProgressOfRow(e.model);
    showActivity();
    return;
  }
  state.downloads.delete(e.model);
  const waiting = state.waiting?.model === e.model ? state.waiting : null;
  if (waiting) state.waiting = null;
  if (e.type === "done") {
    modelOf(e.model).installed = true;
    if (waiting) waiting.run();
  } else if (e.type === "failed") {
    const names = modelOf(e.model).langs[0].name;
    notify(e.message, {
      error: true,
      action: "Try again",
      run: () => withModel({ model: e.model }, waiting?.run ?? (() => notify(`${names} is ready.`))),
    });
  }
  refresh();
}

function sizeLabel(model) {
  if (state.downloads.has(model.id)) return `${megabytes(state.downloads.get(model.id))} of ${megabytes(model.bytes)}`;
  return model.installed ? "" : `Download, ${megabytes(model.bytes)}`;
}

function showProgressOfRow(id) {
  const label = sizeLabel(modelOf(id));
  for (const el of document.querySelectorAll(".lang .size")) if (el.dataset.model === id) el.textContent = label;
}

function element(tag, className, text) {
  const el = document.createElement(tag);
  if (className) el.className = className;
  if (text !== undefined) el.textContent = text;
  return el;
}

function languageRow(model, info) {
  const row = element("div", "lang");
  const chosen = state.language?.model === model.id && state.language.code === info.code;
  row.classList.toggle("current", chosen);
  const choose = element("button", "choose");
  choose.type = "button";
  choose.setAttribute("aria-pressed", chosen);
  const native = element("span", "native", info.native);
  native.lang = info.code.split("_")[0];
  const size = element("span", "size", sizeLabel(model));
  size.dataset.model = model.id;
  choose.append(native, element("span", "name", fullName(info)), size);
  choose.onclick = () => {
    const language = { model: model.id, code: info.code };
    const then = $("languages").then;
    setLanguage(language);
    $("languages").close();
    withModel(language, then ?? (() => {}));
  };
  row.append(choose);
  if (state.downloads.has(model.id)) {
    const cancel = element("button", "remove", "Cancel");
    cancel.type = "button";
    cancel.setAttribute("aria-label", `Cancel downloading ${info.name}`);
    cancel.onclick = () => invoke("cancel_download", { model: model.id });
    row.append(cancel);
  } else if (model.installed) {
    row.append(removeButton(model, info));
  }
  return row;
}

/** Asks by changing its own label; the second press removes. */
function removeButton(model, info) {
  const button = element("button", "remove", "Remove");
  button.type = "button";
  button.setAttribute("aria-label", `Remove ${info.name}`);
  const others = [...new Set(model.langs.map((l) => l.name))].filter((n) => n !== info.name);
  button.onclick = async () => {
    if (!button.classList.contains("sure")) {
      button.classList.add("sure");
      button.textContent = others.length > 0 ? `Also removes ${others.join(", ")}. Remove?` : "Remove?";
      button.removeAttribute("aria-label");
      return;
    }
    try {
      await invoke("remove_model", { model: model.id });
      model.installed = false;
    } catch (e) {
      notify(String(e), { error: true });
    }
    refresh();
  };
  button.onblur = () => {
    button.classList.remove("sure");
    button.textContent = "Remove";
  };
  return button;
}

const plain = (s) => s.normalize("NFD").replace(/\p{M}/gu, "").toLowerCase();

function showLanguages() {
  const query = plain($("search").value.trim());
  const rows = state.models
    .flatMap((model) => model.langs.map((info) => ({ model, info })))
    .filter(({ info }) => plain(`${info.native} ${fullName(info)} ${info.code}`).includes(query))
    .sort((a, b) => fullName(a.info).localeCompare(fullName(b.info), "en"));
  const here = rows.filter((r) => r.model.installed);
  const more = rows.filter((r) => !r.model.installed);
  const list = $("language-list");
  list.replaceChildren();
  if (!query && !$("languages").then) {
    const row = element("div", "lang");
    row.classList.toggle("current", !state.language);
    const choose = element("button", "choose");
    choose.type = "button";
    choose.setAttribute("aria-pressed", !state.language);
    choose.append(element("span", "native", "Detect"), element("span", "name", "Finds the language of a file. Live listening needs a language."));
    choose.onclick = () => { setLanguage(null); $("languages").close(); };
    row.append(choose);
    list.append(row);
  }
  for (const [title, group] of [["On this PC", here], ["Available to download", more]]) {
    if (group.length) list.append(element("h3", "", title), ...group.map((r) => languageRow(r.model, r.info)));
  }
  if (rows.length === 0) list.append(element("p", "none", "No language matches."));
}

/** `then`: runs once a language was chosen and downloaded. */
function openLanguages(hint, then) {
  const dialog = $("languages");
  dialog.then = then;
  $("languages-hint").textContent = hint ?? "";
  $("languages-hint").hidden = !hint;
  $("search").value = "";
  showLanguages();
  if (!dialog.open) dialog.showModal();
  $("search").focus();
}

// ---- audio sources ----

const KINDS = ["microphone", "playback"];

/** "off", "default", or "=" and a device's name */
const choiceOf = (kind) => localStorage.getItem(kind) ?? (kind === "microphone" ? "default" : "off");

async function loadSources() {
  try {
    state.sources = await invoke("sources");
  } catch (e) {
    notify(String(e), { error: true });
  }
  for (const kind of KINDS) {
    const names = state.sources.filter((s) => s.kind === kind).map((s) => s.name);
    const select = $(kind);
    select.replaceChildren(
      new Option("Off", "off"),
      new Option(kind === "microphone" ? "Default microphone" : "Default speakers", "default"),
      ...names.map((name) => new Option(name, `=${name}`)),
    );
    select.value = choiceOf(kind);
    // The device is gone: the default takes its place. The choice stays saved for when it is back.
    if (!select.value) select.value = "default";
  }
}

/** What to listen to: none, one, or both. */
function chosenSources() {
  return KINDS.filter((kind) => $(kind).value !== "off").map((kind) => {
    const { value } = $(kind);
    return { kind, name: value === "default" ? null : value.slice(1) };
  });
}

// ---- transcript ----

const isBreak = (w) => w.text.trim() === "";
const clock = (s) => {
  const t = Math.max(0, Math.floor(s));
  const mm = String(Math.floor(t / 60) % 60).padStart(2, "0");
  const ss = String(t % 60).padStart(2, "0");
  return t >= 3600 ? `${Math.floor(t / 3600)}:${mm}:${ss}` : `${mm}:${ss}`;
};

/** Words as text, given what stands before them. */
function textOf(words, before = "") {
  let out = "";
  for (const w of words) {
    const last = out || before;
    if (!w.join && last && !last.endsWith("\n")) out += " ";
    out += w.text;
  }
  return out;
}

/** The paragraph being written: {node, final, open} */
let para = null;

const SPEAKERS = { you: "You", others: "Others" };

/** When each speaker's unfinished paragraph came into view: it is drawn anew with every word, but enters only once. */
const entered = new Map();
const ENTRANCE = 420;
const still = matchMedia("(prefers-reduced-motion: reduce)");

function enter(node, since) {
  const elapsed = performance.now() - since;
  if (still.matches || elapsed >= ENTRANCE) return;
  node.animate(
    [{ opacity: 0, transform: "translateY(10px)", filter: "blur(3px)" }, { opacity: 1, transform: "none", filter: "none" }],
    { duration: ENTRANCE, easing: "cubic-bezier(.16, 1, .3, 1)" },
  ).currentTime = elapsed;
}

function newParagraph({ start, speaker }, line) {
  const node = element("div", line ? "para line" : "para");
  const p = element("p");
  p.dir = "auto";
  const final = document.createTextNode("");
  const open = element("span", "open");
  p.append(final, open);
  const margin = element("div", "margin");
  if (speaker) {
    node.classList.add("said");
    margin.append(element("span", `who ${speaker}`, SPEAKERS[speaker]));
  }
  margin.append(element("time", "", clock(start)));
  node.append(margin, p);
  $("transcript").append(node);
  para = { node, final, open, speaker };
}

function appendWords(words, animated = false) {
  let line = false;
  for (const w of words) {
    if (isBreak(w)) {
      para = null;
      line = !w.text.includes("\n\n");
      continue;
    }
    if (!para) {
      newParagraph(w, line);
      if (animated) enter(para.node, entered.get(w.speaker) ?? performance.now());
      entered.delete(w.speaker);
    }
    para.final.appendData(textOf([w], para.final.data));
  }
}

/** Each speaker's unfinished words: after their final ones if those come last, else in a paragraph of their own. */
function showOpen() {
  document.querySelectorAll(".para.unfinished").forEach((el) => el.remove());
  document.querySelectorAll(".open").forEach((el) => { el.textContent = ""; });
  const last = para;
  for (const words of openBySpeaker()) {
    if (!last || last.speaker !== words[0].speaker) {
      const { speaker } = words[0];
      newParagraph(words[0], false);
      para.node.classList.add("unfinished");
      if (!entered.has(speaker)) entered.set(speaker, performance.now());
      enter(para.node, entered.get(speaker));
      para.open.textContent = textOf(words);
    } else {
      last.open.textContent = textOf(words, last.final.data);
    }
  }
  para = last;
}

function openBySpeaker() {
  return [undefined, ...Object.keys(SPEAKERS)]
    .map((speaker) => state.open.filter((w) => w.speaker === speaker))
    .filter((words) => words.length)
    .sort((a, b) => a[0].start - b[0].start);
}

/** Everything as text, with a name wherever another speaker begins (as in saved text files). */
function wholeText() {
  const paragraphs = [[]];
  for (const w of state.words) {
    paragraphs.at(-1).push(w);
    if (isBreak(w)) paragraphs.push([]);
  }
  let out = "";
  let before;
  for (const words of [...paragraphs.filter((p) => p.length), ...openBySpeaker()]) {
    const { speaker } = words[0];
    if (speaker !== before && out && !out.endsWith("\n")) out += "\n\n";
    if (speaker && speaker !== before) out += `${SPEAKERS[speaker]}: ${textOf(words)}`;
    else out += textOf(words, out);
    before = speaker;
  }
  return out.trim();
}

/** Keeps the newest text in view, unless the reader scrolled up. */
function following(change) {
  const page = $("page");
  const atEnd = page.scrollHeight - page.scrollTop - page.clientHeight < 60;
  change();
  if (atEnd) page.scrollTop = page.scrollHeight;
  sendCaptions();
  $("empty").hidden = state.words.length + state.open.length > 0 || state.job !== null;
}

function showTranscript() {
  following(() => {
    $("transcript").replaceChildren();
    para = null;
    appendWords(state.words);
    showOpen();
  });
}

/** Empties the page; what was there can be brought back. */
function clearTranscript(name = "Transcript") {
  hideNotice();
  if (state.words.length) state.past.push({ words: state.words, name: state.name });
  state.words = [];
  state.open = [];
  state.name = name;
  showTranscript();
  keep();
}

/** Back to the transcript before this one. */
function bringBack() {
  if (state.job || !state.past.length) return;
  hideNotice();
  const current = { words: state.words, name: state.name };
  ({ words: state.words, name: state.name } = state.past.pop());
  if (current.words.length) state.past.unshift(current);
  showTranscript();
  refresh();
  keep();
}

let keepTimer = 0;

/** Remembers the transcript, for after the window was closed or reloaded. */
function keep() {
  clearTimeout(keepTimer);
  keepTimer = setTimeout(() => {
    try {
      localStorage.setItem("transcript", JSON.stringify({ words: state.words, name: state.name }));
    } catch {
      // Too long for the browser's storage. An older transcript must not come back in its place.
      localStorage.removeItem("transcript");
    }
  }, 300);
}

function restore() {
  try {
    const kept = JSON.parse(localStorage.getItem("transcript"));
    if (kept?.words?.length) ({ words: state.words, name: state.name } = kept);
  } catch { /* unreadable: start empty */ }
  showTranscript();
}

async function copy() {
  try {
    await navigator.clipboard.writeText(wholeText());
    notify("Copied.", { brief: true });
    $("copy").classList.add("done");
    setTimeout(() => $("copy").classList.remove("done"), 1600);
  } catch (e) {
    notify(`Couldn't copy: ${e.message}`, { error: true });
  }
}

async function save(format) {
  try {
    const path = await invoke("save_transcript", { words: state.words, format, name: state.name });
    if (path) notify(`Saved to ${path}`, { brief: true });
  } catch (e) {
    notify(String(e), { error: true });
  }
}

// ---- transcribing ----

async function begin(kind, command, args, name) {
  const id = ++state.jobs;
  const last = state.words.at(-1);
  // Speaking again goes on below, with later times; a file starts a new transcript.
  // The last word on the page need not be the last one heard: speakers overlap.
  const end = state.words.reduce((latest, w) => Math.max(latest, w.end), 0);
  const offset = kind === "live" && last ? Math.ceil(end) + 1 : 0;
  if (offset && !isBreak(last)) {
    const gap = { text: "\n\n", start: end, end, join: true };
    state.words.push(gap);
    appendWords([gap]);
  }
  state.job = { id, kind, name, base: state.words.length, offset, heard: false, ready: false, stopping: false, position: 0, duration: null, started: 0 };
  refresh();
  showTranscript();
  try {
    await invoke(command, { job: id, ...args });
  } catch (e) {
    state.job = null;
    notify(String(e), { error: true });
    showTranscript();
    refresh();
  }
}

function startLive() {
  if (!state.language) {
    openLanguages("Which language will be spoken?", startLive);
    return;
  }
  if (state.job) return;
  hideNotice();
  const sources = chosenSources();
  if (sources.length === 0) {
    notify("There is nothing to listen to. Turn on the microphone, the sound from apps, or both.", { error: true });
    return;
  }
  if (!modelOf(state.language.model).installed) {
    // Minutes may pass until it's there: never turn on the microphone by itself then.
    const { name } = infoOf(state.language);
    withModel(state.language, () => notify(`${name} is ready.`, { action: "Start listening", run: startLive }));
    return;
  }
  begin("live", "start_live", { sources, language: state.language });
}

function startFile(path, language = state.language) {
  if (state.job) {
    notify("Something is already being transcribed. Stop it first.", { error: true });
    return;
  }
  hideNotice();
  const run = () => {
    if (state.job) return;
    state.path = path;
    const name = path.split(/[\\/]/).pop().replace(/\.[^.]+$/, "") || "Transcript";
    begin("file", "start_file", { path, language }, name);
  };
  if (language) withModel(language, run);
  else run();
}

function stop() {
  if (!state.job || state.job.stopping) return;
  state.job.stopping = true;
  invoke("stop", { job: state.job.id });
  refresh();
}

function onJob({ payload: e }) {
  const job = state.job;
  if (!job || e.job !== job.id) return;
  const words = e.words?.map((w) => ({ ...w, start: w.start + job.offset, end: w.end + job.offset }));
  switch (e.type) {
    case "ready":
      job.ready = true;
      levels.fill(0);
      drawLevels();
      job.started = performance.now();
      refresh();
      break;
    case "commit":
      if (job.kind === "file" && !job.heard) {
        // Only now that the file gives something may it take the place of the previous transcript.
        job.replaced = state.words.length > 0;
        clearTranscript(job.name);
        job.base = 0;
      }
      job.heard = true;
      keep();
      state.words.push(...words);
      following(() => appendWords(words, true));
      if (job.kind === "file") refresh();
      break;
    case "partial":
      state.open = [...state.open.filter((w) => w.speaker !== (e.speaker ?? undefined)), ...words];
      following(showOpen);
      break;
    case "revise":
      job.heard = true;
      if (job.base + e.from === state.words.length) {
        // The usual case. Not drawing everything anew keeps what the reader has selected.
        state.words.push(...words);
        following(() => { appendWords(words, true); showOpen(); });
      } else {
        state.words = [...state.words.slice(0, job.base + e.from), ...words];
        showTranscript();
      }
      keep();
      break;
    case "level":
      showLevel(e.rms);
      showActivity();
      break;
    case "progress":
      job.position = e.position;
      job.duration = e.duration;
      showActivity();
      break;
    case "detected": {
      const language = { model: e.model, code: e.code };
      if (e.installed) {
        job.found = infoOf(language).name;
        showActivity();
      } else {
        job.outcome = () => {
          const info = infoOf(language);
          notify(`This sounds like ${info.name}, which isn't on this PC yet.`, {
            action: `Download it, ${megabytes(modelOf(e.model).bytes)}`,
            run: () => startFile(state.path, language),
          });
        };
      }
      break;
    }
    case "undetected":
      job.outcome = () =>
        notify(e.speech ? "The language of this file isn't clear." : "No speech was found near the start of this file.", {
          action: "Choose the language",
          run: () => openLanguages("Which language is spoken in the file?", () => startFile(state.path)),
        });
      break;
    case "failed":
      finish(() => notify(e.message, { error: true }));
      break;
    case "done":
      finish(
        job.outcome ??
          (() => {
            if (e.cancelled) notify("Stopped before the end of the file.");
            else if (!job.heard) notify("No speech was heard.");
            else if (job.replaced) notify("The previous transcript was replaced.", { action: "Bring it back", run: bringBack });
          }),
      );
      break;
  }
}

function finish(then) {
  const { heard } = state.job;
  state.job = null;
  state.open = [];
  if (!heard && state.words.length && isBreak(state.words.at(-1))) state.words.pop();
  showTranscript();
  keep();
  refresh();
  then();
}

// ---- floating window ----

function sendCaptions() {
  if (!state.floating) return;
  const { job } = state;
  const live = job?.kind === "live";
  const status = live
    ? job.ready ? "Listening. The text appears here." : "Getting ready…"
    : job ? "Transcribing a file…" : "Press the microphone to start. Drag this window anywhere.";
  emitTo("float", "captions", {
    lines: captions(state.words, openBySpeaker()),
    live,
    canListen: !$("listen").disabled && (live || !job),
    status,
  });
}

function toggleFloat() {
  invoke("float", { show: !state.floating }).catch((e) => notify(String(e), { error: true }));
}

function showFloating({ payload }) {
  state.floating = payload;
  $("float").setAttribute("aria-pressed", payload);
  sendCaptions();
}

/** Start or stop, pressed in the floating window. */
function onFloatPress() {
  if (state.job) {
    stop();
    return;
  }
  startLive();
  // a language or a source is missing: that is chosen here
  if (!state.job) invoke("show_main");
}

// ---- window ----

/** The last seconds of sound, newest at the end. */
const levels = Array(32).fill(0);

function showLevel(rms) {
  // −60 dB … −10 dB fills the meter
  const level = Math.min(1, Math.max(0, (20 * Math.log10(rms + 1e-6) + 60) / 50));
  levels.push(level);
  levels.shift();
  drawLevels();
}

function drawLevels() {
  [...$("meter").children].forEach((bar, i) => { bar.style.transform = `scaleY(${0.1 + 0.9 * levels[i]})`; });
}

function showActivity() {
  const { job } = state;
  const progress = $("progress");
  let status = "";
  let fraction = null;
  if (job?.kind === "live") {
    status = job.stopping ? "Finishing…" : job.ready ? clock((performance.now() - job.started) / 1000) : "Getting ready…";
  } else if (job) {
    status = job.stopping ? "Stopping…" : job.ready ? clock(job.position) : state.language || job.found ? "Getting ready…" : "Finding the language…";
    if (job.ready && job.duration) {
      status += ` of ${clock(job.duration)}`;
      fraction = Math.min(1, job.position / job.duration);
    }
    if (job.found) status += `, ${job.found}`;
  } else if (state.downloads.size) {
    const id = state.downloads.has(state.waiting?.model) ? state.waiting.model : state.downloads.keys().next().value;
    const model = modelOf(id);
    status = `Downloading ${[...new Set(model.langs.map((l) => l.name))].join(", ")}: ${sizeLabel(model)}`;
    fraction = state.downloads.get(id) / model.bytes;
  }
  $("status").textContent = status;
  $("status").title = status;
  $("meter").hidden = !(job?.kind === "live" && job.ready && !job.stopping);
  progress.hidden = fraction === null;
  if (fraction !== null) progress.value = fraction;
}

function refresh() {
  const { job } = state;
  const listenButton = $("listen");
  listenButton.textContent = job ? "Stop" : "Start listening";
  listenButton.classList.toggle("live", job?.kind === "live");
  listenButton.disabled = Boolean(job?.stopping) || (!job && state.waiting !== null);
  $("open").disabled = Boolean(job) || state.waiting !== null;
  $("language").disabled = $("microphone").disabled = $("playback").disabled = Boolean(job);
  const words = state.words.length > 0;
  $("copy").disabled = !words && state.open.length === 0;
  $("save").disabled = !words || Boolean(job);
  const back = !words && state.past.length > 0;
  $("clear").textContent = back ? "Bring back" : "Clear";
  $("clear").disabled = Boolean(job) || (!words && !back);
  if ($("languages").open) showLanguages();
  showActivity();
  sendCaptions();
}

let noticeTimer = 0;

function notify(text, { error = false, action, run, brief = false } = {}) {
  clearTimeout(noticeTimer);
  $("notice-text").textContent = text;
  $("notice").classList.toggle("error", error);
  const button = $("notice-action");
  button.hidden = !action;
  button.textContent = action ?? "";
  button.onclick = () => { hideNotice(); run(); };
  $("notice").hidden = false;
  if (brief) noticeTimer = setTimeout(hideNotice, 4000);
}

function hideNotice() {
  clearTimeout(noticeTimer);
  $("notice").hidden = true;
}

async function pickFile() {
  const path = await invoke("pick_file");
  if (path) startFile(path);
}

function bind() {
  $("listen").onclick = () => (state.job ? stop() : startLive());
  $("open").onclick = pickFile;
  $("copy").onclick = copy;
  $("float").onclick = toggleFloat;
  $("clear").onclick = () => {
    if (state.words.length) clearTranscript();
    else bringBack();
    refresh();
  };
  $("save").onchange = (e) => { const format = e.target.value; e.target.value = ""; save(format); };
  for (const kind of KINDS) $(kind).onchange = (e) => localStorage.setItem(kind, e.target.value);
  $("notice-close").onclick = hideNotice;
  $("language").onclick = () => openLanguages();
  $("search").oninput = showLanguages;
  $("languages-close").onclick = () => $("languages").close();
  $("languages").onclick = (e) => { if (e.target === $("languages")) $("languages").close(); };
  navigator.mediaDevices?.addEventListener("devicechange", loadSources);
  window.addEventListener("focus", () => { if (!state.job) loadSources(); });
  window.addEventListener("contextmenu", (e) => { if (!e.target.closest("#transcript, input")) e.preventDefault(); });
  window.addEventListener("keydown", (e) => {
    // the browser's reload
    if (e.key === "F5" || (e.ctrlKey && e.key.toLowerCase() === "r")) return e.preventDefault();
    if (!e.ctrlKey || e.repeat || $("languages").open) return;
    const press = { o: "open", l: "language", enter: "listen" }[e.key.toLowerCase()] ?? (e.shiftKey ? { c: "copy", f: "float" }[e.key.toLowerCase()] : null);
    if (!press) return;
    e.preventDefault();
    $(press).click();
  });
}

async function main() {
  bind();
  $("meter").append(...levels.map(() => element("i")));
  await Promise.all([
    listen("job", onJob),
    listen("download", onDownload),
    listen("float", showFloating),
    listen("float-ready", sendCaptions),
    listen("float-press", onFloatPress),
    listen("tauri://drag-enter", () => { $("drop").hidden = false; }),
    listen("tauri://drag-leave", () => { $("drop").hidden = true; }),
    listen("tauri://drag-drop", ({ payload }) => {
      $("drop").hidden = true;
      if (payload.paths.length > 1) notify("One file at a time, please. Transcribing the first.");
      if (payload.paths.length) startFile(payload.paths[0]);
    }),
  ]);
  await invoke("reset");
  restore();
  state.models = await invoke("library");
  state.language = firstLanguage();
  showLanguage();
  await loadSources();
  refresh();
}

main().catch((e) => notify(`TinyASR couldn't start: ${e}`, { error: true }));
