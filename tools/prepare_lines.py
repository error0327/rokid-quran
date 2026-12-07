"""Build printed-line word ranges and pixel crops for the bundled Madinah Hafs pages."""

import argparse
import hashlib
import itertools
import json
import re
from collections import defaultdict
from pathlib import Path
from statistics import median

from PIL import Image

ASSETS = Path(__file__).resolve().parents[1] / "app/src/main/assets"


def spelling(text):
    return re.sub("[^ء-غف-ي]", "", text.translate(str.maketrans("أإآٱى", "ااااي")))


def align(recognizer, printed):
    # The speech index sometimes splits a printed word (يا أيها), joins two (بعدما),
    # or includes an unspoken ayah number. Assign a joined word to its ending line.
    tokens = [spelling(text) for _, text in recognizer if spelling(text)]
    forms = [spelling(w["rasm_imlai"]) for w in printed]
    lines = [w["line"] for w in printed]
    if len(tokens) == len(lines) + 1:
        joins = [i for i in range(len(forms)) if tokens[i] + tokens[i + 1] == forms[i]]
        assert len(joins) == 1, printed[0]["ayah_key"]
        lines.insert(joins[0], lines[joins[0]])
    elif len(tokens) + 1 == len(lines):
        joins = [i for i in range(len(tokens)) if forms[i] + forms[i + 1] == tokens[i]]
        assert len(joins) == 1, printed[0]["ayah_key"]
        del lines[joins[0]]
    assert len(lines) == len(tokens)
    cursor = 0
    for index, text in recognizer:
        if spelling(text):
            cursor += 1
        yield index, lines[max(0, cursor - 1)]


def cuts(image, words_by_line, source_height):
    heights = {}
    for number, words in words_by_line.items():
        boxes = [w["box"] for w in words]
        heights[number] = (
            (min(b[1] for b in boxes) + max(b[3] for b in boxes))
            * image.height
            / (2 * source_height)
        )
    keys = sorted(heights)
    pitch = median(
        (heights[b] - heights[a]) / (b - a) for a, b in itertools.pairwise(keys)
    )
    # Put horizontal cuts in the nearest clear gap in the actual packaged bitmap.
    ink = image.convert("L").resize((1, image.height), Image.Resampling.BOX).tobytes()

    def gap(y):
        center = round(y)
        wiggle = round(pitch * 0.17)
        return min(
            range(max(0, center - wiggle), min(image.height - 1, center + wiggle) + 1),
            key=lambda row: (ink[row], abs(row - y)),
        )

    for number in keys:
        center = heights[number]
        top = gap((heights.get(number - 1, center - pitch) + center) / 2)
        bottom = gap((heights.get(number + 1, center + pitch) + center) / 2)
        assert 0 <= top < bottom <= image.height
        yield number, top, bottom


def opening_crop(image, start, end):
    # The heading and any unnumbered Basmala are printed in the gap above the verse.
    # Trim empty margins and close the oversized gap on the decorated opening pages.
    ink = image.crop((0, start, image.width, end)).convert("L")
    ink = ink.point(lambda level: 255 if level > 100 else 0)
    _, top, _, bottom = ink.getbbox()
    rows = [
        y for y in range(top, bottom)
        if ink.crop((0, y, ink.width, y + 1)).getbbox()
    ]
    left, right = max(itertools.pairwise(rows), key=lambda pair: pair[1] - pair[0])
    gap = (start + left + 4, start + right - 3) if right - left > 60 else (0, 0)
    return start + max(0, top - 2), start + min(ink.height, bottom + 2), *gap


def main(bundle):
    checksums = (bundle / "CHECKSUMS.txt").read_bytes()
    assert (
        hashlib.sha256(checksums).hexdigest()
        == "ed8a9707259037c143a0f1de1a01d877630a80e06c3c6837a702d40ee6460d90"
    ), "Expected the pinned v1.0.0 line index"
    hashes = dict(
        reversed(line.split("  ", 1)) for line in checksums.decode().splitlines()
    )
    speech = defaultdict(list)
    opening_words = {}
    for i, row in enumerate((ASSETS / "words.tsv").read_text("utf-8").splitlines()):
        s, a, word, p, _, text = row.split("\t")
        if a == "1" and word == "1":
            opening_words[i] = int(s)
        speech[int(p), f"{s}:{a}"].append((i, text))
    rows = []
    openings = []
    previous = -1
    for page in range(1, 605):
        name = f"index/by-page/{page:03}.json"
        data = (bundle / name).read_bytes()
        assert hashlib.sha256(data).hexdigest() == hashes[name]
        doc = json.loads(data)
        verses = defaultdict(list)
        printed_lines = defaultdict(list)
        for w in doc["words"]:
            verses[w["ayah_key"]].append(w)
            printed_lines[w["line"]].append(w)
        starts = {}
        last_line = 0
        for verse, words in verses.items():
            for i, line in align(speech.pop((page, verse)), words):
                assert i == previous + 1 and line >= last_line, (page, verse, line)
                starts.setdefault(line, i)
                last_line, previous = line, i
        with Image.open(ASSETS / f"pages/{page:03}.webp") as image:
            previous_bottom = 0
            for line, top, bottom in cuts(
                image, printed_lines, float(doc["view_box"].split()[3])
            ):
                word = starts[line]
                rows.append(f"{word}\t{top}\t{bottom}\n")
                if word in opening_words:
                    assert opening_words[word] == len(openings) + 1
                    openings.append(opening_crop(image, previous_bottom, top))
                previous_bottom = bottom
    assert not speech
    assert len(openings) == 114
    (ASSETS / "lines.tsv").write_text("".join(rows), encoding="ascii", newline="\n")
    (ASSETS / "surah-openings.tsv").write_text(
        "".join("\t".join(map(str, crop)) + "\n" for crop in openings), encoding="ascii"
    )
    print(
        f"{len(rows)} printed lines mapped to {previous + 1} word positions on 604 pages"
    )


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("elements_bundle", type=Path)
    main(parser.parse_args().elements_bundle)
