// What the player is doing, as mpv's properties, and what can be asked of it.

import { complain, invoke, listen } from "./util.js";

const values = new Map();
const watchers = new Map();

export const text = (name) => values.get(name) ?? null;
export const flag = (name) => values.get(name) === "yes";
export function number(name) {
  const value = values.get(name);
  return value == null || Number.isNaN(Number(value)) ? null : Number(value);
}
export function json(name, otherwise = null) {
  try { return JSON.parse(values.get(name)) ?? otherwise; } catch { return otherwise; }
}

/** Calls `on` after any of these properties changed. "*" stands for all. */
export function watch(names, on) {
  for (const name of [names].flat()) watchers.set(name, [...(watchers.get(name) ?? []), on]);
}

function change(name, value) {
  if (values.get(name) === value) return;
  values.set(name, value);
  for (const on of [...(watchers.get(name) ?? []), ...(watchers.get("*") ?? [])]) on(name);
}

export async function refresh() {
  for (const [name, value] of await invoke("properties")) change(name, value);
}

export async function start() {
  await listen("property", ({ name, value }) => change(name, value));
  await refresh();
}

export const set = (name, value) => invoke("set", { name, value: String(value) }).catch(complain);
export const command = (...args) => invoke("command", { args: args.map(String) }).catch(complain);
export const toggle = (name) => set(name, flag(name) ? "no" : "yes");
export const isPlaying = () => values.get("idle-active") === "no";

export const tracks = (type) => json("track-list", []).filter((t) => t.type === type);
/** The track made from speech. Known by its file (see src/subtitles.rs): a refreshed track loses its title. */
export const isFromSpeech = (track) => (track["external-filename"] ?? "").includes("tiny-player-speech-");

/** The track that is a translation of another one. */
export const isTranslation = (track) => (track["external-filename"] ?? "").includes("tiny-player-translation-");

/** The film that is shown; the cover of a record is none. */
export const film = () => tracks("video").find((t) => t.selected && !t.albumart);
export const hasVideo = () => !!film();
/** Anything is shown, be it a film or a cover. */
export const hasPicture = () => tracks("video").some((t) => t.selected);

export function open(items, add = false) {
  return items.length ? invoke("open", { items, add }).catch(complain) : undefined;
}
export const pickFiles = async (add = false) => open(await invoke("pick_files"), add);
export const pickFolder = async (add = false) => open(await invoke("pick_folder"), add);
