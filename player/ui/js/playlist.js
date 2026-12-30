// The panel with the files that play one after another.

import { stop } from "./actions.js";
import { openDialog } from "./dialog.js";
import { popUp } from "./menu-parts.js";
import * as player from "./player.js";
import { makeRoom } from "./room.js";
import { $, clockLong, complain, el, invoke, nameOf, toast } from "./util.js";

/** Lengths (s) are known once a file has played. */
const lengths = new Map();
let chosen = new Set();
let last = 0;

export const isShown = () => !$("playlist").hidden;
const entries = () => player.json("playlist", []);
const name = (entry) => entry.title || nameOf(entry.filename);

export function togglePlaylist(show = !isShown()) {
  $("playlist").hidden = !show;
  document.body.classList.toggle("listing", show);
  for (const id of ["list", "side"]) $(id).setAttribute("aria-expanded", show);
  makeRoom();
  if (show) draw(true);
}

function choose(i, event = {}) {
  // only what is seen: a search may hide some of what lies between
  if (event.shiftKey) chosen = new Set(shown().filter((k) => k >= Math.min(i, last) && k <= Math.max(i, last)));
  else if (event.ctrlKey) chosen = new Set(chosen.has(i) ? [...chosen].filter((c) => c !== i) : [...chosen, i]);
  else chosen = new Set([i]);
  if (!event.shiftKey) last = i;
  showChosen();
}

const shown = () => [...$("entries").querySelectorAll(".entry")].map((row) => Number(row.dataset.at));

// Without drawing the rows again: the second click of a double one must find the same row.
function showChosen() {
  for (const row of $("entries").querySelectorAll(".entry")) row.setAttribute("aria-selected", chosen.has(Number(row.dataset.at)));
}

function draw(center) {
  if (!isShown()) return;
  const all = entries();
  const list = $("entries");
  const wanted = $("list-search").value.trim().toLowerCase();
  const [focused, scrolled] = [document.activeElement?.closest("#entries .entry")?.dataset.at, list.scrollTop];
  list.replaceChildren(...all.map((entry, i) => [entry, i]).filter(([entry]) => name(entry).toLowerCase().includes(wanted)).map(([entry, i]) => {
    const row = el("button", { type: "button", className: "entry", title: entry.filename, onclick: (event) => choose(i, event), ondblclick: () => player.command("playlist-play-index", i) },
      el("span", { textContent: `${i + 1}. ${name(entry)}` }), lengths.has(entry.filename) ? el("small", { textContent: clockLong(lengths.get(entry.filename)) }) : null);
    row.dataset.at = i;
    if (entry.current) row.setAttribute("aria-current", "true");
    row.onkeydown = (event) => onKey(event, i);
    return el("li", {}, row);
  }));
  const seen = new Set(shown());
  chosen = new Set([...chosen].filter((i) => seen.has(i)));
  showChosen();
  list.scrollTop = scrolled;
  if (focused !== undefined) list.querySelector(`[data-at="${Math.min(focused, all.length - 1)}"]`)?.focus();
  if (center) list.querySelector("[aria-current]")?.scrollIntoView({ block: "center" });
  const known = all.map((e) => lengths.get(e.filename) ?? 0).reduce((a, b) => a + b, 0);
  $("list-total").textContent = known ? clockLong(known) : "";
}

async function remove() {
  // from the end, so that the others keep their places
  for (const i of [...chosen].sort((a, b) => b - a)) await player.command("playlist-remove", i);
  chosen = new Set();
}

/** Moves the chosen file to this place. */
async function moveTo(to) {
  const count = entries().length;
  if (chosen.size !== 1) return;
  const [from] = chosen;
  const place = Math.min(Math.max(to(from, count), 0), count - 1);
  if (place === from) return;
  [chosen, last] = [new Set([place]), place];
  // mpv puts the entry before the one that is at the place now
  await player.command("playlist-move", from, place > from ? place + 1 : place);
  $("entries").querySelector(`[data-at="${place}"]`)?.focus();
}

const MOVES = { "list-top": () => 0, "list-up": (i) => i - 1, "list-down": (i) => i + 1, "list-bottom": (_, count) => count - 1 };

const collator = new Intl.Collator(undefined, { numeric: true, sensitivity: "base" });
const extension = (entry) => /\.([^.\\/]+)$/.exec(entry.filename)?.[1] ?? "";
/** Sorts by `values`, one for each entry; equal ones by name. */
function sortBy(values, backwards = false) {
  const names = entries().map(name);
  const compare = (a, b) => (typeof a === "number" ? a - b : collator.compare(a, b));
  const order = names.map((_, i) => i).sort((a, b) => compare(values[a], values[b]) * (backwards ? -1 : 1) || collator.compare(names[a], names[b]));
  // the places now belong to other files
  chosen = new Set();
  return invoke("arrange", { order }).catch(complain);
}

