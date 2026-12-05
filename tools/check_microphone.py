"""Play Every Ayah recordings into a running Android emulator and measure Quran's reading position."""

import argparse
import concurrent.futures
import json
import os
import re
import subprocess
import sys
import tempfile
import time
import urllib.request
from bisect import bisect_right
from itertools import groupby, pairwise
from pathlib import Path
from statistics import median

import grpc
import grpc_tools
from grpc_tools import protoc


def emulator_audio_client(directory, port, paced):
    proto = Path(os.environ["ANDROID_HOME"]) / "emulator/lib/emulator_controller.proto"
    includes = Path(grpc_tools.__file__).parent / "_proto"
    result = protoc.main(
        [
            "protoc",
            f"-I{proto.parent}",
            f"-I{includes}",
            f"--python_out={directory}",
            f"--grpc_python_out={directory}",
            str(proto),
        ]
    )
    if result:
        raise RuntimeError("Could not compile the installed emulator's audio protocol")
    sys.path.insert(0, directory)
    from emulator_controller_pb2 import AudioFormat, AudioPacket
    from emulator_controller_pb2_grpc import EmulatorControllerStub

    def play(pcm):
        fmt = AudioFormat(
            samplingRate=16000,
            format=AudioFormat.AUD_FMT_S16,
            channels=AudioFormat.Mono,
            mode=AudioFormat.MODE_REAL_TIME if paced else AudioFormat.MODE_UNSPECIFIED,
        )

        def packets():
            start = time.monotonic()
            for i in range(0, len(pcm), 640):
                if paced:
                    time.sleep(max(0, start + i / 32000 - time.monotonic()))
                yield AudioPacket(format=fmt, audio=pcm[i : i + 640])

        with grpc.insecure_channel(f"127.0.0.1:{port}") as channel:
            EmulatorControllerStub(channel).injectAudio(packets(), timeout=len(pcm) / 32000 + 20)

    return play


def download(reciter, verse):
    url = f"https://everyayah.com/data/{reciter}/{verse}.mp3"
    with urllib.request.urlopen(url, timeout=35) as response:
        encoded = response.read()
    return subprocess.run(
        [
            "ffmpeg",
            "-loglevel",
            "error",
            "-i",
            "pipe:0",
            "-ac",
            "1",
            "-ar",
            "16000",
            "-f",
            "s16le",
            "pipe:1",
        ],
        input=encoded,
        stdout=subprocess.PIPE,
        check=True,
    ).stdout


def observe(adb, play, audio):
    duration = len(audio) // 32 + 7000
    cmd = adb + [
        "shell",
        "am",
        "instrument",
        "--user",
        "0",
        "-r",
        "-w",
        "-e",
        "class",
        "dev.rokid.quran.MicrophoneProbe#testClockedPlayback",
        "-e",
        "durationMs",
        str(duration),
        "dev.rokid.quran.test/android.test.InstrumentationTestRunner",
    ]
    frames = []
    viewport = []
    playback = None
    output = []
    with (
        concurrent.futures.ThreadPoolExecutor(1) as worker,
        subprocess.Popen(
            cmd, stdout=subprocess.PIPE, text=True, encoding="utf-8", errors="replace"
        ) as process,
    ):
        for line in process.stdout:
            output.append(line)
            if line.startswith("INSTRUMENTATION_STATUS: viewport="):
                ms, page, top = line.strip().split("viewport=", 1)[1].split("|")
                viewport.append((int(ms), int(page), float(top)))
            if not line.startswith("INSTRUMENTATION_STATUS: frame="):
                continue
            ms, word, label = line.rstrip().split("frame=", 1)[1].split("|", 2)
            if playback is None and "Mic ready" in label:
                playback = worker.submit(play, audio + bytes(3 * 32000))
            frames.append((int(ms), int(word), label))
    if playback is None or not any("OK (1 test)" in line for line in output):
        raise RuntimeError("".join(output))
    playback.result()
    return frames, viewport


