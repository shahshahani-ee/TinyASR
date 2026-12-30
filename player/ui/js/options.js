// What is either on or off, and stays so for the next start unless it is `brief`.

import * as player from "./player.js";
import { complain, invoke, saved } from "./util.js";

const yes = (on) => (on ? "yes" : "no");
const marks = (name) => (on) => { document.body.classList.toggle(name, on); };

/** `apply` is called when the player starts, and with `true` as well when the viewer changes it. */
const OPTIONS = {
  shuffle: { label: "Use Shuffle Playback Mode", standard: false, apply: async (on, changed) => {
    await player.set("shuffle", yes(on));
    if (changed && player.isPlaying()) await player.command(on ? "playlist-shuffle" : "playlist-unshuffle");
  } },
  "remember-positions": { label: "Remember Playback Positions", standard: true, apply: (on) => player.set("resume-playback", yes(on)) },
  "hide-cursor": { label: "Hide Mouse Cursor during Playback", standard: true, apply: marks("hides-cursor") },
  "no-screensaver": { label: "Prevent Screen Saver during Playback", standard: true, apply: (on) => player.set("stop-screensaver", yes(on)) },
  "close-at-end": { label: "Close Playback when Playlist Ends", standard: false },
  recycle: { label: "Send Played Files to Recycle Bin", standard: false, brief: true, apply: (on) => invoke("recycle_played", { on }).catch(complain) },
  "seek-time": { label: "Show Time on Navigation Bar", standard: true },
  "seek-pictures": { label: "Show Thumbnail Previews on Navigation Bar", standard: true },
  "seek-marks": { label: "Show Markers of Bookmarks/Chapters on Navigation Bar", standard: true, apply: marks("shows-marks") },
  keyframes: { label: "Jump to Keyframes (Faster, Less Exact)", standard: false },
  "keep-pitch": { label: "Keep the Pitch at Other Speeds", standard: true, apply: (on) => player.set("audio-pitch-correction", yes(on)) },
  preload: { label: "Preload the Next File", standard: false, apply: (on) => player.set("prefetch-playlist", yes(on)) },
  "picture-subtitles": { label: "Include Subtitles in Saved Pictures", standard: true },
};
/** Those of the Playback menu, in PotPlayer's order; null is a line. */
export const PLAYBACK = ["shuffle", "remember-positions", "hide-cursor", "no-screensaver", "close-at-end", "recycle", null, "seek-time", "seek-pictures", "seek-marks"];

const brief = new Map();
export const label = (name) => OPTIONS[name].label;
export const isOn = (name) => brief.get(name) ?? (OPTIONS[name].brief ? false : saved.get(name, OPTIONS[name].standard));

export async function toggle(name) {
  const on = !isOn(name);
  if (OPTIONS[name].brief) brief.set(name, on);
  else saved.set(name, on);
  await OPTIONS[name].apply?.(on, true);
}

export const applyOptions = () => Promise.all(Object.keys(OPTIONS).map((name) => OPTIONS[name].apply?.(isOn(name), false)));
