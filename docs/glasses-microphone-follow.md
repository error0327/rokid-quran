# Following room recitation on the glasses microphone

## Reproducing the stall

The physical RG glasses heard a much quieter recording than the digital source. On one playback of Alafasy 2:16–17, the RMS level fell from −19.8 dBFS in the source file to −55.7 dBFS at the reader's microphone input. The highest microphone sample was 446 on a 16-bit scale. Before this fix, Whisper raised the level of quiet audio for its own decoder. The streaming acoustic model received the original levels.

I saved that microphone signal and compared both followers with the same samples and starting word. The anchor was 2:16 word 2 at four seconds on the capture clock. On the emulator, the 0.1.26 acoustic model and matcher advanced to words 6, 7 and 10, then held through 2:17 even when allowed to process the entire recording. The revised follower reached words 6–11 and recovered at 2:17 word 5. It still missed individual words. Holding the signal and the anchor fixed reproduced the failure independently of Whisper's search and the speaker placement.

Inspecting the streaming model's output on the saved signal showed two failure modes. Quiet syllables produced incomplete letter sequences that the word matcher discarded. Around the verse boundary the model also emitted long stretches without a new word boundary. Replaying the same samples with fresh streaming state recovered recognizable words including كَمَثَلِ and الَّذِي. Simply multiplying the entire capture by a constant did not restore reliable boundaries.

## Changes in 0.1.27

- The acoustic follower now applies the same bounded gain used by Whisper to quiet audio chunks. Processing works on a copy of the microphone data.
- At a word boundary, the matcher can accept a uniquely supported nearby word with one missing, extra or substituted letter. This applies to printed words of at least four letters, with at least three heard. An unexpected position still requires two adjacent words of evidence, including one exact match.
- After at least 2.24 seconds without a confirmed word and at least one second of detected unmatched speech, the reader retries the most recent 2.24 seconds once with fresh streaming state. A successful confirmation allows another retry on a later stall. Only new audio spends the existing Whisper fallback budget.

The initial passage search and microphone route are the same as in 0.1.26. An alternate Android voice-recognition input failed to deliver usable audio on these glasses and was discarded.

## Speaker comparison with 0.1.24

The same Windows speaker played the same 20.54-second mono WAV for each run. The recording contains Alafasy's 2:16 and the first eight seconds of 2:17. Each run restored the saved reader preferences, selected page 3, opened the built-in microphone in personal-reading mode at High sensitivity, and started playback at the reader's ready signal. The pair order was baseline then trial, trial then baseline, baseline then trial. Each playback was a fresh room recording.

Times below start at the playback cue. Microphone startup is separate. The time for a printed line is when the HUD scroll crossed halfway to that row. When Whisper first located the passage on the second row of 2:16, that initial scroll counted toward the line time. In the saved capture, cross-correlation put the room signal about 1.05 s behind the cue. Individual runs used the same cue and were not adjusted for this acoustic delay. Observation continued for 3.5 s after the nominal end of the recording.

| Pair | Build | Mic ready | First lock | Second printed line of 2:16 | First line of 2:17 | Distinct positions observed |
|---|---|---:|---:|---:|---:|---:|
| 1 | 0.1.24 | 0.35 s | 6.14 s | 12.79 s | Unreached | 4 |
| 1 | 0.1.27 | 6.41 s | 7.01 s | 9.03 s | 17.14 s | 11 |
| 2 | 0.1.24 | 0.35 s | 6.17 s | 15.99 s | Unreached | 3 |
| 2 | 0.1.27 | 6.86 s | 11.25 s | 11.55 s | 17.35 s | 4 |
| 3 | 0.1.24 | 0.35 s | 6.16 s | 12.71 s | 21.83 s | 5 |
| 3 | 0.1.27 | 6.52 s | 5.78 s | 17.21 s | 19.79 s | 3 |

The revised build crossed into 2:17 on all three runs. In pairs 1 and 2 the decoder trace ended at the initial Whisper lock, so subsequent position changes came from sound alignment. In pair 3 the trial held its opening position for about eleven seconds, used Whisper recovery for 2:16, then crossed into 2:17 acoustically. The baseline crossed on one of the three runs. It also crossed at 22.42 s and 21.92 s in two preliminary playbacks.

The median arrival at the second printed line improved from 12.79 s to 11.55 s after the cue. Including model loading before playback, the median time from the microphone tap to that line increased from 13.14 s to 18.41 s. The result covers one speaker, one passage and one glasses microphone configuration. The HUD can still jump over individual words.

The emulator passed the saved microphone regression, ten reader checks, and recorded skip, return and repeat cases that ran the production acoustic tracking loop through 2:17. The microphone recording used for the fixed-anchor comparison has SHA-256 `aa49380d5f405cd86f50e01dc306893f29abcf24dac0c70396c0e1fdbcd740e5`. The source WAV has SHA-256 `d5cab40513643d42008403a4ad15c821537d10fec19bd8d80aa4fd356e4f8f3b`.
