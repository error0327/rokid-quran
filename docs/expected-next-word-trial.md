# Expected-next-word tracking on Rokid glasses

This experiment compares the installed Quran 0.1.24 (commit `81f68fe`) with 0.1.25-trial. Once the reader has a passage, the trial checks whether the end of Whisper's transcript continues from the last accepted word. It can also accept a prefix of the immediate next word if Whisper returned its predecessor, at least three letters and at least half the expected word. Another word starting the same way in the nearby printed lines sends the transcript through the existing scorer. A miss also falls through to that scorer for skips and repeats.

Both builds use the same Whisper model, native decoder, microphone scheduling and HUD animation. The initial whole-Quran or selected-page search and the prayer-pause rules are shared. The production APK does not log audio or transcripts.

## Results

On the physical glasses, giving both matchers the same decoder output produced the same word position on all 83 updates after acquisition across 14 completed runs. On the emulator, two of 184 updates advanced one word earlier. Both words were on the line already being displayed. Across both devices, the matcher change alone moved zero printed-line transitions earlier.

| Ordered Alafasy 2:16–17, RG glasses | 0.1.24 | Trial |
|---|---:|---:|
| First lock with page 3 selected | 4.53 s | 4.56 s |
| Next printed line reaches the reading row | 10.83 s | 10.97 s |
| First line of 2:17 reaches the reading row | 17.24 s | 17.57 s |
| Delay from annotated word end until reader reaches or passes that word | 4.56 s | 4.59 s |

Times are from audio onset, except the last row, which measures lag. Each column takes the median of two runs. The last row first takes the median over the same 13 word thresholds in each run, from 2:16 word 4 through 2:17 word 5. A jump can pass multiple thresholds in one update. The next-line readings ranged from 10.30–11.36 s for 0.1.24 and 10.61–11.32 s for the trial. Differences between separate runs include changes in Whisper's window timing. On 17 ordered glasses updates after the reader reached 2:16 word 4, with the last captured voice before 20 s, the transcript arrived a median 3.31 s after that voice timestamp.

The unselected whole-book search found 2:16 at 10.33 s on the glasses with 0.1.24 and 10.39 s with the trial. After a four-word skip, both accepted word 11 and eventually crossed to 2:17. On the trial run, returning to the omitted passage moved the lock back from word 11 to word 8. Neither build displayed a return to word 4 on the earlier line. An isolated word 8 followed by silence produced no immediate jump on either build. Both resumed and crossed the page after the ordered recitation returned. The repeated-phrase recording also crossed the page on both.

In a separate whole-book run with Al-Muaiqly's 94:5–8, both builds found 94:5. Neither visibly tracked the similar 94:6 before advancing. The baseline next displayed 94:8 and the trial next displayed 94:7. Replaying either decoder trace through both matchers gave identical positions. One short recording per build establishes this limitation but cannot estimate its frequency. [Recordings](https://everyayah.com/data/MaherAlMuaiqly128kbps/)

For a microphone check, the PC played the same 8.46 s Al-Muaiqly recording of 112:1–4 through its current audio output. The trial first displayed 112:1 at 4.80 s, then 112:2 at 7.33 s and 112:4 at 14.15 s. The baseline first displayed 112:2 at 7.03 s and stayed there through the 18 s observation. Both used whole-book search. Each build heard a separate playback through the room. The initial search code is identical and the trial's shortcut activates only after acquisition. One acoustic run per build cannot attribute the difference to the shortcut.

The completed comparison contains 12 emulator and 14 glasses replays. Preliminary emulator runs with slow decoding and a glasses attempt in which no HUD lock was observed were excluded from timing. The experiment provides no measured speed benefit for promoting the transcript-based shortcut to the release branch. Earlier acoustic evidence would be a separate experiment. [Per-run timings](expected-next-word-runs.csv)

## Measurements

The main comparison feeds identical 16 kHz mono PCM to the reader's capture loop on the physical RG glasses and an Android 15 x86-64 emulator. The instrumentation waits for the model, sends 50 ms of samples at a time against a monotonic clock, and polls the HUD on the UI thread roughly every 25 ms. Audio time starts when the test releases the first block. The line transition is counted when the rendered scroll position passes the halfway point toward the new reading row. A word position is the reader's internal lock. Several words can share one lock update.

Each successful replay also supplies the native decoder's actual transcript windows, voice timestamps and delivery times. Both versions of `RecitationSearch` and `Mushaf` were replayed against each of those exact event sequences. The accepted word transitions were checked against the running build's HUD trace. This isolates the effect of the matcher from differences in when the device finishes each decode.

The ordered recording contains Alafasy reciting Al-Baqarah 2:16 and the first eight seconds of 2:17. The fifth word of 2:16 starts a new printed line at 5.15 s and ends at 5.98 s. The first word of 2:17 starts the next page at 12.64 s and ends at 13.52 s. The annotated times are specific to this recording. [Recordings](https://everyayah.com/data/Alafasy_128kbps/) · [Collin Fair's word alignments, CC BY 4.0](https://github.com/cpfair/quran-align/releases/tag/release-2016-11-24)

| Recording | Edit to the ordered recording |
|---|---|
| Several words skipped, then a return | Words 1–3, one second of silence, words 8–11, one second of silence, then word 4 onward |
| One out-of-order word | Words 1–3, one second of silence, word 8, two seconds of silence, then word 4 onward |
| Repetition | Words 1–4, one second of silence, then word 3 onward |

The selected-page runs choose Al-Baqarah and page 3 in the menu. The whole-book runs start listening without a page selection. The exact audio edits in milliseconds are `A[:4015] + silence(1000) + A[7195:] + silence(1000) + A[4015:] + B[:8000]`, `A[:4015] + silence(1000) + A[7195:8575] + silence(2000) + A[4015:] + B[:8000]`, and `A[:5145] + silence(1000) + A[3245:] + B[:8000]`. A and B are the complete 16 kHz recordings of 2:16 and 2:17 respectively.

## Repeating a timed run

Build the debug APK and Android test APK. To compare with the original installed build, use the trial's instrumentation APK with each target APK. Grant the microphone permission to the target user for acoustic testing. Stage a signed little-endian PCM recording under `files/<clip>.pcm` in the debug app's private files directory. Use the same device, settings, test APK and file for each run.

```powershell
adb -s $serial shell am instrument --user 0 -r -w -e class dev.rokid.quran.RecordedRecitation#testTimedFollowReplay -e clip ordered -e scope page dev.rokid.quran.test/android.test.InstrumentationTestRunner
```

Use `-e scope global` for whole-book search. Each `follow` event gives elapsed milliseconds, the zero-based accepted word and the rounded displayed line. Each `hypotheses` row gives decoder delivery time, captured voice start, captured voice end and the Arabic transcript.
