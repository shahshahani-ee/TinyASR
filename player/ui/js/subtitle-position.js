// Where the subtitles are: where the viewer wants them, but never under the controls.

import { set } from "./player.js";
import { saved } from "./util.js";

const BAR = 63;

export const subtitlePosition = {
  /** In % of the height from the top. */
  value: saved.get("subtitle-position", 100),
  covered: false,
  sent: null,

  /** As low as they can be now. */
  lowest() {
    return this.covered ? Math.round(100 - (BAR / innerHeight) * 100) : 100;
  },
  move(by) {
    // from where they are seen, which may be above the bar and not where they were put
    const to = Math.min(this.value, this.lowest()) + by;
    this.value = to >= this.lowest() ? 100 : Math.max(0, to);
    saved.set("subtitle-position", this.value);
    this.apply();
  },
  cover(covered) {
    this.covered = covered;
    this.apply();
  },
  apply() {
    const at = Math.round(Math.min(this.value, this.lowest()));
    if (at === this.sent) return;
    this.sent = at;
    set("sub-pos", at);
  },
};
