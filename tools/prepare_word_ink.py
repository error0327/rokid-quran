"""Build offline voice-follow ink from the Quran.ws SVG Elements v1.0.0 release."""
import argparse
from collections import defaultdict
from functools import lru_cache
import io
import json
import math
from pathlib import Path
import re
import struct
import unicodedata
import xml.etree.ElementTree as ET
import zlib

from PIL import Image, ImageFilter
import resvg_py

ASSETS = Path(__file__).resolve().parents[1] / "app/src/main/assets"
SVG = "{http://www.w3.org/2000/svg}"
ET.register_namespace("", SVG[1:-1])


def letters(text):
    text = unicodedata.normalize("NFKC", text).translate(str.maketrans("أإآٱىئؤ", "ااااييو"))
    return "".join(re.findall("[ء-غف-ي]", text))


def align(tokens, words):
    """Match within an ayah, allowing differences like spoken 'ya ayyuha' in one printed word."""
    pronounced = [(i, letters(t)) for i, t in enumerate(tokens) if letters(t)]
    forms = [{letters(w[f]) for f in ("search", "qpc", "rasm_imlai")} for w in words]

    @lru_cache(None)
    def best(i, j):
        if (i, j) == (len(pronounced), len(words)):
            return 0, ()
        if i >= len(pronounced) or j >= len(words):
            return math.inf, ()
        candidates = [(1, 1, int(pronounced[i][1] not in forms[j]))]
        if i + 1 < len(pronounced) and pronounced[i][1] + pronounced[i + 1][1] in forms[j]:
            candidates.append((2, 1, 0))
        if j + 1 < len(words) and any(a + b == pronounced[i][1] for a in forms[j] for b in forms[j + 1]):
            candidates.append((1, 2, 0))
        score, steps = math.inf, ()
        for n, m, penalty in candidates:
            rest, tail = best(i + n, j + m)
            if rest + penalty < score:
                score, steps = rest + penalty, ((n, m),) + tail
        return score, steps

    score, steps = best(0, 0)
    if not math.isfinite(score):
        raise ValueError(f"Cannot align {words[0]['ayah_key']}: {tokens}")
    result = [()] * len(tokens)
    i = j = 0
    for n, m in steps:
        for k in range(n):
            result[pronounced[i + k][0]] = tuple(w["word_key"] for w in words[j:j + m])
        i += n
        j += m
    return result


def word_groups(node, transforms=()):
    if node.get("transform"):
        transforms += (node.get("transform"),)
    if node.get("class") == "word":
        return [(node, transforms)]
    return [group for child in node for group in word_groups(child, transforms)]


def page_ink(bundle, page, expected):
    name = f"{page:03}"
    sidecar = json.loads((bundle / f"index/by-page/{name}.json").read_bytes())
    words = sidecar["words"]
    by_ayah = defaultdict(list)
    for w in words:
        by_ayah[w["ayah_key"]].append(w)
    assert set(by_ayah) == set(expected)
    matches = [ids for key, tokens in expected.items() for ids in align(tokens, by_ayah[key])]
    groups = dict((g.get("data-word-key"), (g, tr))
                  for g, tr in word_groups(ET.parse(bundle / f"pages/{name}.svg").getroot()))
    assert set(groups) == {w["word_key"] for w in words}

    # Pack isolated glyphs in a temporary vertical atlas so neighbouring marks never enter a mask.
    with Image.open(ASSETS / f"pages/{name}.webp") as image:
        page_width, page_height = image.size
        original = image.convert("L")
    vx, vy, vw, vh = map(float, sidecar["view_box"].split())
    scale = page_width / vw
    assert abs(vh * scale - page_height) < 1
    atlas = ET.Element(SVG + "svg")
    positions = {}
    cursor = max_width = 0
    for w in words:
        key = w["word_key"]
        x0, y0, x1, y1 = w["box"]
        x = max(0, math.floor((x0 - vx) * scale) - 2)
        y = max(0, math.floor((y0 - vy) * scale) - 2)
        width = min(page_width, math.ceil((x1 - vx) * scale) + 2) - x
        height = min(page_height, math.ceil((y1 - vy) * scale) + 2) - y
        glyph, transforms = groups[key]
        transform = f"translate({-x} {cursor-y}) scale({scale}) translate({-vx} {-vy})"
        ET.SubElement(atlas, SVG + "g", transform=" ".join((transform,) + transforms)).append(glyph)
        positions[key] = (x, y, width, height, cursor)
        cursor += height + 4
        max_width = max(max_width, width)
    atlas.set("width", str(max_width))
    atlas.set("height", str(cursor))
    raster = Image.open(io.BytesIO(resvg_py.svg_to_bytes(svg_string=ET.tostring(atlas, encoding="unicode")))).getchannel("A")
    sprites = {}
    aligned_ink = total_ink = 0
    for key, (x, y, width, height, row) in positions.items():
        alpha = raster.crop((0, row, width, row + height))
        ink = alpha.point(lambda value: 255 if value >= 128 else 0, "1")
        assert ink.getbbox(), key
        hist = original.crop((x, y, x + width, y + height)).histogram(mask=ink.convert("L"))
        aligned_ink += sum(hist[40:])
        total_ink += sum(hist)
        # One source pixel of synthetic bold, preserving each glyph's original position.
        bold = alpha.filter(ImageFilter.MaxFilter(3)).point(lambda value: 255 if value >= 96 else 0, "1")
        sprites[key] = struct.pack(">4H", x, y, width, height) + bold.tobytes()
    if aligned_ink < total_ink * .92:
        raise ValueError(f"Page {page}: word artwork overlaps only {aligned_ink/total_ink:.1%} of the source ink")
    return matches, sprites


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("bundle", type=Path, help="extracted quran-svg-hafs-kfgqpc release directory")
    bundle = parser.parse_args().bundle
    version = json.loads((bundle / "VERSION.json").read_bytes())
    assert version["pipeline_commit"] == "6588ce99ea6ba0d71dfa1b5acb865286c26efbfe"
    pages = defaultdict(lambda: defaultdict(list))
    for line in (ASSETS / "words.tsv").read_text("utf-8").splitlines():
        s, a, pos, p, _, text = line.split("\t")
        tokens = pages[int(p)][s + ":" + a]
        assert int(pos) == len(tokens) + 1
        tokens.append(text)
    count = sum(len(tokens) for page in pages.values() for tokens in page.values())
    data = bytearray()
    offsets = []
    for page in range(1, 605):
        matches, sprites = page_ink(bundle, page, pages[page])
        stored = {}
        for ids in matches:
            if not ids:
                offsets.append(0)
                continue
            if ids not in stored:
                stored[ids] = 4 + count * 4 + len(data)
                data.extend(zlib.compress(bytes([len(ids)]) + b"".join(sprites[k] for k in ids)))
            offsets.append(stored[ids])
    assert len(offsets) == count
    (ASSETS / "word-ink.bin").write_bytes(struct.pack(f">{count+1}I", count, *offsets) + data)
    print(f"Built masks for {sum(bool(x) for x in offsets)} recitable tokens on 604 pages.")


if __name__ == "__main__":
    main()
