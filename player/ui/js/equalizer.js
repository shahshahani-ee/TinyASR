// The equalizer, the effects and evening out loudness: all are filters of the sound, so they are always set together.

import { CHANNELS, SOUND, activeOf } from "./effects.js";
import { complain, invoke, saved } from "./util.js";

export const BANDS = ["60", "170", "310", "600", "1K", "3K", "6K", "12K", "14K", "16K"]; // Hz; the same as in src/sound.rs
export const MOST = 12; // dB
const FLAT = BANDS.map(() => 0);
export const PRESETS = {
  Flat: FLAT,
  "More bass": [6, 5, 4, 2, 0, 0, 0, 0, 0, 0],
  "More treble": [0, 0, 0, 0, 0, 2, 4, 5, 6, 6],
  "Bass and treble": [5, 4, 2, 0, -1, 0, 2, 4, 5, 5],
  "Clear speech": [-5, -3, 0, 2, 4, 5, 3, 0, -2, -3],
  "Late at night": [-6, -4, -1, 1, 2, 2, 1, -1, -3, -4],
};
const WAIT = 120; // ms; each change interrupts the sound for a moment
let sending;

export const isOn = () => saved.get("equalizer-on", false);
export const gains = () => saved.get("equalizer", FLAT);
export const presetName = () => Object.keys(PRESETS).find((name) => String(PRESETS[name]) === String(gains())) ?? "Own setting";

export function applySound() {
  clearTimeout(sending);
  sending = setTimeout(() => invoke("sound_filters", { even: saved.get("even-loudness", false), gains: isOn() ? gains() : [], effects: activeOf(CHANNELS, SOUND) }).catch(complain), WAIT);
}

export function turnOn(on) {
  saved.set("equalizer-on", on);
  applySound();
}

export function setGains(next) {
  saved.set("equalizer", next);
  turnOn(true);
}
