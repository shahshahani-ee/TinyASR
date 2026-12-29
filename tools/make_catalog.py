"""Regenerates speech/assets/catalog.json from the tinyasr repository.

usage: python tools/make_catalog.py <tinyasr web/index.html> <git tree JSON of the pinned commit>

The tree comes from https://api.github.com/repos/dkaraush/tinyasr/git/trees/<commit>?recursive=1
"""
import json
import pathlib
import re
import sys

ENGLISH = {
    "en": "English", "ru": "Russian", "uk": "Ukrainian", "es": "Spanish", "it": "Italian", "pt": "Portuguese",
    "uz": "Uzbek", "fa": "Persian", "km": "Khmer", "ar": "Arabic", "id": "Indonesian", "ms": "Malay", "fr": "French",
    "de": "German", "zh": "Chinese", "tr": "Turkish", "az": "Azerbaijani", "hi": "Hindi", "mr": "Marathi",
    "ur": "Urdu", "pl": "Polish", "cs": "Czech", "sk": "Slovak", "bg": "Bulgarian", "sr": "Serbian",
    "hr": "Croatian", "bs": "Bosnian", "sl": "Slovenian", "mk": "Macedonian", "gu": "Gujarati", "bn": "Bengali",
    "pa": "Punjabi", "si": "Sinhala", "or": "Odia", "as": "Assamese", "ta": "Tamil", "te": "Telugu", "kn": "Kannada",
    "ml": "Malayalam", "hu": "Hungarian", "fi": "Finnish", "et": "Estonian", "ro": "Romanian", "sq": "Albanian",
    "el": "Greek", "ka": "Georgian", "hy": "Armenian", "yue": "Cantonese", "lt": "Lithuanian", "lv": "Latvian",
    "ku": "Kurdish", "tt": "Tatar", "ba": "Bashkir", "mn": "Mongolian", "tg": "Tajik", "tk": "Turkmen",
    "am": "Amharic", "be": "Belarusian", "ko": "Korean", "vi": "Vietnamese", "nl": "Dutch", "sv": "Swedish",
    "no": "Norwegian", "da": "Danish", "is": "Icelandic", "af": "Afrikaans", "ja": "Japanese", "he": "Hebrew",
    "kk": "Kazakh", "ky": "Kyrgyz", "th": "Thai", "lo": "Lao", "my": "Burmese",
}
# native names the web page leaves to the browser
NATIVE = {
    "ko": "한국어", "vi": "Tiếng Việt", "nl": "Nederlands", "sv": "Svenska", "no": "Norsk", "da": "Dansk",
    "is": "Íslenska", "af": "Afrikaans", "ja": "日本語", "he": "עברית", "kk": "Қазақша", "ky": "Кыргызча",
    "th": "ไทย", "lo": "ລາວ", "my": "မြန်မာ",
}
VARIANT = {
    "uz-Latn": "Latin", "uz-Latin-Russian": "Latin, mixed with Russian", "uz-Cyrl": "Cyrillic",
    "ar-EG": "Egyptian", "ar-Levantine": "Levantine", "ar-Gulf": "Gulf", "ar-IQ": "Iraqi", "ar-MA": "Moroccan",
    "ar-DZ": "Algerian", "ar-TN": "Tunisian", "ar-LY": "Libyan", "ar-SD": "Sudanese", "ar-YE": "Yemeni",
    "ar-MR": "Mauritanian", "zh-Hans": "Simplified", "zh-Hant": "Traditional", "hi-Deva": "Devanagari only",
    "mr-Deva": "Devanagari only", "sr_latn": "Latin", "sr": "Cyrillic", "no-Bokmål": "Bokmål",
    "no-Nynorsk": "Nynorsk", "ja-Hira": "Hiragana", "ja-Kana": "Katakana", "ku-Kurmanji": "Kurmanji",
    "ku-Sorani": "Sorani",
}


def main() -> None:
    page = pathlib.Path(sys.argv[1]).read_text(encoding="utf-8")
    tree = json.loads(pathlib.Path(sys.argv[2]).read_text(encoding="utf-8"))
    blobs = {x["path"]: x for x in tree["tree"] if x["type"] == "blob"}
    names = re.search(r"^const NAMES = \{(.*?)\};", page, re.M | re.S).group(1)
    native = {**NATIVE, **dict(re.findall(r'(\w+): "([^"]*)"', names))}
    models = []
    for file, langs in re.findall(r'\{ file: "([^"]+)\.tzf", name: "[^"]*", langs: (\[[^\]]*\])', page):
        blob = blobs[f"models/{file}.tzf.gz"]
        entries = []
        for code in json.loads(langs):
            base = re.split(r"[-_]", code)[0]
            if code != base and code not in VARIANT:
                raise SystemExit(f"no label for the variant {code}")
            entries.append({
                "code": code, "name": ENGLISH[base], "native": native[base], "variant": VARIANT.get(code),
            })
        models.append({"id": file, "bytes": blob["size"], "blob": blob["sha"], "langs": entries})
    out = {"commit": "39021c5372df3d311c9968583c60331e03ab097b", "models": models}
    path = pathlib.Path(__file__).parent.parent / "speech/assets" / "catalog.json"
    path.write_text(json.dumps(out, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"{len(models)} models, {sum(len(m['langs']) for m in models)} languages and variants")


main()
