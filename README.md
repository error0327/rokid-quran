# Quran

Quran 0.1.10 is a standalone, offline Android reader for the Rokid glasses. It includes the 604-page Madinah Hafs mushaf, all 114 surahs, and a local Arabic recitation recognizer. The application requests microphone access and has no Internet permission.

## Reading on the glasses

- **Open Quran** opens your current printed page. Swipe to read or tap once to find and follow your recitation. On first use, grant microphone permission. Recite several distinctive words. The footer shows when the microphone is ready, when sound is being matched, and when more words are needed. “No mic signal” means the app has received no usable audio signal yet. Voice following holds the top of each printed page while you read its opening lines and holds the bottom while you finish its last ayah. In between, it centers the current ayah, or the current line if the ayah spans more than one reading window. When the recognizer matches the last word on a printed page, the reader immediately opens the top of the next page. Tap again to stop. A shared phrase may need more words. A pause holds the page.
- Swipe on the ready reader for the menu. Each finger swipe moves one item in the menu, surah list, or Settings. Tap to select. Double-tap in the main menu to exit the app. Long-press or use Back to open the menu from a reading mode.
- **Surahs** opens an Arabic and English index. Select a surah, then swipe to read manually or tap for the microphone.
- **Full printed page** shows the entire page. Swipe to turn pages or tap to start voice search from the overview.
- **Silent auto-scroll** moves through each printed page, then turns to the next page. Swipe forward to read faster or backward to read slower. Each swipe adjusts the saved speed by one of four levels. Tap to pause or resume at the same spot. Double-tap to return to the main menu, even while paused. You can also change the reading speed in Settings.
- **Settings → Display** contains Move up, Center display, and Move down. Each adjustment moves the whole display and is saved. Double-tap or use Back to return to Settings.
- **Settings → Microphone sensitivity** lets you save Personal reading for your own voice (default) or Open hall reading for a reciter elsewhere in the room. Open hall reading requests four-channel wide pickup and mixes the distinct streams for the offline recognizer. During microphone setup and matching, “Room 4 ch” means four streams have contributed sound, and “Standard pickup” indicates mono or one contributing stream. Tap the reader as usual to begin.
- **Settings → App language** offers العربية (Arabic) and English. Swipe to a language and tap to apply it. The choice is saved for the next launch.
- Leaving the app saves your place and stops microphone capture. Opening the app returns to the reader with the microphone off.

## Build

Clone with `git clone --recurse-submodules`, or run `git submodule update --init --recursive` in an existing clone. Use JDK 17, Android SDK 35, NDK 28.2.13676358 and CMake 3.22.1. Run `gradlew.bat :app:assembleDebug` on Windows. The installable output is `app/build/outputs/apk/debug/Quran.apk` with 32-bit ARM, 64-bit ARM, and x86-64 libraries. All content and model assets are committed.

## Sources

- Printed page artwork from the King Fahd Glorious Quran Printing Complex, via the Quran.ws Hafs archive. The app renders a cropped, monochrome view of each page and retains the inline ayah numerals. The supplied polygon coordinates locate each ayah. [Quran.ws artwork and terms](https://github.com/quran-ws/quran-svg/tree/ed31f95b79413be19ed42d7cc6cc5c4b61751cfd)
- The word index uses Quran.com word locations from the QPC2 layout. The app resolves each word to its ayah on the display edition. Within a long ayah the anchor is a line estimate when source line groupings differ. Surah names come from the Quran.com chapters endpoint. [Word layout](https://github.com/zonetecde/mushaf-layout/tree/3006b52dda1e8be4272c59b3b4174b415d5c5943) · [Chapter metadata](https://api.quran.com/api/v4/chapters?language=en)
- The local recognizer uses the Tarteel AI Quran adaptation of OpenAI Whisper Base, the Q5_1 conversion by Bilel Moussaoui, and whisper.cpp. The bundled weight file has SHA-256 `acc1f03c8b1468b674b4fab50e0b2312cff982ba0001cd16fe36ca23862b6536`. Recognition selects a position within the published artwork. [Original model](https://huggingface.co/tarteel-ai/whisper-base-ar-quran) · [Quantized weights](https://huggingface.co/bilelmoussaoui/whisper-base-quran-ggml/tree/6697b9cada204b248a562a1e7de9d79fccf0bdfb) · [whisper.cpp](https://github.com/ggml-org/whisper.cpp/tree/2eeeba56e9edd762b4b38467bab96c2517163158)
- To regenerate the visual assets and index, install Pillow and resvg-py and run `python tools/prepare_pages.py ART_CHECKOUT LAYOUT_CHECKOUT IMLAEI_JSON` with the two pinned source checkouts above and the [Quran.com Imlaei verse export](https://api.quran.com/api/v4/quran/verses/imlaei?fields=text_imlaei_simple). The script verifies the export checksum before using it for speech-search spelling. The program checks uniqueness, ordering and coverage of all 6,236 ayahs. Packaged notices live under `app/src/main/assets/notices`.

## Emulator checks

Build the app and test APKs with `gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest`. Install both APKs on a selected emulator. The `ReaderTests` instrumentation class checks page coverage, a mid-ayah match, and passages that must wait for more words. The separate `RecordedRecitation` class accepts 16 kHz mono signed little-endian PCM files in the debug app's private files directory. Name a file `qa-SURAH-AYAH-PAGE.pcm`. For a continuous page-turn test, use `qa-ENDSURAH-ENDAYAH-ENDPAGE-from-STARTSURAH-STARTAYAH-STARTPAGE.pcm`.

For version 0.1.0 the fixtures used Mishary Alafasy's 112:1, 2:6, and 2:16 followed immediately by 2:17 from [EveryAyah](https://everyayah.com/data/Alafasy_128kbps/). They are supplied only to the test app on the emulator. The streaming test sends 50 ms packets at recording speed through the production audio buffer and recognizer and checks the reader's visible location. Actual glasses microphone pickup, temple gesture delivery, lens readability, battery use and sustained recognition speed require a hardware test.

Use Alafasy 2:6 as `qa-2-6-3.pcm` for the top-of-page alignment check. To verify a page turn during silence, stage Alafasy 2:16 alone as `page-end-002016.pcm`. The test waits for the top of page 4 without supplying audio from 2:17. The microphone regression checks also use Alafasy 55:13 as `shared-refrain.pcm` and a quiet version of the 112:1 fixture generated by the test. They check the visible HUD for silence, an ambiguous recitation, and a successful quiet match.
