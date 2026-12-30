// Effects of the picture and the sound. They stay until they are turned off or the player is closed.

/** The names are those of src/picture.rs. */
export const PICTURE = { "flip-vertical": "Flip Vertical", "flip-horizontal": "Flip Horizontal", soften: "Soften", sharpen: "Sharpen", "auto-levels": "Auto Level Control", deblock: "Deblock", denoise: "Denoise 3D" };
/** Of these, one at a time. */
export const THREE_D = { "side-by-side-flat": "Side by Side, Shown as 2D", "top-bottom-flat": "Top and Bottom, Shown as 2D", "side-by-side-glasses": "Side by Side, for Red/Cyan Glasses", "top-bottom-glasses": "Top and Bottom, for Red/Cyan Glasses" };
/** The names are those of src/sound.rs. */
export const SOUND = { crystality: "Crystality", "noise-reduction": "Noise Reduction", reverb: "Reverb", "voice-removal": "Voice Removal", "voice-emphasis": "Voice Emphasis", "swap-channels": "Swap Stereo Channels" };
/** Of these, one at a time. */
export const CHANNELS = { "left-only": "Left Channel", "right-only": "Right Channel" };

const ORDER = [THREE_D, PICTURE, CHANNELS, SOUND].flatMap(Object.keys);
let active = new Set();

export const isActive = (name) => active.has(name);
/** Those of these groups that are on, always in the same order. */
export const activeOf = (...groups) => ORDER.filter((name) => active.has(name) && groups.some((g) => name in g));

export const toggleEffect = (name) => { active = new Set(active.has(name) ? [...active].filter((n) => n !== name) : [...active, name]); };
/** Only this one of a group; none if it is null. */
export const choose = (group, name) => { active = new Set([...[...active].filter((n) => !(n in group)), ...(name ? [name] : [])]); };
