// The line that shows where the playback is and takes it elsewhere.

import { bookmarks } from "./bookmarks.js";
import { isOn } from "./options.js";
import * as player from "./player.js";
import { forgetPreviews, showPreview } from "./previews.js";
import { $, clamp, clock, el } from "./util.js";

const DRAG_STEP = 80; // ms between seeks while dragging
let dragging = false;
let lastSeek = 0;
let hovered = 0;

const duration = () => player.number("duration") ?? 0;
const at = (event) => {
  const box = $("seek").getBoundingClientRect();
  return clamp((event.clientX - box.left) / box.width, 0, 1);
};

function draw(position) {
  const total = duration();
  const part = total ? clamp(position / total, 0, 1) : 0;
  $("played").style.scale = `${part} 1`;
  $("knob").style.left = `${part * 100}%`;
  $("seek").setAttribute("aria-valuemax", Math.round(total));
  $("seek").setAttribute("aria-valuenow", Math.round(position));
  $("seek").setAttribute("aria-valuetext", `${clock(position)} of ${clock(total)}`);
}

function drawBuffered() {
  const total = duration();
  $("buffered").style.scale = `${total ? clamp((player.number("demuxer-cache-time") ?? 0) / total, 0, 1) : 0} 1`;
}

function drawParts() {
  const total = duration();
  const chapters = player.json("chapter-list", []);
  const mark = (time, className) => {
    const node = el("b", { className });
    node.style.left = `${(time / total) * 100}%`;
    return node;
  };
  $("chapters").replaceChildren(...(total ? [...chapters.filter((c) => c.time > 0).map((c) => mark(c.time, "")), ...bookmarks().map((t) => mark(t, "bookmark"))] : []));
  const [a, b] = [player.number("ab-loop-a"), player.number("ab-loop-b")];
  const [from, to] = total && a !== null ? [a / total, (b ?? a) / total] : [0, 0];
  $("loop-part").style.translate = `${from * 100}% 0`;
  $("loop-part").style.scale = `${Math.max(to - from, a === null ? 0 : 0.003)} 1`;
}

function showHover(part) {
  const time = part * duration();
  const chapter = player.json("chapter-list", []).findLast((c) => c.time <= time);
  $("hover").hidden = !isOn("seek-time") && !isOn("seek-pictures");
  $("hover-text").hidden = !isOn("seek-time");
  $("hover-text").textContent = chapter?.title ? `${clock(time)}   ${chapter.title}` : clock(time);
  hovered = part;
  placeHover();
  if (isOn("seek-pictures")) showPreview(time, placeHover);
  else $("preview").hidden = true;
}

function placeHover() {
  const label = $("hover");
  const width = $("seek").clientWidth;
  const half = label.offsetWidth / 2;
  label.style.translate = `${clamp(hovered * width, half, Math.max(half, width - half)) - half}px`;
}

function seekTo(part, last) {
  const now = performance.now();
  if (!last && now - lastSeek < DRAG_STEP) return;
  lastSeek = now;
  player.command("seek", (part * duration()).toFixed(3), last ? "absolute+exact" : "absolute+keyframes");
}

export function startSeekbar() {
  const bar = $("seek");
  bar.onpointerdown = (event) => {
    if (event.button !== 0 || !duration()) return;
    bar.setPointerCapture(event.pointerId);
    dragging = true;
    bar.classList.add("dragging");
    draw(at(event) * duration());
    seekTo(at(event), false);
  };
  bar.onpointermove = (event) => {
    showHover(at(event));
    if (!dragging) return;
    draw(at(event) * duration());
    seekTo(at(event), false);
  };
  bar.onpointerup = (event) => {
    if (!dragging) return;
    dragging = false;
    bar.classList.remove("dragging");
    seekTo(at(event), true);
  };
  bar.onpointercancel = () => { dragging = false; bar.classList.remove("dragging"); };
  player.watch("path", forgetPreviews);
  player.watch(["time-pos", "duration"], () => { if (!dragging) draw(player.number("time-pos") ?? 0); });
  player.watch(["demuxer-cache-time", "duration"], drawBuffered);
  document.addEventListener("bookmarks", drawParts);
  player.watch(["path", "chapter-list", "duration", "ab-loop-a", "ab-loop-b"], drawParts);
}

export const isSeeking = () => dragging;
