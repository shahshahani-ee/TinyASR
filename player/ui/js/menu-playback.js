// The Playback menu.

import * as act from "./actions.js";
import * as marks from "./bookmarks.js";
import { openDialog } from "./dialog.js";
import { LINE, item, sub } from "./menu-parts.js";
import * as options from "./options.js";
import * as player from "./player.js";
import { listItems } from "./playlist.js";
import * as skip from "./skip.js";
import { clock } from "./util.js";

const near = (name, value) => Math.abs((player.number(name) ?? 0) - value) < 0.005;
export const option = (name, key = "") => item(options.label(name), key, () => options.toggle(name), { on: options.isOn(name) });

export function chapters() {
  const [film, own] = [player.json("chapter-list", []), marks.bookmarks()];
  return [item("Add Bookmark", "P", marks.addBookmark), item("Previous Bookmark/Chapter", "Shift+PgUp", () => marks.toMark(-1), { off: !film.length && !own.length }), item("Next Bookmark/Chapter", "Shift+PgDn", () => marks.toMark(1), { off: !film.length && !own.length }),
    sub("Remove Bookmark", own.map((t) => item(clock(t), "", () => marks.removeBookmark(t))), !own.length), item("Clear All Bookmarks", "", marks.clearBookmarks, { off: !own.length }),
    own.length ? LINE : null, ...own.map((t) => item(`Bookmark  ${clock(t)}`, "", () => player.command("seek", t, "absolute+exact"))),
    film.length ? LINE : null, ...film.map((c, i) => item(`${clock(c.time)}  ${c.title || `Chapter ${i + 1}`}`, "", () => player.set("chapter", i), { on: player.number("chapter") === i }))];
}

const jumps = () => [item("Previous frame", "D", () => act.step(true)), item("Next frame", "F", () => act.step()), item("Previous keyframe", "Ctrl+Shift+Left", () => act.toKeyframe(-1)), item("Next keyframe", "Ctrl+Shift+Right", () => act.toKeyframe(1)), LINE,
  item("5 Sec. Backward", "Left", () => act.seekBy(-5)), item("5 Sec. Forward", "Right", () => act.seekBy(5)), item("30 Sec. Backward", "Ctrl+Left", () => act.seekBy(-30)), item("30 Sec. Forward", "Ctrl+Right", () => act.seekBy(30)),
  item("1 Min. Backward", "Shift+Left", () => act.seekBy(-60)), item("1 Min. Forward", "Shift+Right", () => act.seekBy(60)), item("5 Min. Backward", "Ctrl+Alt+Left", () => act.seekBy(-300)), item("5 Min. Forward", "Ctrl+Alt+Right", () => act.seekBy(300)), LINE,
  item("Starting point", "BackSpace", () => act.seekTo(0)), item("Middle point", "Ctrl+BackSpace", () => act.seekTo(0.5)), item("30 Sec. before ending", "Shift+BackSpace", act.nearEnd), LINE,
  item("Previous subtitle position", "Home", () => player.command("sub-seek", -1)), item("Next subtitle position", "End", () => player.command("sub-seek", 1)), item("Current subtitle position", "Ctrl+Home", () => player.command("sub-seek", 0)), LINE,
  option("keyframes"), item("Jump to Specified Time...", "G", () => openDialog("jump"))];

const speeds = () => [item("Default", "Z", () => act.setSpeed(1)), item("Decrease speed", "X", () => act.changeSpeed(-0.1)), item("Increase speed", "C", () => act.changeSpeed(0.1)), LINE,
  ...act.SPEEDS.map((s) => item(`${s}x`, "", () => act.setSpeed(s), { on: near("speed", s) })), LINE, option("keep-pitch")];

function skipping() {
  const { on, intro, ending, chapters: named } = skip.setup();
  return [item("Enable Skip Feature", "Shift+'", skip.toggleSkip, { on }), item(`Skip Intro: ${clock(intro)}`, "", () => openDialog("skip")), item(`Skip Ending: ${clock(ending)}`, "", () => openDialog("skip")),
    item("Skip Intro and Ending Chapters", "", () => skip.change({ chapters: !named }), { on: named }), LINE, item("Skip Setup...", "'", () => openDialog("skip"))];
}

export function repeats() {
  const [a, b] = ["a", "b"].map((p) => player.number(`ab-loop-${p}`) !== null);
  return [item("Set Starting Point (A)", "[", act.loopFrom), item("Reset Point A", "Shift+[", () => act.resetLoop("a"), { off: !a }), item("Move Point A 0.1 Sec. Backward", "Ctrl+[", () => act.moveLoop(["a"], -0.1), { off: !a }), item("Move Point A 0.1 Sec. Forward", "Alt+[", () => act.moveLoop(["a"], 0.1), { off: !a }), LINE,
    item("Set Ending Point (B)", "]", act.loopTo), item("Reset Point B", "Shift+]", () => act.resetLoop("b"), { off: !b }), item("Move Point B 0.1 Sec. Backward", "Ctrl+]", () => act.moveLoop(["b"], -0.1), { off: !b }), item("Move Point B 0.1 Sec. Forward", "Alt+]", () => act.moveLoop(["b"], 0.1), { off: !b }), LINE,
    item("Move A-B Points 0.1 Sec. Backward", "Ctrl+Alt+[", () => act.moveLoop(["a", "b"], -0.1), { off: !a || !b }), item("Move A-B Points 0.1 Sec. Forward", "Ctrl+Alt+]", () => act.moveLoop(["a", "b"], 0.1), { off: !a || !b }),
    item("Repeat Current Subtitle Section", "Ctrl+\\", act.loopSubtitle, { off: player.number("sub-start") === null }), item("Stop A-B Section Repeat", "\\", act.clearLoop, { off: !a && !b })];
}

export function playback() {
  const off = !player.isPlaying();
  const repeat = (label, how) => item(label, "", () => act.setRepeat(how), { on: act.isRepeat(how) });
  return [item("Play/Pause Playback", "Space", act.playPause), LINE, item("Play Previous Item", "PgUp", () => player.command("playlist-prev"), { off }), item("Play Next Item", "PgDn", () => player.command("playlist-next"), { off }), LINE,
    sub("Chapter/Bookmark", chapters(), off), sub("Jump (to)", jumps(), off), sub("Speed", speeds(), off), sub("Skip", skipping()), sub("Playlist", listItems()), sub("A-B Repeat", repeats(), off),
    sub("Repeat Playback", [item("Cycle Repeat Playback", "", act.nextRepeat), LINE, repeat("Disable", act.NO_REPEAT), repeat("Enable: Repeat playlist", act.REPEAT_LIST), repeat("Enable: Repeat playing item", act.REPEAT_FILE)]),
    sub("Seamless Playback", [option("preload")]), LINE,
    ...options.PLAYBACK.map((name) => (name ? option(name) : LINE)), LINE, item("Playback Settings...", "", () => openDialog("playback"))];
}
