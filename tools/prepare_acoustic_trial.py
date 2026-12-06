"""Fetch the pinned acoustic trial assets. Optionally reuse verified local downloads."""
import argparse
import hashlib
from pathlib import Path
import shutil
import urllib.request

ROOT = Path(__file__).resolve().parents[1] / ".acoustic-trial"
MODEL = "https://huggingface.co/yousifgamalo/quran-asr-onnx/resolve/90fc0a4a2d94368d09d9530cd46139bfeeeb6824/streaming/"
ORT = "https://repo.maven.apache.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.30.0/onnxruntime-android-1.30.0.aar"
FILES = [
    ("fastconformer_quran_streaming_int8.onnx", "3f355d10d12e7c4db2665e495c2af0937aa4671ac19700feaf4a737884703b58"),
    ("streaming_config.json", "28be856040e0c2a2b3a862c311da6cdd56a0b42c3be4182a7b91b8ffadbcb3f1"),
    ("mel_basis_80x257.bin", "2676995a34afe980bc0392219c797ddd56c78e1809f84c387577c9e151664cec"),
    ("vocab.json", "ea6f246a8eac5fc6f679fa30a49889293ff2e3027ef0d66166780006f7706dfb"),
    ("ort-1.30.aar", "e7fb945e402205f6db858d65bb78d2bdb0812317b383976c9e3bceb4862c73f1"),
]


def matches(path, digest):
    if not path.is_file():
        return False
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest() == digest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", type=Path)
    cache = parser.parse_args().cache
    for name, digest in FILES:
        runtime = name.endswith(".aar")
        target = ROOT / name if runtime else ROOT / "assets" / "acoustic" / name
        if matches(target, digest):
            continue
        target.parent.mkdir(parents=True, exist_ok=True)
        temp = target.with_suffix(".part")
        if cache and matches(cache / name, digest):
            shutil.copyfile(cache / name, temp)
        else:
            urllib.request.urlretrieve(ORT if runtime else MODEL + name, temp)
        if not matches(temp, digest):
            raise ValueError(f"Digest mismatch for {name}")
        temp.replace(target)


if __name__ == "__main__":
    main()
