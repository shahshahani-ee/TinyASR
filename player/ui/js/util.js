// Small helpers for the page.

const tauri = window.__TAURI__;
export const invoke = tauri.core.invoke;
export const listen = (name, on) => tauri.event.listen(name, ({ payload }) => on(payload));
export const $ = (id) => document.getElementById(id);

/** An element with these properties ("data-…" and "aria-…" as attributes) and children. */
export function el(tag, props = {}, ...children) {
  const node = document.createElement(tag);
  for (const [name, value] of Object.entries(props)) {
    if (name.includes("-")) node.setAttribute(name, value);
    else node[name] = value;
  }
  node.append(...children.filter((c) => c != null));
  return node;
}

export function icon(name) {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("class", "icon");
  svg.setAttribute("aria-hidden", "true");
  const use = document.createElementNS("http://www.w3.org/2000/svg", "use");
  use.setAttribute("href", `#i-${name}`);
  svg.append(use);
  return svg;
}

export function setIcon(button, name) {
  button.querySelector("use").setAttribute("href", `#i-${name}`);
}

export const clamp = (x, low, high) => Math.min(high, Math.max(low, x));

/** 3725 → "1:02:05" */
export function clock(seconds) {
  const s = Math.max(0, Math.floor(seconds || 0));
  const two = (n) => String(n).padStart(2, "0");
  const h = Math.floor(s / 3600);
  const m = Math.floor(s / 60) % 60;
  return h ? `${h}:${two(m)}:${two(s % 60)}` : `${m}:${two(s % 60)}`;
}

/** 65 → "00:01:05", as in the bar and the playlist */
export const clockLong = (seconds) => clock(seconds).padStart(8, "00:00:00".slice(0, 8 - clock(seconds).length));

/** "1:02:03.5", "62" or "50%" of `total` (s) → seconds; null if it is none of these. */
export function parseTime(text, total = 0) {
  const typed = text.trim().replace(",", ".");
  if (/^\d+(\.\d+)?%$/.test(typed)) return (Math.min(parseFloat(typed), 100) / 100) * total;
  if (!/^(\d+:){0,2}\d+(\.\d+)?$/.test(typed)) return null;
  return typed.split(":").reduce((sum, part) => sum * 60 + Number(part), 0);
}

/** The part of a path or address that people call its name. */
export function nameOf(path) {
  const last = String(path ?? "").split(/[\\/]/).filter(Boolean).pop() ?? "";
  if (!path?.includes("://")) return last;
  try { return decodeURIComponent(last.split(/[?#]/)[0]) || path; } catch { return last; }
}

export const megabytes = (bytes) => (bytes >= 1e9 ? `${(bytes / 1e9).toFixed(2)} GB` : `${Math.max(1, Math.round(bytes / 1e6))} MB`);

let hiding;
let problemUntil = 0;
/** A short note over the picture. `minor`: not worth replacing a problem that is shown. */
export function toast(text, ms = 1400, minor = false) {
  if (minor && performance.now() < problemUntil) return;
  $("toast").textContent = text;
  $("toast").classList.add("shown");
  clearTimeout(hiding);
  hiding = setTimeout(() => $("toast").classList.remove("shown"), ms);
}

export function complain(error) {
  const ms = 5000;
  toast(String(error), ms);
  problemUntil = performance.now() + ms;
}

/** What is kept between runs. */
export const saved = {
  get(key, otherwise) {
    try { return JSON.parse(localStorage.getItem(key)) ?? otherwise; } catch { return otherwise; }
  },
  set(key, value) { localStorage.setItem(key, JSON.stringify(value)); },
};
