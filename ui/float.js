"use strict";

const { invoke } = window.__TAURI__.core;
const { listen, emitTo } = window.__TAURI__.event;
const $ = (id) => document.getElementById(id);
const SPEAKERS = { you: "You", others: "Others" };
const ENTRANCE = { duration: 380, easing: "cubic-bezier(.16, 1, .3, 1)" };
const still = matchMedia("(prefers-reduced-motion: reduce)");

/** key → {node, final, open} of the lines shown */
const shown = new Map();

function addLine({ key, speaker }) {
  const node = document.createElement("p");
  node.dir = "auto";
  node.dataset.tauriDragRegion = "";
  if (speaker) {
    const who = document.createElement("b");
    who.className = speaker;
    who.textContent = SPEAKERS[speaker];
    node.append(who, " ");
  }
  const final = document.createTextNode("");
  const open = document.createElement("span");
  open.dataset.tauriDragRegion = "";
  node.append(final, open);
  $("lines").append(node);
  if (!still.matches) node.animate([{ opacity: 0, transform: "translateY(12px)" }, { opacity: 1, transform: "none" }], ENTRANCE);
  const line = { node, final, open, speaker };
  shown.set(key, line);
  return line;
}

function showLines(lines) {
  const keys = new Map(lines.map((l) => [l.key, l]));
  for (const [key, line] of shown) {
    if (keys.has(key) && keys.get(key).speaker === line.speaker) continue;
    line.node.remove();
    shown.delete(key);
  }
  for (const l of lines) {
    const line = shown.get(l.key) ?? addLine(l);
    if (line.final.data !== l.final) line.final.data = l.final;
    if (line.open.textContent !== l.open) line.open.textContent = l.open;
  }
  // a line that was replaced comes back at the end
  const nodes = lines.map((l) => shown.get(l.key).node);
  if (nodes.some((n, i) => $("lines").children[i] !== n)) $("lines").append(...nodes);
}

function show({ lines, live, canListen, status }) {
  showLines(lines);
  const listenButton = $("listen");
  listenButton.className = live ? "live" : "";
  listenButton.disabled = !canListen;
  listenButton.title = listenButton.ariaLabel = live ? "Stop listening" : "Start listening";
  $("hint").textContent = lines.length ? "" : status;
  $("meter").hidden = !live;
}

function showLevel(rms) {
  const level = Math.min(1, Math.max(0, (20 * Math.log10(rms + 1e-6) + 60) / 50));
  [...$("meter").children].forEach((bar, i) => { bar.style.transform = `scaleY(${0.15 + 0.85 * level * [0.6, 1, 0.75][i]})`; });
}

async function main() {
  $("meter").append(...[0, 1, 2].map(() => document.createElement("i")));
  $("listen").onclick = () => emitTo("main", "float-press");
  $("main").onclick = () => invoke("show_main");
  $("close").onclick = () => invoke("float", { show: false });
  await Promise.all([
    listen("captions", ({ payload }) => show(payload)),
    listen("job", ({ payload }) => { if (payload.type === "level") showLevel(payload.rms); }),
  ]);
  await emitTo("main", "float-ready");
}

main().catch((e) => { $("hint").textContent = `The live text couldn't start: ${e}`; });
