# Quran

Quran 0.1.24 is a standalone, offline Android reader for the Rokid glasses. It includes the 604-page Madinah Hafs mushaf, all 114 surahs, and a local Arabic recitation recognizer. The reader shows the glasses battery level beside the surah name. The application requests microphone access and has no Internet permission.

This research branch builds 0.1.30-acoustic-trial. While the microphone listens, a live waveform appears at the bottom right in English and the bottom left in Arabic. Whisper finds the passage, then a streaming acoustic model follows the printed words. [Speaker playback on the glasses](docs/glasses-microphone-follow.md) · [Original acoustic trial](docs/acoustic-word-trial.md)

## Reading on the glasses

- **Open Quran** opens your current printed page. Swipe to read or tap to follow your recitation. On first use, grant microphone permission. The initial search covers the whole Quran. Once it finds your place, the text scrolls quickly into position with the recited line in row two. Further words on the same line hold it steady. Row one shows the preceding line and rows three and four show what comes next. The search covers the current line from its beginning and the next two lines, including across page and surah boundaries. Unavailable rows at the beginning and end of the book stay empty. Swipe to read manually while the mic listens. The next newly matched word resumes following. Tap to stop the microphone at the same spot or double-tap for the menu. After 25 seconds without recitation, a new passage can start anywhere. Movement phrases such as «الله أكبر» and «سمع الله لمن حمده» let the pause continue.
- Swipe on the ready reader for the menu. Each finger swipe moves one item in the menu, surah list, or Settings. Tap to select. Double-tap in the main menu to exit the app. Long-press or use Back to open the menu from a reading mode.
- **Surahs** opens an Arabic and English index. Select a surah, then swipe to the page you want or tap for the microphone. The first search after this selection stays on the displayed page until it finds your place.
- **Full printed page** shows the entire page. Swipe to turn pages or tap to start voice search from the overview.
- **Silent auto-scroll** scrolls continuously across printed page boundaries. The next page number and opening lines appear while the closing lines are still visible. Scrolling pauses at the end of page 604. Swipe forward to read faster or backward to read slower. Each swipe adjusts the saved speed by one of four levels. Tap to pause or resume at the same spot. Double-tap to return to the main menu, even while paused. You can also change the reading speed in Settings.
- **Settings → Display** contains Move up, Center display, and Move down. On a fresh install the display starts at its highest position. Each adjustment moves the whole display and is saved. Double-tap or use Back to return to Settings.
- **Settings → Audio source** lets you save Personal reading for your own voice (default) or Open hall reading for a reciter elsewhere in the room. Open hall reading requests four-channel wide pickup and mixes the distinct streams for the offline recognizer. During microphone setup and matching, “Room 4 ch” means four streams have contributed sound, and “Standard pickup” indicates mono or one contributing stream. Tap the reader as usual to begin.
- **Settings → Microphone sensitivity** applies to either audio source. Low uses stricter speech detection. High is the first-install default and boosts the signal used to detect speech. Super high also amplifies quiet audio sent to the recognizer and reduces gain when a loud voice is nearby.
- **Settings → App language** offers العربية (Arabic) and English. Swipe to a language and tap to apply it. The choice is saved for the next launch.
- Leaving the app saves your place and stops microphone capture. Opening the app returns to the reader with the microphone off.

See the emulator views of [four-line recitation tracking](design/screenshots/voice-follow-four-lines.png), [Audio source](design/screenshots/audio-source.png) and [Microphone sensitivity](design/screenshots/microphone-sensitivity.png).

## Build

Clone with `git clone --recurse-submodules`, or run `git submodule update --init --recursive` in an existing clone. Use JDK 17, Android SDK 35, NDK 28.2.13676358 and CMake 3.22.1. For the acoustic trial, run `python tools/prepare_acoustic_trial.py` with Python 3.11 or later to fetch and verify the model assets and ONNX Runtime. Run `gradlew.bat :app:assembleDebug` on Windows. The installable output is `app/build/outputs/apk/debug/Quran.apk` with 32-bit ARM, 64-bit ARM, and x86-64 libraries.

The 0.1.30 APK is 274.4 MB, below the Hi Rokid transfer limit of 300 MB. Android extracts the native libraries for the device’s CPU during installation. Both recitation models are included for offline use.

## Sources

