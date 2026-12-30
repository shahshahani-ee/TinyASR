// A note about work that goes on in the background: what it is, how far it has come, and a button to stop it.

import { $, el, icon } from "./util.js";

export function chip(symbol, stop) {
  const text = el("span", { role: "status" });
  const part = el("i");
  const button = el("button", { type: "button", className: "frame", "aria-label": "Stop", title: "Stop", onclick: stop }, icon("close"));
  const node = el("div", { className: "chip", hidden: true }, icon(symbol), text, button, el("div", { className: "progress" }, part));
  $("chips").append(node);
  return {
    /** `label` empty: nothing goes on. `quiet`: goes with the controls in full screen. */
    show(label, done = 0, quiet = false) {
      node.hidden = !label;
      node.classList.toggle("quiet", quiet);
      if (text.textContent !== label) text.textContent = label;
      part.style.scale = `${Math.min(1, done)} 1`;
    },
  };
}
