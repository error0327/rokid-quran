# Quran for Rokid Glasses
<img width="1080" height="720" alt="image" src="https://github.com/user-attachments/assets/34887632-88c9-4898-8dbf-aa7f2c69c714" />

Read the 604-page Madinah Hafs mushaf on display-equipped Rokid Glasses. Swipe through the printed Arabic pages, let them scroll at your pace, or recite aloud and let the reader find your place. Save up to five bookmarks and optionally follow along with the English Pickthall translation. All 114 surahs, the translation, and both speech models work offline on the glasses.

**[Download Quran.apk · 274.8 MB](https://github.com/error0327/rokid-quran/releases/download/v0.1.37/Quran.apk)** · [Release notes for 0.1.37](https://github.com/error0327/rokid-quran/releases/tag/v0.1.37)

| Following a recitation | English controls | Arabic controls |
| --- | --- | --- |
| <img src="design/screenshots/voice-follow-four-lines.png" width="225" alt="The end of Al-Ikhlas followed by the printed heading and Basmala of Al-Falaq"> | <img src="design/screenshots/waveform-english.png" width="225" alt="Al-Fatihah with English labels and a live microphone waveform at the lower right"> | <img src="design/screenshots/waveform-arabic.png" width="225" alt="Al-Fatihah with Arabic labels and a live microphone waveform at the lower left"> |

*Screenshots on a 480 × 640 Android emulator. The interface language changes the controls. The mushaf keeps its printed Arabic text, surah headings, line breaks, ayah markers, and page numbers.*

## Install with Hi Rokid

1. On your phone, download **Quran.apk** from the release link above and save it in **Downloads**.
2. Connect your glasses in **Hi Rokid**. From **Home**, open **App Services → Toolbox**. Some versions show **Toolbox** directly on Home.
3. Open **Glasses app management → Install a new app**, choose **Quran.apk**, and follow the transfer and installation prompts.
4. On the glasses, open **Quran** from the launcher. Swipe to open the menu, or tap to start following your recitation. Grant microphone access when you first use voice following.

<img src="design/screenshots/hi-rokid-toolbox.png" width="350" alt="The Glasses app management card inside Hi Rokid Toolbox">

To update an earlier installation, select the newer APK through the same menu. An in-place update keeps your reading position, bookmarks, and settings. [Rokid Toolbox help](https://global.rokid.com/pages/faq)

## Uninstall with Hi Rokid

1. Connect the glasses to your phone and open **Hi Rokid → Home → Toolbox → Glasses app management**.
2. Find **Quran** in the list of apps installed on the glasses. If your version offers **Uninstall** for that entry, select it and confirm the removal of **Quran**.
3. Reopen the glasses launcher and check that **Quran** has disappeared. Uninstalling clears the reading position and settings saved on the glasses.

If your version only offers installation here, open **Remote Control** in Toolbox. On glasses that expose Android app settings, use the remote to open **Settings → Apps → See all apps → Quran → Uninstall** and confirm. Menu labels vary by firmware. [Rokid Toolbox and remote control help](https://global.rokid.com/pages/faq)

## Read on the glasses

| What you want to do | How |
| --- | --- |
| Read or find a surah | Choose **Open Quran** to resume, or **Surahs** to browse the Arabic and English index. Each swipe glides forward or backward by one printed line, even across a page break. **Full printed page** shows the whole page. |
| Find the Juz | Look beside the printed page number in the reader header. Pages shared by two Juz show both numbers. |
| Follow your voice | Tap in the reader and recite a few words. The matched verse line appears in the second row. Surah headings and any printed Basmala appear before the opening verse. If you swipe while listening, the app searches the selected verse line and the next two verse lines. Tap again to stop the microphone and keep your place. |
| Follow a reciter across the room | Choose **Settings → Audio source → Open hall reading**, then tap in the reader to listen. The waveform shows the sound reaching the microphone while the app looks for a match. |
| Read at a steady pace | Choose **Silent auto-scroll**. Swipe forward to speed up or backward to slow down. Tap to pause or resume. Page breaks and surah openings scroll past faster as they reach the bottom of the reading window. The next verse returns to your chosen pace. |
| Save a bookmark | From your reading position, double-tap to open the main menu and choose **Bookmarks**. Tap an empty slot to save. A filled slot offers **Open bookmark**, **Update to current place**, **Rename bookmark**, and **Delete bookmark**. For renaming, swipe through the letter groups, tap to choose a group or letter, then choose **Done**. |
| Show English translation | Choose **Settings → English translation** and tap to turn it on or off. The offline Pickthall translation appears one blank row below the reader controls during silent auto-scroll and after a recitation match. Longer translations advance through their text while the ayah stays selected. |
| Navigate or leave | The two ornaments mark the selected item. Swipe one item at a time and tap to select. Double-tap in the reader to return to the menu. Double-tap in the main menu to exit. |

A fresh installation uses **Personal reading**, **High** microphone sensitivity, and the **highest display position**. In **Settings → Display**, choose **Move down** to lower the text or **Center display** to reset it to the middle. Choose **Settings → App language** for English or العربية.

Voice following estimates your location and can skip words or take longer to match quiet or repeated phrases. The microphone stops when you leave the app. [Recitation tests on the glasses](https://github.com/error0327/rokid-quran/blob/v0.1.32/docs/glasses-microphone-follow.md)

After Al-Fatiha, the reader can locate the next passage anywhere in the Quran and then resume tracking nearby lines. It can also search the entire Quran when a fresh phrase starts at least 10 seconds after the last confirmed recitation.

## Source and credits

This release uses the King Fahd Complex’s Madinah Hafs page artwork via Quran.ws, the Tarteel Arabic Quran Whisper model, and Yousif Gamal’s Tilawi streaming acoustic model. Tilawi is distributed under CC BY-NC 4.0. The English translation is by Muhammad Marmaduke Pickthall. The release APK is a signed debug build. The classic menu was checked on Rokid Glasses and the versioned APK was tested on the 480 × 640 emulator.

[Source for version 0.1.37](https://github.com/error0327/rokid-quran/tree/v0.1.37) · [Build instructions, component credits, and tests](https://github.com/error0327/rokid-quran/blob/v0.1.37/docs/development.md) · [Bundled notices](https://github.com/error0327/rokid-quran/tree/v0.1.37/app/src/main/assets/notices)
