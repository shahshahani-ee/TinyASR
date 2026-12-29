// The one dialog, whose pages lead into one another. A page is a function that gives { title, items }.

import { watch } from "./player.js";
import { $, el, icon } from "./util.js";

// These change all the time, and no page that shows them needs to be redrawn for it.
const RESTLESS = new Set(["time-pos", "demuxer-cache-time", "video-bitrate"]);
const pages = new Map();
let path = [];
let opener;
let pending;

export const addPages = (more) => { for (const [name, page] of Object.entries(more)) pages.set(name, page); };
export const isOpen = () => !$("dialog").hidden;

/** Opens a page; closes it if it is the one shown. */
export function openDialog(name) {
  if (isOpen() && path.at(-1) === name) return closeDialog();
  if (!isOpen()) opener = document.activeElement;
  path = [name];
  $("dialog").hidden = false;
  draw(true);
}

export function closeDialog() {
  if (!isOpen()) return;
  const inside = $("dialog").contains(document.activeElement);
  $("dialog").hidden = true;
  if (inside && opener !== document.body) opener?.focus({ focusVisible: false });
}

export function goTo(name) {
  path = [...path, name];
  $("dialog").hidden = false;
  draw(true);
}

function goBack() {
  if (path.length < 2) return closeDialog();
  path = path.slice(0, -1);
  draw(true);
}

function choose(item) {
  if (item.page) return goTo(item.page);
  if (!item.stay) closeDialog();
  item.run?.();
}

function itemNode(item) {
  if (item === "-") return el("hr");
  if (item instanceof Node) return item;
  if (item.note) return el("p", { className: "note", textContent: item.note });
  if (item.fact) return el("div", { className: "row" }, el("span", {}, el("small", { textContent: item.fact })), el("b", { textContent: item.value }));
  const button = el("button", { type: "button", className: "item", disabled: !!item.disabled, onclick: () => choose(item) },
    el("span", { textContent: item.label }),
    item.hint ? el("small", { textContent: item.hint }) : null,
    item.page ? icon("forward") : item.on ? icon("check") : null);
  button.dataset.key = item.label;
  if (item.on !== undefined) button.setAttribute("aria-pressed", !!item.on);
  return button;
}

function titleNode(title) {
  const button = (name, label, onclick) => el("button", { type: "button", className: `frame ${name}`, title: label, "aria-label": label, onclick }, icon(name));
  return el("div", { className: "title" }, path.length > 1 ? button("back", "Back", goBack) : null, el("span", { textContent: title }), button("close", "Close", closeDialog));
}

function draw(fresh) {
  const dialog = $("dialog");
  const { title, items } = pages.get(path.at(-1))();
  const key = !fresh && dialog.contains(document.activeElement) ? document.activeElement.dataset.key : null;
  const scrolled = dialog.scrollTop;
  dialog.setAttribute("aria-label", title);
  dialog.replaceChildren(titleNode(title), ...items.filter(Boolean).map(itemNode));
  if (fresh) {
    dialog.scrollTop = 0;
    (dialog.querySelector("input") ?? dialog.querySelector(".item:not(:disabled)") ?? dialog.querySelector("button"))?.focus({ focusVisible: false });
  } else {
    dialog.scrollTop = scrolled;
    if (key) [...dialog.querySelectorAll("[data-key]")].find((n) => n.dataset.key === key)?.focus();
  }
}

/** Draws the page again if it shows something that may have changed. Not while something is typed in it. */
export function redraw() {
  if (!isOpen() || pending) return;
  pending = requestAnimationFrame(() => {
    pending = null;
    if (isOpen() && !document.activeElement?.matches("#dialog input")) draw(false);
  });
}

function onKey(event) {
  if (!isOpen()) return;
  if (event.key === "Escape") goBack();
  else if (event.key === "ArrowDown" || event.key === "ArrowUp") {
    const all = [...$("dialog").querySelectorAll(".item:not(:disabled), .title button, input")];
    const by = event.key === "ArrowDown" ? 1 : -1;
    all[(all.indexOf(document.activeElement) + by + all.length) % all.length]?.focus();
  } else {
    // no shortcut of the player while a dialog is open
    event.stopPropagation();
    return;
  }
  event.preventDefault();
  event.stopPropagation();
}

export function startDialog() {
  watch("*", (name) => { if (!RESTLESS.has(name)) redraw(); });
  addEventListener("keydown", onKey, true);
}
