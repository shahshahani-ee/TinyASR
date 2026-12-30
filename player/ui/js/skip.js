// Leaves out the intro and the ending of films, by their length or by what their chapters are called.

import * as player from "./player.js";
import { clock, saved, toast } from "./util.js";

const NAMES = /^(op|ed|pv)\d*$|\b(intro|opening|ending|outro|credits|preview)\b/i;
/** Shorter files (s, besides what is left out) are played whole. */
const WORTH = 60;

export const setup = () => ({ on: false, intro: 0, ending: 0, chapters: false, ...saved.get("skip", {}) });
export const change = (part) => saved.set("skip", { ...setup(), ...part });

/** Each part is left out once: who goes back to it wants to see it. */
let done = new Set();

export function toggleSkip() {
  const on = !setup().on;
  change({ on });
  toast(`Skipping ${on ? "on" : "off"}`);
}

function leaveOut(name, to) {
  done.add(name);
  player.command("seek", to, "absolute+exact");
  toast(`Skipped to ${clock(to)}`);
}

function look() {
  const { on, intro, ending, chapters } = setup();
  const [now, total] = [player.number("time-pos"), player.number("duration")];
  if (!on || now === null || !total) return;
  const isLong = total > intro + ending + WORTH;
  if (isLong && now < intro && !done.has("intro")) return leaveOut("intro", intro);
  if (isLong && ending && now >= total - ending && !done.has("ending")) return leaveOut("ending", total);
  if (!chapters) return;
  const all = player.json("chapter-list", []);
  const at = all.findLastIndex((c) => c.time <= now);
  if (at >= 0 && NAMES.test(all[at].title ?? "") && !done.has(at)) leaveOut(at, all[at + 1]?.time ?? total);
}

export const resetSkip = () => { done = new Set(); };
/** `isReady`: false while a file is being opened, whose times are still those of the last one. */
export const startSkip = (isReady) => player.watch("time-pos", () => { if (isReady()) look(); });
