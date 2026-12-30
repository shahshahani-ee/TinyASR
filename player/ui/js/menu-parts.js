// What menus are made of, and how Windows shows them.

import { complain, invoke, listen } from "./util.js";

const LONGEST = 70; // characters of a name in a menu
/** What the entries of the menu shown last do, by their number. */
let actions = [];
let open = false;
export const isMenuOpen = () => open;

export const LINE = "-";
/** `key` is only shown; what keys do is in keys.js. `on`: with a check mark when true. */
export const item = (label, key, run, { on, off = false } = {}) => ({ label, key, run, on, off });
export const sub = (label, items, off = false) => ({ label, items, off });
const short = (text) => (text.length > LONGEST ? `${text.slice(0, LONGEST - 1)}…` : text);

/** As src/menu.rs wants it; `does` collects what the entries do. */
function toWindows(entry, does) {
  if (entry === LINE) return {};
  // & would underline the next letter
  const text = short(entry.label).replaceAll("&", "&&");
  const enabled = !entry.off;
  if (entry.items) return { text, enabled, items: entry.items.filter(Boolean).map((e) => toWindows(e, does)) };
  const id = does.push(entry.run) - 1;
  return { text: entry.key ? `${text}\t${entry.key}` : text, id, enabled, checked: entry.on };
}

export async function popUp(entries) {
  // over another one, Windows shows none
  if (open) return;
  open = true;
  const does = [];
  const all = entries.filter(Boolean).map((e) => toWindows(e, does));
  actions = does;
  await invoke("popup_menu", { entries: all }).catch(complain);
  open = false;
}

export const startMenus = () => listen("menu", (id) => actions[id]?.());
