"""Regenerates player/assets/translation.json, what Tiny Player can translate subtitles into, from the tinytranslate
repository. (Tiny Notes has a catalog of its own: make_translation_catalog.py.)

usage: python tools/make_player_translation_catalog.py <tinytranslate web/index.html> <git tree JSON of the commit>

The tree comes from https://api.github.com/repos/dkaraush/tinytranslate/git/trees/<commit>?recursive=1
"""
import json
import pathlib
import re
import sys

COMMIT = "7a5531ca12c0712394664dd7dc9f94d888c9a6c5"
# "Русский (Russian)" on the web page is taken apart; these have only one name there
ENGLISH = {"en": "English", "id": "Indonesian", "af": "Afrikaans"}
# what else a language can be written in, by the names tinytranslate's ctrl_mask_for_locale knows
VARIANTS = {
    "zh": [("zh", "Simplified"), ("zh-Hant", "Traditional")],
    "pt": [("pt", "Brazil"), ("pt-PT", "Portugal")],
    "es": [("es", "Latin America"), ("es-ES", "Spain")],
    "sr": [("sr", "Cyrillic"), ("sr-Latn", "Latin")],
    "uz": [("uz", "Latin"), ("uz-Cyrl", "Cyrillic")],
}
# ISO 639-2 and 639-3 codes, as films name the languages of their subtitles
LONGER = """
en eng|ru rus|zh zho chi cmn|uk ukr|uz uzb uzn|es spa|ar ara arb|fa fas per pes prs|tr tur|de deu ger|fr fra fre|vi vie
id ind in|ko kor|pt por|it ita|pl pol|he heb iw|ja jpn|sr srp|my mya bur|ro ron rum mo|nl nld dut|cs ces cze|th tha
el ell gre|sk slk slo|bg bul|be bel|hu hun|bn ben|km khm|ms msa may zsm|hi hin|kk kaz|hr hrv|az aze azj|tg tgk|am amh
no nor nob nno nb nn|sv swe|fi fin|da dan|ky kir|hy hye arm|ca cat|bs bos|lt lit|ur urd|mt mlt|ka kat geo|sl slv
mn mon khk|lv lav lvs|mk mkd mac|af afr|et est ekk|sq sqi alb als|ku kur kmr ckb|mr mar|ta tam|te tel|ml mal|si sin
tk tuk|kn kan|pa pan|gu guj|or ori ory|as asm|lo lao|is isl ice|tt tat|ba bak|yue|tl tgl fil|gl glg|so som|cy cym wel
jv jav jw|ps pus pbt|ne nep npi
"""
ALIASES = {code: others for code, *others in (x.split() for x in LONGER.replace("\n", "|").split("|") if x)}


def main() -> None:
    page = pathlib.Path(sys.argv[1]).read_text(encoding="utf-8")
    tree = json.loads(pathlib.Path(sys.argv[2]).read_text(encoding="utf-8"))
    if tree["truncated"] or tree["sha"] != COMMIT:
        raise SystemExit("not the complete tree of the commit")
    blobs = {x["path"]: x for x in tree["tree"] if x["type"] == "blob"}

    def pack(name: str) -> dict:
        blob = blobs[f"models/{name}.ttpack.gz"]
        return {"id": name, "bytes": blob["size"], "blob": blob["sha"]}

    languages = []
    for code, label in re.findall(r'\{ code: "([^"]+)", name: "([^"]+)" \}', page):
        native, english = re.fullmatch(r"(.*?)(?: \((.*)\))?", label).groups()
        languages.append({
            "code": code, "name": english or ENGLISH[code], "native": native, "aliases": ALIASES[code],
            "variants": [{"code": c, "name": n} for c, n in VARIANTS.get(code, [])],
            "words": pack(code), "reads": pack(f"{code}_in"), "writes": pack(f"{code}_out"),
        })
    out = {"commit": COMMIT, "core": pack("core"), "languages": languages}
    path = pathlib.Path(__file__).parent.parent / "player/assets/translation.json"
    path.parent.mkdir(exist_ok=True)
    path.write_text(json.dumps(out, ensure_ascii=False, indent=1) + "\n", encoding="utf-8", newline="\n")
    print(f"{len(languages)} languages")


main()
