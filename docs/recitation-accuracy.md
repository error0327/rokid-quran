# Microphone playback checks

## Opening recognition in 0.1.24

The reader can now try Whisper once after the first second of captured audio. A short opening that identifies a unique passage can move the reader immediately. An inconclusive first attempt leaves the regular two-second pass and its original retry schedule available. The microphone keeps capturing audio during decoding. When consecutive accepted transcripts are identical and the buffer exceeds three seconds, the reader tries the newest 2.5 seconds once. This lets the recognizer hear a repeated phrase without its predecessor. The next pass uses the full buffer again.

Each Whisper build played the same 16 kHz mono recordings on an API 35 x86-64 emulator. Playback started with the recognizer ready and its audio buffer empty. The final build ran after a fresh boot of the same AVD with 6 GB of guest RAM. Each passage ran twice with a whole-Quran start and twice with its page selected. The test sampled the reader's accepted position every 40 ms. First-match latency measures time from the start of the recording to the correct ayah. Next-line delay measures time from the start of the 112:4 or 2:17 audio file to acceptance of its first printed line. Both verses start on a new printed line. These measurements exclude model startup and the time the HUD takes to finish scrolling.

Times are medians in seconds, ordered as the 0.1.23 baseline, a constant one-second minimum, and the final 0.1.24 build.

| Recording | Start | First correct ayah (baseline / constant / 0.1.24) | Next printed line delay (baseline / constant / 0.1.24) |
|---|---|---:|---:|
| Al-Muaiqly 112:1–4 | Whole Quran | 2.53 / 1.47 / 1.38 | 2.48 / 2.80 / 2.31 |
| Al-Muaiqly 112:1–4 | Page 604 | 2.47 / 1.38 / 1.34 | 1.96 / 2.36 / 2.50 |
| Alafasy 2:16–17 | Whole Quran | 8.62 / 10.10 / 8.60 | 2.20 / 3.53 / 2.40 |
| Alafasy 2:16–17 | Page 3 | 3.36 / 6.01 / 3.30 | 2.84 / 2.61 / 2.50 |

All expected ayahs appeared in order in all 24 paired replays. The gain was in recognizing a distinctive opening. Next-line delays went in both directions. On selected page 604, the transition to the last line of Al-Ikhlas took about half a second longer in the new build. These two-trial medians depend on emulator scheduling. The unmodified two-second version, the constant one-second version and the final build used the same Quran text matcher.

