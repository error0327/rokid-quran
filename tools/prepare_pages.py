"""Rebuild offline artwork and word anchors from the two pinned upstream checkouts."""
import argparse
import hashlib
import io
import json
import re
import shutil
import xml.etree.ElementTree as ET
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

from PIL import Image, ImageOps
import resvg_py

ASSETS = Path(__file__).resolve().parents[1] / "app/src/main/assets"
parser = argparse.ArgumentParser()
parser.add_argument("art", type=Path)
parser.add_argument("layout", type=Path)
parser.add_argument("imlaei", type=Path)
parser.add_argument("--reuse-artwork", action="store_true",
                    help="Re-index an existing render from the same pinned artwork.")
args = parser.parse_args()
spelling_bytes = args.imlaei.read_bytes()
assert hashlib.sha256(spelling_bytes).hexdigest() == "21faa1665da65908763433b4abe2d7f42db21983e7070f0b46ea6f9e3e65823d"
spellings = {tuple(map(int, v["verse_key"].split(":"))): [
                 token for token in v["text_imlaei"].split() if re.search("[ء-غف-يٱ]", token)]
             for v in json.loads(spelling_bytes)["verses"]}
layout = defaultdict(list)
for page in sorted((args.layout / "mushaf/QPC2").glob("page-*.json")):
    for line in json.loads(page.read_text(encoding="utf-8"))["lines"]:
        for word in line.get("words", []):
            chapter, verse, position = map(int, word["location"].split(":"))
            layout[chapter, verse].append((line["line"], position, word["word"]))
assert len(layout) == 6236

def render(page):
    svg = args.art / f"mushafs/hafs/kfqc/svg/{page:03}.svg"
    root = ET.parse(svg).getroot()
    _, top, _, height = map(float, root.get("viewBox").split())
    target = ASSETS / f"pages/{page:03}.webp"
    if args.reuse_artwork:
        with Image.open(target) as saved:
            image = saved.convert("L")
    else:
        image = ImageOps.invert(Image.open(io.BytesIO(resvg_py.svg_to_bytes(
            svg_path=str(svg), width=560, background="#ffffff"))).convert("L"))
        image.save(target, lossless=True, method=3)
    ink = image.getbbox()
    assert ink, page
    words = []
    for polygon in root.iter():
        if polygon.get("class") != "ayahPolygon":
            continue
        key = int(polygon.get("surah")), int(polygon.get("ayah"))
        centers = []
        for part in polygon.get("d").upper().split("M")[1:]:
            coords = list(map(float, re.findall(r"-?[\d.]+", part)))
            ys = coords[1::2]
            # A full-width outline may merge many successive printed lines
            # (ayah 2:282 is one rectangle covering the entire page).
            low, high = min(ys), max(ys)
            rows = max(1, round((high-low) / (height/15)))
            for i in range(rows):
                center = low + (i+.5)*(high-low)/rows
                centers.append(round(10000 * (center-top) / height))
        assert centers and all(-200 < y < 10200 for y in centers), (page, key, centers)
        centers = sorted(set(centers))
        entries = layout[key]
        lines = sorted({row for row, _, _ in entries})
        for row, pos, word in entries:
            if len(lines) == len(centers):
                at = lines.index(row)
            else:
                # The outline is the authority when editions group words differently.
                at = min(len(centers)-1, (pos-1)*len(centers)//len(entries))
            # Whisper usually spells long vowels explicitly. Only substitute the
            # search spelling where the word boundaries agree with the source.
            spoken = spellings[key][pos-1] if len(spellings[key]) == len(entries) else word
            words.append((key[0], key[1], pos, page, max(0,min(10000,centers[at])), spoken))
    return sorted(words), (round(10000*ink[1]/image.height),round(10000*ink[3]/image.height))

def main():
    (ASSETS / "pages").mkdir(parents=True, exist_ok=True)
    all_words = []
    bounds = []
    with ThreadPoolExecutor(max_workers=6) as pool:
        for words, limits in pool.map(render, range(1,605)):
            all_words.extend(words)
            bounds.append(limits)
    keys = [w[:3] for w in all_words]
    assert keys == sorted(set(keys)) and len({k[:2] for k in keys}) == 6236
    (ASSETS / "words.tsv").write_text("".join("\t".join(map(str,w))+"\n" for w in all_words), encoding="utf-8")
    (ASSETS / "bounds.tsv").write_text("".join(f"{a}\t{b}\n" for a,b in bounds),encoding="utf-8")
    for name in ["LICENSE","NOTICE.md"]:
        shutil.copyfile(args.art/name, ASSETS/"notices"/("quran-ws-"+name))
    print(f"{len(bounds)} pages, {len(keys)} word anchors, 6236 ayahs")

if __name__ == "__main__":
    main()
