// Pictures of the film over the seek bar. One is asked for at a time, always the one that is wanted last.

import * as player from "./player.js";
import { $, invoke } from "./util.js";

const PLACES = 240; // different pictures along the whole film, at most
const SHORTEST = 1; // s between two of them
const FAILURES = 3; // in a row, until no more are asked for

let pictures = new Map(); // place → address of the picture
let wanted = null;
let busy = false;
let failures = 0;
let film = 0; // counts up, so that a late picture of the last film is not taken for this one's

export function forgetPreviews() {
  film += 1;
  for (const url of pictures.values()) URL.revokeObjectURL(url);
  pictures = new Map();
  wanted = null;
  failures = 0;
  $("preview").hidden = true;
}

function show(url, arranged) {
  const image = $("preview");
  image.onload = () => { image.hidden = false; arranged(); };
  if (image.src !== url) image.src = url;
  image.classList.remove("old");
}

/** Shows the picture at `time` as soon as it is there; `arranged` is called when it has taken its place. */
export function showPreview(time, arranged) {
  const step = Math.max(SHORTEST, (player.number("duration") ?? 0) / PLACES);
  const place = Math.floor(time / step);
  wanted = { place, time: (place + 0.5) * step, arranged };
  const url = pictures.get(place);
  if (url) return show(url, arranged);
  // better a dimmed one from nearby than none
  $("preview").classList.add("old");
  if (!busy) fetchWanted();
}

async function fetchWanted() {
  if (!player.hasVideo() || failures >= FAILURES) return;
  busy = true;
  const { place, time } = wanted;
  const asked = film;
  try {
    const picture = await invoke("preview", { time });
    if (asked === film) {
      // none: a stream, for example
      if (!picture.byteLength) failures = FAILURES;
      else { failures = 0; pictures.set(place, URL.createObjectURL(new Blob([picture], { type: "image/jpeg" }))); }
    }
  } catch { if (asked === film) failures += 1; }
  busy = false;
  if (!wanted) return;
  const url = pictures.get(wanted.place);
  if (url) show(url, wanted.arranged);
  else fetchWanted();
}
