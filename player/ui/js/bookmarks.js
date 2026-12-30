// Places in files the viewer wants to find again.

import * as player from "./player.js";
import { clock, saved, toast } from "./util.js";

const FILES = 200; // the ones used last are kept
const SAME = 1; // s
/** Going back shortly after a mark means the one before it. */
const JUST = 2; // s

const every = () => saved.get("bookmarks", {});
/** Those of the current file, in order. */
export const bookmarks = () => every()[player.text("path")] ?? [];

function keep(times) {
  const { [player.text("path")]: _, ...others } = every();
  const all = [...Object.entries(others), ...(times.length ? [[player.text("path"), times]] : [])];
  saved.set("bookmarks", Object.fromEntries(all.slice(-FILES)));
  document.dispatchEvent(new Event("bookmarks"));
}

export function addBookmark() {
  if (!player.isPlaying() || !player.text("path")) return;
  const now = player.number("time-pos") ?? 0;
  if (bookmarks().some((t) => Math.abs(t - now) < SAME)) return toast("There is a bookmark here already");
  keep([...bookmarks(), now].sort((a, b) => a - b));
  toast(`Bookmark at ${clock(now)}`);
}

export const removeBookmark = (time) => keep(bookmarks().filter((t) => t !== time));
export const clearBookmarks = () => keep([]);

/** To the next (1) or last (-1) bookmark or chapter. */
export function toMark(direction) {
  if (!player.isPlaying()) return;
  const now = player.number("time-pos") ?? 0;
  const all = [...player.json("chapter-list", []).map((c) => c.time), ...bookmarks()].sort((a, b) => a - b);
  const to = direction > 0 ? all.find((t) => t > now + 0.1) : all.findLast((t) => t < now - JUST);
  if (to === undefined) return toast(all.length ? "No more bookmarks or chapters" : "There are no bookmarks or chapters");
  player.command("seek", to, "absolute+exact");
  toast(clock(to));
}