def compare_word_timing(timing_file, verses, ends, index, frames, viewport):
    alignments = {
        (r["surah"], r["ayah"]): r["segments"] for r in json.loads(timing_file.read_text("utf-8"))
    }
    positions = {
        tuple(map(int, row[:3])): (i, int(row[3]), int(row[4]) / 10000)
        for i, row in enumerate(index)
    }
    locks = [(ms, word) for ms, word, _ in frames if word >= 0]
    times = [ms for ms, _ in locks]
    view_times = [ms for ms, _, _ in viewport]
    errors = []
    visible = []
    for verse, start_seconds in zip(verses, [0] + ends[:-1]):
        key = int(verse[:3]), int(verse[3:])
        for first, end, start_ms, end_ms in alignments[key]:
            if end != first + 1:
                continue  # A multiword span does not identify the current word.
            expected, page, line = positions[key + (end,)]
            for t in range(start_ms + 50, end_ms, 100):
                at = round(start_seconds * 1000) + t
                cursor = bisect_right(times, at) - 1
                if cursor < 0:
                    continue  # Acquisition time is reported independently.
                errors.append(expected - locks[cursor][1])
                view = bisect_right(view_times, at) - 1
                if view >= 0:
                    _, displayed, top = viewport[view]
                    # Conservative: the numbered next-page preview is extra visible area.
                    visible.append(displayed == page and top <= line <= top + 0.3375)
    return {
        "timed_samples_after_lock": len(errors),
        "median_words_behind": median(errors) if errors else None,
        "within_three_words_pct": round(100 * sum(abs(e) <= 3 for e in errors) / len(errors), 1)
        if errors
        else None,
        "current_line_in_primary_window_pct": round(100 * sum(visible) / len(visible), 1)
        if visible
        else None,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--grpc-port", type=int, required=True)
    parser.add_argument("--reciter", required=True, help="Every Ayah directory name")
    parser.add_argument("--expect-hold", action="store_true", help="For an ambiguous phrase")
    parser.add_argument(
        "--paced", action="store_true", help="Clock each 20 ms microphone packet on the host"
    )
    parser.add_argument("--report", type=Path, help="Write the full timestamped HUD trace as JSON")
    parser.add_argument(
        "--timings", type=Path, help="quran-align JSON for this exact recording set"
    )
    parser.add_argument("verses", nargs="+", help="Ayahs in playback order, e.g. 002016 002017")
    args = parser.parse_args()
    if not re.fullmatch(r"emulator-[0-9]+", args.serial):
        parser.error("Choose an Android emulator serial")
    if not re.fullmatch(r"[A-Za-z0-9_.()-]+", args.reciter) or ".." in args.reciter:
        parser.error("Invalid reciter directory")
    if any(not re.fullmatch(r"[0-9]{6}", v) for v in args.verses):
        parser.error("Use six digits per ayah")
    adb = ["adb", "-s", args.serial]
    if subprocess.check_output(adb + ["shell", "getprop", "ro.kernel.qemu"]).strip() != b"1":
        parser.error("The selected device must be an emulator")
    index = Path(__file__).resolve().parents[1] / "app/src/main/assets/words.tsv"
    rows = [line.split("\t") for line in index.read_text("utf-8").splitlines()]
    words = [tuple(map(int, row[:4])) for row in rows]
    audio = bytearray()
    ends = []
    for verse in args.verses:
        audio.extend(download(args.reciter, verse))
        ends.append(round(len(audio) / 32000, 3))
    with tempfile.TemporaryDirectory() as directory:
        frames, viewport = observe(
            adb, emulator_audio_client(directory, args.grpc_port, args.paced), bytes(audio)
        )
    accepted = [(ms, words[idx]) for ms, idx, _ in frames if idx >= 0]
    observed = [verse for verse, _ in groupby(f"{s:03d}{a:03d}" for _, (s, a, _, _) in accepted)]
    locks = [idx for _, idx, _ in frames if idx >= 0]
    backward_moves = sum(b < a for a, b in pairwise(locks))
    last = args.verses[-1]
    expected_end = next(w for w in reversed(words) if f"{w[0]:03d}{w[1]:03d}" == last)
    end_reached = bool(accepted) and accepted[-1][1] == expected_end
    summary = {
        "reciter": args.reciter,
        "delivery": "host-paced" if args.paced else "emulator-paced",
        "verses": args.verses,
        "verse_end_seconds": ends,
        "first_match_seconds": accepted[0][0] / 1000 if accepted else None,
        "observed": observed,
        "backward_moves": backward_moves,
        "last_word_reached": end_reached,
    }
    if args.timings:
        if args.timings.stem != args.reciter:
            parser.error("Use timing data named for the same Every Ayah reciter directory")
        summary.update(compare_word_timing(args.timings, args.verses, ends, rows, frames, viewport))
    print(json.dumps(summary, indent=2))
    if args.report:
        args.report.write_text(
            json.dumps(dict(summary, frames=frames, viewport=viewport), ensure_ascii=False), "utf-8"
        )
    passed = (
        not observed
        if args.expect_hold
        else observed == args.verses and end_reached and not backward_moves
    )
    return 0 if passed else 1


if __name__ == "__main__":
    sys.exit(main())
