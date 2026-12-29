"use strict";

/** After this many characters a caption ends with the sentence, so that long speeches move up in steps. */
const CAPTION = 130;
const CAPTIONS = 8;
const SENTENCE_END = /[.!?…。！？؟۔।]["'”’»）)]*$/;

/**
 * The newest lines for the floating window: {key, speaker, final, open}. A line keeps its key while it grows, and
 * where lines break never changes later, so the text on the screen stays put.
 * `words`: the final words; `open`: for each speaker who is talking, the words that may still change.
 */
function captions(words, open) {
  const lines = [];
  let line = null;
  const next = (speaker) => {
    lines.push({ key: lines.length, speaker, final: "", open: "" });
    return lines.at(-1);
  };
  for (const w of words) {
    if (isBreak(w)) {
      line = null;
      continue;
    }
    line ??= next(w.speaker);
    line.final += textOf([w], line.final);
    if (line.final.length > CAPTION && SENTENCE_END.test(w.text)) line = null;
  }
  for (const spoken of open) {
    const { speaker } = spoken[0];
    const goesOn = line && line.speaker === speaker;
    const target = goesOn ? line : next(speaker);
    target.open = textOf(spoken, target.final);
  }
  return lines.slice(-CAPTIONS);
}
