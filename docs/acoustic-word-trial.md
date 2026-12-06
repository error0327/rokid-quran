# Following recitation from sound on RG glasses

Once the microphone was ready, the acoustic trial moved the next printed line 3.66 seconds earlier than 0.1.24 on the ordered recording. The extra model took time to load. With playback beginning at readiness, the first line change arrived 2.29 seconds later when measured from the request to start the microphone.

| Ordered 2:16–17 with page 3 selected, physical glasses | 0.1.24 | 0.1.26 acoustic trial |
|---|---:|---:|
| Start listening to microphone ready | 0.28 s | 6.23 s |
| Playback onset to first passage lock | 4.59 s | 4.58 s |
| Playback onset to next printed line in reading position | 10.54 s | 6.88 s |
| Playback onset to first printed line of 2:17 in reading position | 17.62 s | 14.32 s |
| Median lag behind annotated word ends | 4.50 s | 0.64 s |
| Distinct accepted word positions sampled per run | 6–7 | 15–16 |

The table uses two fresh ordered runs per build with the same readiness probe. The baseline's two earlier ordered runs reached the next line at 10.37 and 10.64 s. The trial did so at 6.79 and 6.97 s. In both trial runs, the last Whisper result was the opening location. Subsequent updates came from the acoustic aligner. None of the 13 measured word thresholds advanced before its annotated onset. The reader can credit a word while its final sound is still being sustained. [Per-run measurements](acoustic-word-runs.csv)

## Skips, repeats and acquisition

| Physical glasses, one replay of each edit per build | 0.1.24 | Acoustic trial |
|---|---:|---:|
| Isolated word 8, silence, then return to word 4. Next printed line | 15.60 s | 10.94 s |
| Skip from word 3 to words 8–11, then return to word 4. Next printed line | 13.49 s | 7.60 s |
| Repeat from word 3 after word 4. Next printed line | 14.38 s | 9.78 s |
| Whole-book search on the ordered clip. First passage lock | 10.24 s | 10.25 s |

The trial held its place through the isolated out-of-order word and its following silence. On the longer skip, it reached word 11, then moved back to word 6 as it recognized the returned phrase. The baseline moved back to word 8. Both crossed to 2:17 on all three edited clips. With 94:5–8, both acquired 94:5 and missed a separate display update for the similar 94:6. The trial reached the last word of 94:8 within the observation window. The baseline reached word 2 of 94:7.

Loading the acoustic model only after the first Whisper lock caused a pilot run to miss most of 2:16 while it loaded. Preparing it before the ready signal made the post-lock improvement measurable. Counting detected speech toward the recovery timeout also kept the acoustic follower active across the deliberate two-second pause. Startup is paid each microphone session in this build. The universal APK grew from 100.8 to 317.9 MiB. These measurements cover two reciters, two ordered timing runs per build, and one run per edited condition.

## Playback through the glasses microphone

With page 3 selected, 0.1.24 found 2:16 at 8.65 s and advanced to the next printed line at 12.31 s. The trial found 2:16 at 5.53 s and stayed on the opening line. Neither reached 2:17 in the observation window. With whole-book search, 0.1.24 found 2:16 at 12.63 s and stayed there. The trial missed the passage. On a separate whole-book playback of Al-Ikhlas, the baseline first displayed 112:2 at 4.84 s and the trial first displayed 112:4 at 12.59 s.

Each room condition had one playback per build. The source recording was identical, but the glasses captured a fresh microphone signal every time. We could reproduce a post-lock gain with identical PCM on the glasses. The room tests did not establish faster live following or isolate what caused the trial to stall.

The final build passed nine reader checks on both the glasses and emulator. A separate emulator test acquired 2:16 with native Whisper and fed the remaining recorded sound, including a skip and return, through acoustic tracking into 2:17. Real-time emulator replays also had acquisition or timing failures. All performance figures above are from the physical glasses.

## What the reader follows

In 0.1.26-acoustic-trial, the original 0.1.24 Whisper search finds the initial passage across the Quran, or on the page selected by the wearer. Once it finds a word, the reader hands the live microphone samples to Tilawi's streaming FastConformer. The two recognizers use a single inference worker. Capture continues while either recognizer runs.

The second model processes 560 ms of new sound per call. It returns a likelihood for each of 1,025 CTC symbols every 80 ms. The aligner compares plausible Arabic subword symbols directly with character positions in the printed words. It consumes blank frames, collapses repeated CTC labels and tracks alternatives that have enough acoustic support. An unambiguous ending can advance the expected word within the current chunk. A word boundary can confirm a shorter or ambiguous ending. The HUD still moves by printed line.

A skipped or repeated passage can be recovered when two consecutive acoustic words identify a unique continuation from the preceding printed line through the next two lines. A single unexpected word can leave the reader in place. About 5.6 seconds of unmatched detected speech returns control to Whisper. Pauses do not spend that speech budget. Four seconds without detected voice releases acoustic tracking, and the baseline's rules govern reacquisition, including whole-book search after a long prayer pause.

This is direct alignment to a public model's Arabic subword scores. Golden Quran's phonetic model, word spans and scoring code are separate. Tilawi's model is offered under CC BY-NC 4.0 for research and noncommercial use. The model and ONNX Runtime are packaged with the trial, which has no Internet permission. [Tilawi model card and license](https://huggingface.co/yousifgamalo/quran-asr-onnx/blob/90fc0a4a2d94368d09d9530cd46139bfeeeb6824/README.md)

## How the comparison was measured

Both APKs ran on the same physical RG glasses over wireless ADB, using the owner's saved personal-reading microphone settings. In the timing runs, the test passed identical 16 kHz PCM blocks into the app's normal capture loop in real time. The recognizers, passage search, word updates and HUD animation ran on the glasses. A second test played identical audio through the PC speaker to the glasses microphone.

The test clock starts when playback starts, after the microphone reports ready. Startup is measured separately from the request to start listening. A line transition is counted when the actual HUD scroll crosses halfway to the new reading row. Internal word lag is the elapsed time from a recording-specific word end to the first sampled position at or beyond it. The ordered comparison uses the same 13 thresholds from 2:16 word 4 through 2:17 word 5. Several word positions can be passed in a single update.

The main recording is Alafasy's 2:16 followed by eight seconds of 2:17. Word 5 begins a new printed line at 5.15 seconds. The next page begins with 2:17 at 12.64 seconds. The edits reuse the earlier trial's exact PCM files. One skips from word 3 to words 8–11 and returns to word 4. Another plays only word 8 out of order and pauses two seconds before returning. A third repeats from word 3 after word 4. Al-Muaiqly's 94:5–8 tests similar consecutive ayahs with whole-book acquisition. [Audio edits and replay command](expected-next-word-trial.md) · [Alafasy recordings](https://everyayah.com/data/Alafasy_128kbps/) · [Al-Muaiqly recordings](https://everyayah.com/data/MaherAlMuaiqly128kbps/) · [Quran-align word timings](https://github.com/cpfair/quran-align/releases/tag/release-2016-11-24)
