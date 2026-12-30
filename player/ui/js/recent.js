// The files opened last, and the favorites.

import { saved } from "./util.js";

const KEPT = 10;

export const recent = () => saved.get("recent", []);
export const forgetRecent = () => saved.set("recent", []);
export const remember = (path) => saved.set("recent", [path, ...recent().filter((p) => p !== path)].slice(0, KEPT));

export const favorites = () => saved.get("favorites", []);
export const forgetFavorites = () => saved.set("favorites", []);
/** The folder a file is in; none for an address. */
export const folderOf = (path) => (path && !path.includes("://") ? path.replace(/[\\/][^\\/]*$/, "") : null);
/** Adds it, or takes it out again. */
export function toggleFavorite(path) {
  const all = favorites();
  const has = all.includes(path);
  saved.set("favorites", has ? all.filter((p) => p !== path) : [...all, path]);
  return !has;
}