- Printed page artwork from the King Fahd Glorious Quran Printing Complex, via the Quran.ws Hafs archive. The app renders a cropped, monochrome view of each page and retains the inline ayah numerals. The supplied polygon coordinates locate each ayah. [Quran.ws artwork and terms](https://github.com/quran-ws/quran-svg/tree/ed31f95b79413be19ed42d7cc6cc5c4b61751cfd)
- The word index uses Quran.com word locations from the QPC2 layout. Voice tracking maps speech tokens to the printed lines of the displayed edition and crops four rows from the bundled page images. Surah names come from the Quran.com chapters endpoint. [Word layout](https://github.com/zonetecde/mushaf-layout/tree/3006b52dda1e8be4272c59b3b4174b415d5c5943) · [Chapter metadata](https://api.quran.com/api/v4/chapters?language=en)
- Regenerate the printed line index with `python tools/prepare_lines.py PATH_TO_EXTRACTED_BUNDLE` using the Quran SVG Elements v1.0.0 Hafs archive. The generator verifies its source checksums and maps every speech token to a printed line. [Quran SVG Elements release](https://github.com/quran-ws/quran-svg-elements/releases/tag/v1.0.0)
- The local recognizer uses the Tarteel AI Quran adaptation of OpenAI Whisper Base, the Q5_1 conversion by Bilel Moussaoui, and whisper.cpp. The bundled weight file has SHA-256 `acc1f03c8b1468b674b4fab50e0b2312cff982ba0001cd16fe36ca23862b6536`. Recognition selects a position within the published artwork. [Original model](https://huggingface.co/tarteel-ai/whisper-base-ar-quran) · [Quantized weights](https://huggingface.co/bilelmoussaoui/whisper-base-quran-ggml/tree/6697b9cada204b248a562a1e7de9d79fccf0bdfb) · [whisper.cpp](https://github.com/ggml-org/whisper.cpp/tree/2eeeba56e9edd762b4b38467bab96c2517163158)
- To regenerate the visual assets and index, install Pillow and resvg-py and run `python tools/prepare_pages.py ART_CHECKOUT LAYOUT_CHECKOUT IMLAEI_JSON` with the two pinned source checkouts above and the [Quran.com Imlaei verse export](https://api.quran.com/api/v4/quran/verses/imlaei?fields=text_imlaei_simple). The script verifies the export checksum before using it for speech-search spelling. The program checks uniqueness, ordering and coverage of all 6,236 ayahs. Packaged notices live under `app/src/main/assets/notices`.

## Emulator checks

The [microphone playback report](docs/recitation-accuracy.md) covers listening to several reciters through Android's microphone input, word tracking and scrolling within a printed page. It includes instructions for repeating the checks with another recording.

Build the app and test APKs with `gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest`. Install both APKs on a selected emulator. The `ReaderTests` instrumentation class checks page coverage, a mid-ayah match, and passages that must wait for more words. The separate `RecordedRecitation` class accepts 16 kHz mono signed little-endian PCM files in the debug app's private files directory. Name a file `qa-SURAH-AYAH-PAGE.pcm`. For a continuous page-turn test, use `qa-ENDSURAH-ENDAYAH-ENDPAGE-from-STARTSURAH-STARTAYAH-STARTPAGE.pcm`.

For version 0.1.0 the fixtures used Mishary Alafasy's 112:1, 2:6, and 2:16 followed immediately by 2:17 from [EveryAyah](https://everyayah.com/data/Alafasy_128kbps/). They are supplied only to the test app on the emulator. The streaming test sends 50 ms packets at recording speed through the production audio buffer and recognizer and checks the reader's visible location. Actual glasses microphone pickup, temple gesture delivery, lens readability, battery use and sustained recognition speed require a hardware test.

Use Alafasy 2:6 as `qa-2-6-3.pcm` for the four-row alignment check. Stage Alafasy 2:16 alone as `page-end-002016.pcm` to check that its final line stays in row two during silence with the opening of page 4 visible. The missed-ending test cuts 2:16 short, checks the printed opening of page 4 on screen, and resumes with 2:17 from the combined fixture. The microphone regression checks also use Alafasy 55:13 as `shared-refrain.pcm` and a quiet version of the 112:1 fixture generated by the test. They check the visible HUD for silence, an ambiguous recitation, and a successful quiet match.

For the first-second acquisition check, stage Maher Al-Muaiqly's 112:1 as `muaiqly-112001.pcm`. The test feeds exactly one second of that recording and waits for the correct ayah. [EveryAyah recording](https://everyayah.com/data/MaherAlMuaiqly128kbps/112001.mp3)

For the similar-ayah regression, concatenate the same reciter's 94:5 through 94:8 in order as 16 kHz mono PCM and stage the result as `muaiqly-94-5-8.pcm`. The test checks the four ayahs in sequence.
