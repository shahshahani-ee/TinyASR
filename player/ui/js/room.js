// Where the picture is: between the bars and beside the playlist. In full screen, the bars come and go over it.

import * as player from "./player.js";
import { $, complain, invoke } from "./util.js";

const isFull = () => document.body.classList.contains("full");
const listed = () => ($("playlist").hidden ? 0 : $("playlist").offsetWidth);

/** What is around the picture in a window, in px. */
export const around = () => ({ width: listed(), height: $("top").offsetHeight + $("bar").offsetHeight });

export function makeRoom() {
  const height = (id) => (isFull() ? 0 : $(id).offsetHeight / innerHeight).toFixed(4);
  player.set("video-margin-ratio-top", height("top"));
  player.set("video-margin-ratio-bottom", height("bar"));
  invoke("leave_room", { width: listed() }).catch(complain);
}

export function startRoom() {
  makeRoom();
  addEventListener("resize", makeRoom);
  document.addEventListener("full", makeRoom);
}
