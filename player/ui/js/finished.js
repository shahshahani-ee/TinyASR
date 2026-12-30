// What happens when the last file was played to its end.

import { isOn } from "./options.js";
import * as player from "./player.js";
import { isSeeking } from "./seekbar.js";
import { complain, invoke, toast } from "./util.js";

export const ACTIONS = { none: "Do Nothing", exit: "Exit Tiny Player", "shut-down": "Shut Down the PC", sleep: "Sleep", hibernate: "Hibernate" };
const SURE = 700; // ms at the end until it counts: someone may only be dragging past it
/** Not kept for the next start, when nobody would think of it any more. */
let action = "none";
let shuttingDown = false;

export const finishedAction = () => action;

export function setFinishedAction(next) {
  action = next;
  if (shuttingDown) invoke("power", { action: "stay" }).catch(complain);
  shuttingDown = false;
  toast(`When the playlist ends: ${ACTIONS[next].toLowerCase()}`);
}

export function nextFinishedAction() {
  const all = Object.keys(ACTIONS);
  setFinishedAction(all[(all.indexOf(action) + 1) % all.length]);
}

async function finish() {
  if (!player.flag("eof-reached") || !player.isPlaying() || isSeeking()) return;
  if (isOn("close-at-end") || action !== "none") await player.command("stop");
  if (action === "exit") return invoke("window_button", { button: "close" }).catch(complain);
  if (action === "none") return;
  if (action === "shut-down") {
    shuttingDown = true;
    toast("The PC shuts down in a minute. To stop it: Misc > When Playback Finished > Do Nothing", 60_000);
  }
  invoke("power", { action }).catch((e) => { shuttingDown = false; complain(e); });
}

export const startFinished = () => player.watch("eof-reached", () => { if (player.flag("eof-reached")) setTimeout(finish, SURE); });
