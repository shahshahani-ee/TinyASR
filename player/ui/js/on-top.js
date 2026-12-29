// Whether the window stays on top of the others: never, always, or only while something plays.

import * as player from "./player.js";
import { $, complain, invoke, toast } from "./util.js";

export const MODES = { off: "Off", always: "Always", playing: "While playing", full: "While playing in full screen" };
let mode = "off";
let now = false;

export const topMode = () => mode;

function apply() {
  const plays = player.isPlaying() && !player.flag("pause");
  const on = mode === "always" || (plays && (mode === "playing" || (mode === "full" && document.body.classList.contains("full"))));
  $("window-pin").classList.toggle("on", mode !== "off");
  if (on === now) return;
  now = on;
  invoke("on_top", { on }).catch(complain);
}

export function setTop(next) {
  mode = next;
  apply();
  toast(`Stay on top: ${MODES[mode]}`);
}

export function cycleTop() {
  const all = Object.keys(MODES);
  setTop(all[(all.indexOf(mode) + 1) % all.length]);
}

export function startOnTop() {
  $("window-pin").onclick = cycleTop;
  player.watch(["pause", "idle-active"], apply);
  document.addEventListener("full", apply);
}
