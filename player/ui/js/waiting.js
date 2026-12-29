// A note while nothing moves because the network or a slow drive has to deliver first.

import * as player from "./player.js";
import { $, listen } from "./util.js";

const PATIENCE = 700; // ms; most files are there sooner
let opening = false;
let timer;

function draw() {
  const buffering = player.isPlaying() && player.flag("paused-for-cache");
  const part = player.number("cache-buffering-state");
  $("waiting").hidden = !opening && !buffering;
  $("waiting").textContent = opening ? "Opening…" : `Buffering${part === null ? "…" : ` ${part}%`}`;
}

function setOpening(is) {
  clearTimeout(timer);
  opening = false;
  if (is) timer = setTimeout(() => { opening = true; draw(); }, PATIENCE);
  draw();
}

export async function startWaiting() {
  player.watch(["paused-for-cache", "cache-buffering-state", "idle-active"], draw);
  await Promise.all([listen("opening", () => setOpening(true)), listen("loaded", () => setOpening(false)), listen("ended", () => setOpening(false))]);
}