On a 41-second excerpt beginning 29 seconds into Alafasy’s 2:282, both the baseline and the final build found the correct ayah and followed all four subsequent printed-line transitions in order. First match took 4.31 and 4.34 seconds respectively. Median delay from the aligned first word to accepting its line was 3.20 and 3.36 seconds across the four transitions. This was one whole-Quran replay per build on the same emulator boot. [Recording-specific reference timings](https://github.com/cpfair/quran-align/releases/tag/release-2016-11-24)

A separate streaming experiment used Tilawi FastConformer INT8 with its supplied mel filters, causal online normalization, retained encoder state and greedy CTC decoding. At 160 ms and 560 ms per chunk the desktop replay missed the last printed line of Al-Muaiqly’s Al-Ikhlas with the cumulative transcript. At 1,120 ms per chunk, the model ran on the same Android emulator with ONNX Runtime 1.30.0. Replaying its tokens through the app’s Java matcher gave an estimated first whole-Quran match at 1.19 seconds for Al-Ikhlas and 6.75 seconds for Al-Baqarah. Those estimates include audio availability and measured Android feature extraction and inference. Matcher execution, UI delivery and model startup are excluded. The model took about 0.85 seconds to load in a separate measurement. [Publisher’s model, chunk modes and license](https://huggingface.co/yousifgamalo/quran-asr-onnx/tree/90fc0a4a2d94368d09d9530cd46139bfeeeb6824/streaming)

Accuracy determined the release choice. The 1,120 ms stream skipped 94:6 in both Abdul Basit’s and Al-Muaiqly’s 94:5–8 recordings. Restricting its transcript to the last six seconds reproduced both skips. The early Whisper attempt alone also sometimes skipped 94:6 for Al-Muaiqly. Its transcript repeated 94:5 as new speech arrived. After adding the recent-audio retry, all four ayahs appeared in order in four consecutive Al-Muaiqly replays and in the separate comparison with Abdul Basit. An isolated Alafasy 55:13 produced no whole-Quran jump on either system. Speed on the physical glasses and accuracy with live prayer audio remain unmeasured in this comparison.

## Three-line tracking in 0.1.22

The 0.1.21 implementation at `5227acc` searched the whole Quran until it acquired a position. Its follow-up search accepted positions up to 24 words ahead and used preceding words as acoustic context. Version 0.1.22 searches a manually selected page at startup. After acquisition it searches the current printed line and the next two printed lines.

The same API 35 x86-64 emulator played each recording twice per version and starting mode, paced at its original speed through the production capture buffer. Timing began at the start of playback with the offline recognizer ready. The first-match column measures time until the correct ayah appeared. Follow-up delay measures time from the next ayah's audio-file boundary to its first correct display. Values are medians in seconds. All expected ayahs appeared in order in all 16 runs.

| Recording | Start mode | First match 0.1.21 → 0.1.22 | Follow-up delay 0.1.21 → 0.1.22 |
|---|---|---:|---:|
| Alafasy 2:16–17 | Selected page 3 | 8.90 → 5.12 | 3.24 → 2.77 |
| Alafasy 2:16–17 | Open mic | 10.40 → 8.39 | 3.31 → 3.19 |
| Al-Muaiqly 112:1–4 | Selected page 604 | 2.20 → 2.12 | 2.23 → 2.32 |
| Al-Muaiqly 112:1–4 | Open mic | 2.27 → 2.24 | 2.32 → 2.42 |

The opening of 2:16 is shared with 2:175 on another page. A page selection can resolve those words before the reciter reaches the distinctive ending. The small Al-Ikhlas timing differences varied between runs. These emulator measurements exclude microphone setup and model load. Glasses timing remains unmeasured.

## Method

The test starts the reader, taps its microphone control, waits for the ready indicator, and streams 16 kHz mono recordings into the Android emulator's virtual microphone in recitation order. Audio follows the same `AudioRecord`, speech detector, offline recognizer, matcher and scrolling code as a live session. The test APK samples the accepted word and HUD at 50 ms intervals. Each passage starts with an unrestricted search over the whole Quran. Seven seconds after playback are allowed for the final result.

Al-Husary and Al-Muaiqly were the development voices. Al-Minshawi and Abdul Basit were reserved for additional checks, including the similar openings of 94:5 and 94:6. Alafasy's 2:282 was reserved for measuring scrolling through one long ayah. The main series used Personal reading and Normal sensitivity. A separate missed-ending test used Open hall reading. Speaker distance, room echo, the Rokid microphone array and glasses processing speed require measurements on the glasses.

The audio comes from [Every Ayah](https://www.everyayah.com/recitations_ayat.html). The independent word times come from [Collin Fair's quran-align release](https://github.com/cpfair/quran-align/releases/tag/release-2016-11-24). Word times are specific to each reciter and audio edition.

## Comparison with 0.1.19

The same emulator played each recording on 0.1.19 and again after the phrase-matching and startup changes. These development measurements preceded the final cold-start ambiguity safeguard. Counts below are distinct accepted word positions. The tracker can confirm several spoken words together in one update.

| Reciter | Passage | Ayahs shown, before → after | Word positions, before → after | Seconds to first match, before → after |
|---|---|---:|---:|---:|
| Al-Husary | 112:1–4 | 4 → 4 | 6 → 11 | 3.9 → 3.2 |
| Al-Husary | 2:16–17 | 2 → 2 | 10 → 16 | 16.4 → 14.3 |
| Al-Muaiqly | 112:1–4 | 2 → 4 | 4 → 7 | 6.9 → 2.6 |
| Al-Muaiqly | 2:16–17 | 2 → 2 | 6 → 11 | 7.5 → 8.5 |

In the fast Al-Ikhlas recording, Whisper sometimes attached *waw* to the opening of a clipped phrase. The matcher now tolerates that variation with two additional exact words and a clear lead over competing passages. Once the reader knows the location, it can keep a sequence of complete words even when Whisper clips the next word or repeats the phrase. A larger, bounded Arabic token budget lets the decoder finish more words. The first few searches run closer together. An independent repeat of the fast recording acquired 112:1 at 2.4 seconds. The opening words of 2:16 also occur at 2:175, so that recording can require more speech to distinguish the two.

In a separate 55:13 trial, a partial *rabbikumā* matched *rabbika* in 53:55 and sent the reader to the wrong surah. A competing passage with a longer word beginning the same way can now veto the initial jump until more recitation distinguishes it.

In the 2:282 test, all 42 missed line-position samples occurred at the end of the first reading window on page 48. The reader had already recognized words on the fourth line but was still holding the page opening. A long opening ayah now reveals the next line earlier. Short opening ayahs still start at the top. [Emulator screenshot during 2:282](../design/screenshots/voice-follow-long-ayah.png)

## Release playback checks

| Reciter | Passage | Observed on the reader |
|---|---|---|
| Maher Al-Muaiqly | 112:1–4 | All four ayahs in order, through the last word. First match at 2.3 s. |
| Mahmoud Khalil Al-Husary | 112:1–4 | All four ayahs in order, through the last word. First match at 3.2 s. |
| Muhammad Siddiq Al-Minshawi | 55:13 and 53:55 in separate sessions | Both isolated refrain replays held position. The distinct 53:55 recording selected the correct surah and reached the last word. |
| Muhammad Siddiq Al-Minshawi | 2:16–17 | Host-paced playback followed both ayahs across the page break and reached the last word. The accepted position was within three words on 84.6% of 227 timed samples after acquisition. |
| Abdul Basit Abdus Samad | 94:5–8 | All four ayahs in order, including the two similar openings, through the last word. |
| Saud Al-Shuraym | 36:20–21 | Both ayahs in order through the last word on a previously unused reciter and passage. |
| Mishary Alafasy | 2:282 | Acquired at 10.0 s, followed the 128-word ayah through its last word, and showed page 49 at 145.3 s. The file lasted 144.8 s. |

For Alafasy's 2:282, the mapped position of the spoken line was inside the primary window on **1,323 of 1,323** timed speech samples after acquisition. Before the opening-scroll adjustment, the figure was **1,269 of 1,311 (96.8%)**. The final run's word position was a median of three words behind the reciter and within three words on 58.6% of samples. This measures reading-window coverage and tracking delay on one recording.

![Playback time versus the spoken line, the app's last matched line, and the visible window on page 48](recitation-tracking.png)

The reference line in the figure uses Collin Fair's recording-specific word timings, distributed under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). [Timing data and attribution](https://github.com/cpfair/quran-align/releases/tag/release-2016-11-24)

Al-Minshawi's 2:17 ending was intermittent during development. One replay stopped at word 12 of 17. In a separate instrumented run that stopped at word 15, the virtual microphone had already fallen silent while the source recording still contained speech. Host-paced microphone playback and a separate direct PCM regression both reached word 17. These observations support testing acoustic pickup separately on the glasses.

For a deliberate dropout in Open hall mode, playback stopped 17 seconds into Al-Minshawi’s 32-second recording of 2:17. After one second of silence, the test resumed at 2:18. The reader held at word 12 of 2:17 during the gap, then found 2:18 and reached its sixth and final word without another tap. The microphone test suite and existing reader and menu checks also passed (21 tests).

## Repeating a check

Use a running test emulator with a local gRPC audio endpoint, both debug APKs installed for its primary user 0, microphone permission granted, and the app language set to English. The host needs ADB, FFmpeg, Python with `grpcio-tools`, and `ANDROID_HOME` pointing to the SDK used by the emulator. Specify the serial and gRPC port of that same emulator.

```powershell
python tools/check_microphone.py --serial emulator-5580 --grpc-port 8558 --reciter Minshawy_Murattal_128kbps --paced --report page-break.json 002016 002017
```

The report includes ayah order, first-match time, the final accepted word, and timestamped changes to the visible page and scroll offset. The command returns a nonzero exit code if a requested ayah is skipped, the lock moves backward, or the last word is missed. Use `--expect-hold` for an isolated repeated phrase such as 55:13. Pass `--timings PATH/Alafasy_128kbps.json` with the matching reciter to compare the accepted position and printed window to independent word timings. The measurements sample each aligned single-word interval every 100 ms after the first lock. The line-visibility metric uses the word's estimated printed vertical position and the primary reading window.

For the separate direct-input regression, decode Al-Minshawi's `002016.mp3` and `002017.mp3` to 16 kHz mono signed little-endian PCM and concatenate them in that order. Stage the result as `minshawi-002016-002017.pcm` in the debug app's private files directory alongside the fixtures listed in the README.
