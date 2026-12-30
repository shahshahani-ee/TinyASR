// The Control Panel (F7): sound, picture, subtitles and playback within reach while something plays.

import * as act from "./actions.js";
import * as equalizer from "./equalizer.js";
import { popUp } from "./menu-parts.js";
import { fonts, presets } from "./menus.js";
import * as player from "./player.js";
import { subtitlePosition } from "./subtitle-position.js";
import { $, clamp, clock, el } from "./util.js";

const COLORS = [["Brightness", "brightness"], ["Contrast", "contrast"], ["Saturation", "saturation"], ["Hue", "hue"]];
const SHOWN = ["ab-loop-a", "ab-loop-b", "speed", "sub-font", "sub-scale", "sub-delay", ...COLORS.map(([, name]) => name)];
let tab = "Audio";

export const isShown = () => !$("control").hidden;

const button = (label, run, props = {}) => el("button", { type: "button", className: "flat", textContent: label, onclick: run, ...props });
const row = (label, ...nodes) => el("div", { className: "row" }, label ? el("b", { textContent: label }) : null, ...nodes);
const seconds = (name) => `${player.number(name) ?? 0} s`;

function slider(label, value, [min, max, step], change) {
  const input = el("input", { type: "range", min, max, step, "aria-label": label });
  input.value = value;
  const show = () => input.style.setProperty("--part", `${((input.value - min) / (max - min)) * 100}%`);
  input.oninput = () => { show(); change(Number(input.value)); };
  show();
  return input;
}

const PAGES = {
  Audio() {
    const on = equalizer.isOn();
    const bands = el("div", { id: "bands", className: on ? "" : "off" }, ...equalizer.BANDS.map((name, i) => el("label", {}, name,
      slider(`${name} Hz`, equalizer.gains()[i], [-equalizer.MOST, equalizer.MOST, 1], (gain) => {
        equalizer.setGains(equalizer.gains().map((g, j) => (j === i ? gain : g)));
        bands.className = "";
        $("control").querySelector(".equalizer").setAttribute("aria-pressed", "true");
      }))));
    return [row("", button("Equalizer", () => { act.toggleEqualizer(); draw(); }, { className: "flat equalizer", "aria-pressed": on }), button(equalizer.presetName(), () => popUp(presets()).then(() => setTimeout(draw, 100)), { className: "flat choice" })), bands];
  },
  Video: () => [...COLORS.map(([label, name]) => row(label, slider(label, player.number(name) ?? 0, [-100, 100, 1], (v) => player.set(name, v)), button("Default", () => player.set(name, 0)))),
    row("", button("Capture", () => act.screenshot()))],
  Subtitle: () => [row("Font", button(player.text("sub-font") ?? "", () => popUp(fonts()), { className: "flat choice" })),
    row("Size", button("Smaller", () => act.subtitleSize(-0.1)), el("output", { textContent: `${Math.round((player.number("sub-scale") ?? 1) * 100)}%` }), button("Larger", () => act.subtitleSize(0.1))),
    row("Position", button("Up", () => subtitlePosition.move(-2)), button("Down", () => subtitlePosition.move(2)), button("Default", () => subtitlePosition.move(100))),
    row("Sync", button("Slower", () => act.subtitleDelay(0.5)), button("Faster", () => act.subtitleDelay(-0.5)), button("Default", act.subtitlesOnTime), el("output", { textContent: seconds("sub-delay") }))],
  Playback() {
    const at = (name) => { const time = player.number(name); return el("output", { textContent: time === null ? "--:--" : clock(time) }); };
    return [row("Seek", button("−1 min", () => act.seekBy(-60)), button("−5 s", () => act.seekBy(-5)), button("+5 s", () => act.seekBy(5)), button("+1 min", () => act.seekBy(60))),
      row("Speed", button("Slower", () => act.changeSpeed(-0.1)), button("Faster", () => act.changeSpeed(0.1)), button("Default", () => act.setSpeed(1)), el("output", { textContent: `${player.number("speed") ?? 1}x` })),
      row("A-B", at("ab-loop-a"), button("A", act.loopFrom), at("ab-loop-b"), button("B", act.loopTo), button("Stop", act.clearLoop))];
  },
};

function draw() {
  if (!isShown()) return;
  $("control-tabs").replaceChildren(...Object.keys(PAGES).map((name) => el("button", { type: "button", role: "tab", textContent: name, "aria-selected": name === tab, onclick: () => { tab = name; draw(); } })));
  $("control-page").replaceChildren(...PAGES[tab]());
}

export function toggleControl(show = !isShown()) {
  $("control").hidden = !show;
  $("control-open").setAttribute("aria-expanded", show);
  draw();
}

/** The panel can be moved about by its head. */
function startMoving() {
  const [panel, head] = [$("control"), $("control").querySelector("header")];
  let from = null;
  head.onpointerdown = (event) => {
    if (event.button !== 0 || event.target.closest("button")) return;
    const box = panel.getBoundingClientRect();
    from = { x: event.clientX - box.left, y: event.clientY - box.top };
    head.setPointerCapture(event.pointerId);
  };
  head.onpointermove = (event) => {
    if (!from) return;
    const [x, y] = [clamp(event.clientX - from.x, 0, innerWidth - panel.offsetWidth), clamp(event.clientY - from.y, 0, innerHeight - panel.offsetHeight)];
    Object.assign(panel.style, { left: `${x}px`, top: `${y}px`, right: "auto", bottom: "auto" });
  };
  head.onpointerup = head.onpointercancel = () => { from = null; };
  // back in its corner, so that it is never outside
  addEventListener("resize", () => panel.removeAttribute("style"));
}

export function startControl() {
  $("control-open").onclick = $("control-close").onclick = () => toggleControl();
  startMoving();
  // a slider that is being dragged must stay what it is
  player.watch(SHOWN, () => { if (!$("control").querySelector("input:active")) draw(); });
}
