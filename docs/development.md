# Building and testing Quran for Rokid Glasses

## Build

Clone the release with `git clone --branch v0.1.35 --recurse-submodules https://github.com/error0327/rokid-quran.git`, or run `git submodule update --init --recursive` in an existing clone. Use JDK 17, Android SDK 35, NDK 28.2.13676358 and CMake 3.22.1. Run `python tools/prepare_acoustic_trial.py` with Python 3.11 or later to fetch and verify the model assets and ONNX Runtime. Run `gradlew.bat :app:assembleDebug` on Windows. The installable output is `app/build/outputs/apk/debug/Quran.apk` with 32-bit ARM, 64-bit ARM, and x86-64 libraries.

The 0.1.35 APK is 274.7 MB, below the Hi Rokid transfer limit of 300 MB. Android extracts the native libraries for the device’s CPU during installation. Both recitation models and the English translation are included for offline use.

## Sources

- Printed page artwork from the King Fahd Glorious Quran Printing Complex, via the Quran.ws Hafs archive. The app renders a cropped, monochrome view of each page and retains the inline ayah numerals. The supplied polygon coordinates locate each ayah. [Quran.ws artwork and terms](https://github.com/quran-ws/quran-svg/tree/ed31f95b79413be19ed42d7cc6cc5c4b61751cfd)
- The word index uses Quran.com word locations from the QPC2 layout. Voice tracking maps speech tokens to the printed lines of the displayed edition and crops four rows from the bundled page images. Surah names come from the Quran.com chapters endpoint. [Word layout](https://github.com/zonetecde/mushaf-layout/tree/3006b52dda1e8be4272c59b3b4174b415d5c5943) · [Chapter metadata](https://api.quran.com/api/v4/chapters?language=en)
- Regenerate the printed line and surah opening indexes with `python tools/prepare_lines.py PATH_TO_EXTRACTED_BUNDLE` using the Quran SVG Elements v1.0.0 Hafs archive. The generator verifies its source checksums, maps speech tokens to printed lines, and crops surah headings and any unnumbered Basmala from the bundled pages. [Quran SVG Elements release](https://github.com/quran-ws/quran-svg-elements/releases/tag/v1.0.0)
- The local recognizer uses the Tarteel AI Quran adaptation of OpenAI Whisper Base, the Q5_1 conversion by Bilel Moussaoui, and whisper.cpp. The bundled weight file has SHA-256 `acc1f03c8b1468b674b4fab50e0b2312cff982ba0001cd16fe36ca23862b6536`. Recognition selects a position within the published artwork. [Original model](https://huggingface.co/tarteel-ai/whisper-base-ar-quran) · [Quantized weights](https://huggingface.co/bilelmoussaoui/whisper-base-quran-ggml/tree/6697b9cada204b248a562a1e7de9d79fccf0bdfb) · [whisper.cpp](https://github.com/ggml-org/whisper.cpp/tree/2eeeba56e9edd762b4b38467bab96c2517163158)
- To regenerate the visual assets and index, install Pillow and resvg-py and run `python tools/prepare_pages.py ART_CHECKOUT LAYOUT_CHECKOUT IMLAEI_JSON` with the two pinned source checkouts above and the [Quran.com Imlaei verse export](https://api.quran.com/api/v4/quran/verses/imlaei?fields=text_imlaei_simple). The script verifies the export checksum before using it for speech-search spelling. The program checks uniqueness, ordering and coverage of all 6,236 ayahs. Packaged notices live under `app/src/main/assets/notices`.

The bundled streaming acoustic model is Tilawi Quran ASR by Yousif Gamal. Its model, mel filterbank, configuration, and vocabulary are distributed under CC BY-NC 4.0. [Model attribution and license](../app/src/main/assets/notices/acoustic-trial.txt)

The app bundles Pickthall’s English translation from the verse-numbered Quran API transcription. The translation indexes the same 6,236 ayahs as the reader. [Source and attribution](../app/src/main/assets/notices/english-pickthall.txt)

## Emulator checks

The [microphone playback report](recitation-accuracy.md) covers listening to several reciters through Android's microphone input, word tracking and scrolling within a printed page. It includes instructions for repeating the checks with another recording.

Build the app and test APKs with `gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest`. Install both APKs on a selected emulator. The `ReaderTests` instrumentation class checks page coverage, a mid-ayah match, and passages that must wait for more words. The separate `RecordedRecitation` class accepts 16 kHz mono signed little-endian PCM files in the debug app's private files directory. Name a file `qa-SURAH-AYAH-PAGE.pcm`. For a continuous page-turn test, use `qa-ENDSURAH-ENDAYAH-ENDPAGE-from-STARTSURAH-STARTAYAH-STARTPAGE.pcm`.

For version 0.1.0 the fixtures used Mishary Alafasy's 112:1, 2:6, and 2:16 followed immediately by 2:17 from [EveryAyah](https://everyayah.com/data/Alafasy_128kbps/). They are supplied only to the test app on the emulator. The streaming test sends 50 ms packets at recording speed through the production audio buffer and recognizer and checks the reader's visible location. Actual glasses microphone pickup, temple gesture delivery, lens readability, battery use and sustained recognition speed require a hardware test.

Use Alafasy 2:6 as `qa-2-6-3.pcm` for the four-row alignment check. Stage Alafasy 2:16 alone as `page-end-002016.pcm` to check that its final line stays in row two during silence with the opening of page 4 visible. The missed-ending test cuts 2:16 short, checks the printed opening of page 4 on screen, and resumes with 2:17 from the combined fixture. The microphone regression checks also use Alafasy 55:13 as `shared-refrain.pcm` and a quiet version of the 112:1 fixture generated by the test. They check the visible HUD for silence, an ambiguous recitation, and a successful quiet match.

For the first-second acquisition check, stage Maher Al-Muaiqly's 112:1 as `muaiqly-112001.pcm`. The test feeds exactly one second of that recording and waits for the correct ayah. [EveryAyah recording](https://everyayah.com/data/MaherAlMuaiqly128kbps/112001.mp3)

For the similar-ayah regression, concatenate the same reciter's 94:5 through 94:8 in order as 16 kHz mono PCM and stage the result as `muaiqly-94-5-8.pcm`. The test checks the four ayahs in sequence.

For the prayer transition check, concatenate Alafasy’s 1:1 through 1:7 followed by 112:1 as 16 kHz mono PCM and stage it as `fatiha-and-next.pcm`. After the last word of Al-Fatiha, the app searches the full Quran for the next confident passage, then resumes three-line tracking from that match.