const facts = () => invoke("playlist_facts").catch((e) => { complain(e); return []; });
const sortByFact = async (fact, backwards) => { const all = await facts(); if (all.length === entries().length) await sortBy(all.map((f) => f[fact]), backwards); };

const sorting = () => [{ label: "By name", run: () => sortBy(entries().map(name)) }, { label: "By name, backwards", run: () => sortBy(entries().map(name), true) }, "-",
  { label: "By extension", run: () => sortBy(entries().map(extension)) }, { label: "By size, largest first", run: () => sortByFact("size", true) }, { label: "By date, newest first", run: () => sortByFact("modified", true) }, "-",
  { label: "Shuffle", run: () => player.command("playlist-shuffle") }, { label: "Undo shuffle", run: () => player.command("playlist-unshuffle") }];

async function removeMissing() {
  const missing = (await facts()).flatMap((f, i) => (f.missing ? [i] : []));
  for (const i of missing.reverse()) await player.command("playlist-remove", i);
  toast(missing.length ? `Removed ${missing.length} that ${missing.length === 1 ? "is" : "are"} gone` : "All files are there");
}
const others = () => entries().map((_, i) => i).filter((i) => !chosen.has(i));
const select = (rows) => { chosen = new Set(rows); showChosen(); };
const save = () => invoke("save_playlist").then((done) => { if (done) toast("Playlist saved"); }, complain);
const openList = async () => player.open(await invoke("pick_playlist").catch((e) => { complain(e); return []; }));
const show = (at) => invoke("show_in_folder", { at }).catch(complain);

/** Playlist, in the main menu. */
export function listItems() {
  const none = !entries().length;
  const off = !isShown() || !chosen.size;
  return [{ label: "Open a Playlist...", run: openList }, { label: "Save Playlist As...", off: none, run: save }, "-",
    { label: "Add & Edit", items: [{ label: "Add File(s)...", run: () => player.pickFiles(true) }, { label: "Add Folder...", run: () => player.pickFolder(true) }, { label: "Add URL...", run: () => openDialog("add-address") }, "-", { label: "Open File Location of Selected Item", off: off || chosen.size !== 1, run: () => show([...chosen][0]) }] },
    { label: "Remove", off: none, items: [{ label: "Remove Selected Items", key: "Del", off, run: remove }, { label: "Remove Unselected Items", off, run: () => { select(others()); return remove(); } }, { label: "Remove All but the Playing One", run: () => player.command("playlist-clear") }, { label: "Remove All Items", run: stop }, { label: "Remove Nonexistent Items", run: removeMissing }] },
    { label: "Sort by", off: none, items: sorting() },
    { label: "Select", off: none || !isShown(), items: [{ label: "Select All", key: "Ctrl+A", run: () => select(shown()) }, { label: "Invert Selection", run: () => select(shown().filter((i) => !chosen.has(i))) }] }];
}

const listMenu = () => [{ label: "Play", key: "Enter", off: chosen.size !== 1, run: () => player.command("playlist-play-index", [...chosen][0]) }, "-",
  ...listItems(), "-", { label: "Close Playlist", key: "F6", run: () => togglePlaylist(false) }];

/** Up and Down go through the list, with Alt they move the file. */
function onKey(event, i) {
  const by = { ArrowUp: -1, ArrowDown: 1 }[event.key];
  if (event.key === "Delete") remove();
  else if (event.ctrlKey && event.key.toLowerCase() === "a") select(shown());
  else if (event.key === "Enter" && !event.ctrlKey) player.command("playlist-play-index", i);
  else if (!by) return;
  else if (event.altKey) moveTo((from) => from + by);
  else {
    const rows = [...$("entries").querySelectorAll(".entry")];
    const next = rows[rows.indexOf(event.currentTarget) + by];
    if (next) { next.focus(); choose(Number(next.dataset.at), { shiftKey: event.shiftKey }); }
  }
  event.preventDefault();
  event.stopPropagation();
}

export function startPlaylist() {
  player.watch("playlist", () => draw(false));
  player.watch("duration", () => {
    const [path, length] = [player.text("path"), player.number("duration")];
    if (!path || !length || lengths.get(path) === length) return;
    lengths.set(path, length);
    draw(false);
  });
  for (const id of ["list", "side", "list-close"]) $(id).onclick = () => togglePlaylist();
  for (const [id, to] of Object.entries(MOVES)) $(id).onclick = () => moveTo(to);
  $("list-add").onclick = () => player.pickFiles(true);
  $("list-remove").onclick = remove;
  $("list-sort").onclick = () => popUp(sorting());
  $("list-search").oninput = () => draw(false);
  $("playlist").oncontextmenu = (event) => {
    if (event.target.closest("input")) return;
    event.preventDefault();
    event.stopPropagation();
    const row = event.target.closest(".entry");
    if (row && !chosen.has(Number(row.dataset.at))) choose(Number(row.dataset.at));
    popUp(listMenu());
  };
}
