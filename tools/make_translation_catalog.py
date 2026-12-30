"""Regenerates android/app/src/main/assets/translation.json from the tinytranslate repository.

usage: python tools/make_translation_catalog.py <models/models.json> <git tree JSON of the pinned commit>

The tree comes from https://api.github.com/repos/dkaraush/tinytranslate/git/trees/<commit>?recursive=1
Names come from speech/assets/catalog.json where tinyasr knows the language too.
"""
import json
import pathlib
import re
import sys

COMMIT = "7a5531ca12c0712394664dd7dc9f94d888c9a6c5"
ROOT = pathlib.Path(__file__).parent.parent
MORE = {
    "ca": ("Catalan", "Català"), "cy": ("Welsh", "Cymraeg"), "gl": ("Galician", "Galego"),
    "jv": ("Javanese", "Basa Jawa"), "mt": ("Maltese", "Malti"), "ne": ("Nepali", "नेपाली"),
    "ps": ("Pashto", "پښتو"), "so": ("Somali", "Soomaali"), "tl": ("Filipino", "Filipino"),
}
# languages in more than one script; the others are written in the way most people do
SCRIPTS = {
    "zh": [("zh-Hans", "Simplified"), ("zh-Hant", "Traditional")],
    "sr": [("sr", "Cyrillic"), ("sr-Latn", "Latin")],
    "uz": [("uz", "Latin"), ("uz-Cyrl", "Cyrillic")],
}


def main() -> None:
    listed = json.loads(pathlib.Path(sys.argv[1]).read_text(encoding="utf-8"))
    tree = json.loads(pathlib.Path(sys.argv[2]).read_text(encoding="utf-8"))
    if tree["sha"] != COMMIT:
        raise SystemExit(f"the tree is of {tree['sha']}")
    blobs = {x["path"]: x for x in tree["tree"] if x["type"] == "blob"}
    known = {}
    for model in json.loads((ROOT / "speech/assets/catalog.json").read_text(encoding="utf-8"))["models"]:
        for lang in model["langs"]:
            known.setdefault(re.split("[-_]", lang["code"])[0], (lang["name"], lang["native"]))
    parts, languages = [], []
    for entry in listed:
        pack = entry["file"].removesuffix(".ttpack.gz")
        for file in (entry["file"], entry.get("input_file"), entry.get("output_file")):
            if file:
                blob = blobs[f"models/{file}"]
                parts.append({"id": file.removesuffix(".ttpack.gz"), "bytes": blob["size"], "blob": blob["sha"]})
        if pack == "core":
            continue
        name, native = known.get(pack) or MORE[pack]
        for code, variant in SCRIPTS.get(pack, [(pack, None)]):
            languages.append({"code": code, "pack": pack, "name": name, "native": native, "variant": variant})
    languages.sort(key=lambda x: x["name"])
    out = {"commit": COMMIT, "parts": parts, "languages": languages}
    path = ROOT / "android/app/src/main/assets/translation.json"
    path.parent.mkdir(exist_ok=True)
    path.write_text(json.dumps(out, ensure_ascii=False, indent=1) + "\n", encoding="utf-8", newline="\n")
    print(f"{len(parts)} parts, {len(languages)} languages and scripts")


main()
