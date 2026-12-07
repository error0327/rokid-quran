package dev.rokid.quran;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.*;
import android.os.SystemClock;
import java.io.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

final class Reciter {
  static long load(String path) {
    System.loadLibrary("quran_recitation");
    return loadNative(path);
  }

  private static native long loadNative(String path);

  static native String decode(long handle, short[] pcm);

  static native void cancel(long handle);

  private static native void resetCancellation(long handle);

  static native void free(long handle);

  interface Listener {
    void status(String message);

    default void ready(String message) {
      status(message);
    }

    int heard(String text, long voiceStartMs, long voiceEndMs);

    void error(String message);
  }

  interface Input {
    int read(short[] block);
  }

  private static final ExecutorService worker = Executors.newSingleThreadExecutor();

  static final class Models {
    // The inference worker owns both models. The UI only observes readiness.
    private long whisper;
    private AcousticModel acoustic;
    private volatile boolean ready;
    private Future<?> preparation;

    boolean isReady() {
      return ready;
    }

    void prepare(Context app) {
      if (ready || (preparation != null && !preparation.isDone())) return;
      preparation =
          worker.submit(
              () -> {
                try {
                  ensureLoaded(app);
                } catch (Exception | LinkageError e) {
                  android.util.Log.w("QuranModels", "Recognizer preparation failed", e);
                }
              });
    }

    private void ensureLoaded(Context app) throws IOException {
      if (ready) return;
      whisper = load(model(app).getPath());
      if (whisper == 0) throw new IOException(app.getString(R.string.model_error));
      try {
        acoustic = new AcousticModel(app);
      } catch (Exception | LinkageError unavailable) {
        android.util.Log.w("QuranAcoustic", "Continuing with Whisper", unavailable);
      }
      ready = true;
    }

    void release() {
      if (preparation != null) preparation.cancel(false);
      worker.execute(
          () -> {
            if (acoustic != null) {
              try {
                acoustic.close();
              } catch (Exception e) {
                android.util.Log.w("QuranAcoustic", "Model close failed", e);
              }
            }
            if (whisper != 0) free(whisper);
          });
    }
  }

  private static final int RATE = 16000;
  private final short[] ring = new short[RATE * 6];
  private final Context app;
  private final Listener events;
  private final Mushaf book;
  private final RecitationSearch search;
  private final java.util.function.IntConsumer display;
  private final short[] acousticRing = new short[RATE * 10];
  static final int WAVEFORM_BARS = 24;
  private final float[] waveform = new float[WAVEFORM_BARS];
  private int nextBar;
  private final boolean[] acousticSpeech =
      new boolean[acousticRing.length / MicSensitivity.Detector.FRAME];
  private final Models models;
  private AcousticAlignment alignment;
  private boolean acousticUnavailable;
  private final boolean openHall;
  private final MicSensitivity sensitivity;
  private volatile int pickupChannels = -1;
  private volatile boolean stopped;

  private record Focus(int line, long sample) {}

  private volatile Focus requested;
  private Focus active; // Only the inference worker changes the search and alignment.
  private long handle, written, voiced;
  private long captured, lastVoiceFrame, pendingVoiceStart = -1;
  private int available;
  private double noiseRms = -1;
  private boolean hasSignal;
  private AudioRecord mic;

  Reciter(
      Context context,
      Models models,
      boolean openHall,
      MicSensitivity sensitivity,
      Mushaf book,
      RecitationSearch search,
      java.util.function.IntConsumer display,
      Listener events) {
    app = context;
    this.models = models;
    this.openHall = openHall;
    this.sensitivity = sensitivity;
    this.events = events;
    this.book = book;
    this.search = search;
    this.display = display;
  }

  static File model(Context app) throws IOException {
    File f = new File(app.getFilesDir(), "quran-q5-v1.bin");
    if (f.length() == 59707625) return f;
    File part = new File(app.getFilesDir(), "quran-q5-v1.tmp");
    try (InputStream in = app.getAssets().open("reciter.bin");
        OutputStream out = new FileOutputStream(part)) {
      byte[] buf = new byte[65536];
      int n;
      while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
    }
    if (part.length() != 59707625 || !part.renameTo(f))
      throw new IOException(app.getString(R.string.model_incomplete));
    return f;
  }

  void start(Input source) {
    worker.execute(() -> run(source));
  }

  synchronized void refocus(int line) {
    requested = new Focus(line, captured);
    // Forget the Whisper window, keeping the acoustic capture clock monotonic.
    available = 0;
    written = voiced = 0;
    pendingVoiceStart = -1;
    notifyAll();
  }

  private void displayWord(int word) {
    Focus origin = active;
    app.getMainExecutor()
        .execute(
            () -> {
              if (!stopped && requested == origin) display.accept(word);
            });
  }

  synchronized void stop() {
    stopped = true;
    if (handle != 0) cancel(handle);
    notifyAll();
  }

  private void run(Input source) {
    Thread capture = null;
    try {
      if (stopped) return;
      models.ensureLoaded(app);
      if (stopped) return;
      acousticUnavailable = models.acoustic == null;
      if (!acousticUnavailable) {
        try {
          alignment = new AcousticAlignment(app.getAssets(), book, search, this::displayWord);
        } catch (Exception | LinkageError unavailable) {
          acousticUnavailable = true;
          android.util.Log.w("QuranAcoustic", "Continuing with Whisper", unavailable);
        }
      }
      long local = models.whisper;
      synchronized (this) {
        if (stopped) return;
        resetCancellation(local);
        handle = local;
      }
      events.status(app.getString(R.string.opening_mic));
      Input input = source == null ? openMicrophone() : source;
      if (stopped) return;
      capture = new Thread(() -> capture(input), "Quran microphone");
      capture.start();
      events.ready(micStatus(R.string.mic_ready));
      long readyAt = SystemClock.elapsedRealtime();
      String lastHint = "";
      long last = 0, lastVoice = 0, flushedVoice = 0;
      boolean following = false;
      int searches = 0;
      boolean triedOpening = false;
      boolean tryRecentAudio = false;
      String lastMatchedText = "";
      while (!stopped) {
        if (active != requested) {
          active = requested;
          search.focus(active.line());
          last = lastVoice = flushedVoice = 0;
          searches = 0;
          triedOpening = tryRecentAudio = false;
          lastMatchedText = lastHint = "";
          readyAt = SystemClock.elapsedRealtime();
          if (following && !acousticUnavailable) followSound(active.sample() * 1000 / RATE);
          continue;
        }
        short[] samples;
        long voiceStartMs, voiceEndMs;
        boolean earlyOpening, recentAudio;
        // A fast opening ayah can finish between two global searches. Retry
        // promptly at first, then use the normal cadence for ambiguous speech.
        int interval = following ? RATE / 2 : (searches < 4 ? RATE * 3 / 4 : RATE * 3 / 2);
        synchronized (this) {
          while (!stopped
              && active == requested
              && (available < (triedOpening ? RATE * 2 : RATE)
                  || !((voiced > lastVoice && written - last >= interval)
                      || (voiced > flushedVoice && written - voiced >= RATE / 2)))) {
            if (voiced == 0 && SystemClock.elapsedRealtime() - readyAt >= 2200) {
              String hint = micStatus(hasSignal ? R.string.mic_quiet : R.string.mic_no_signal);
              if (!hint.equals(lastHint)) {
                events.status(hint);
                lastHint = hint;
              }
            }
            wait(250);
          }
          if (stopped) break;
          if (active != requested) continue;
          // A distinctive first second can identify a passage. A short attempt
          // leaves the regular two-second pass and its retry budget available.
          earlyOpening = !triedOpening && available < RATE * 2;
          triedOpening = true;
          // Whisper can collapse two similar ayahs into one transcript while
          // the old words are still in the ring. Retry once on the newer speech.
          recentAudio = tryRecentAudio && available > RATE * 3;
          int length = recentAudio ? RATE * 5 / 2 : available;
          samples = new short[length];
          int begin = (int) ((written - length) % ring.length);
          int n = Math.min(length, ring.length - begin);
          System.arraycopy(ring, begin, samples, 0, n);
          System.arraycopy(ring, 0, samples, n, length - n);
          last = written;
          lastVoice = voiced;
          voiceEndMs = lastVoiceFrame * 1000 / RATE;
          voiceStartMs = pendingVoiceStart < 0 ? voiceEndMs : pendingVoiceStart * 1000 / RATE;
          pendingVoiceStart = -1;
          if (written - voiced >= RATE / 2) flushedVoice = voiced;
        }
        events.status(micStatus(R.string.mic_matching));
        liftQuietAudio(samples);
        String transcript = decode(local, samples);
        if (stopped || active != requested) continue;
        if (earlyOpening) last = 0;
        else searches++;
        int previous = search.position();
        int position = events.heard(transcript, voiceStartMs, voiceEndMs);
        boolean matched = position >= 0;
        if (!matched || position != previous) displayWord(position);
        if (matched) following = true;
        tryRecentAudio = matched && !recentAudio && transcript.equals(lastMatchedText);
        lastMatchedText = matched && !recentAudio ? transcript : "";
        if (matched && !stopped && !acousticUnavailable) followSound(voiceEndMs);
      }
    } catch (Exception | LinkageError e) {
      if (!stopped)
        events.error(
            e.getMessage() == null ? app.getString(R.string.mic_unavailable) : e.getMessage());
    } finally {
      stop();
      synchronized (this) {
        if (mic != null && mic.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) mic.stop();
      }
      if (capture != null)
        try {
          capture.join();
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
      if (mic != null) mic.release();
      synchronized (this) {
        handle = 0;
      }
    }
  }

  // One inference worker owns both models. Whisper can immediately use its rolling ring
  // when the local sound alignment stalls. Capture continues during either inference.
  private void followSound(long anchorMs) throws InterruptedException {
    try {
      trackSound(
          models.acoustic,
          alignment,
          anchorMs,
          this::readAcoustic,
          active == null ? 0 : active.sample());
    } catch (InterruptedException interrupted) {
      throw interrupted;
    } catch (Exception | LinkageError unavailable) {
      acousticUnavailable = true;
      android.util.Log.w("QuranAcoustic", "Continuing with Whisper", unavailable);
    }
  }

  interface AcousticInput {
    // Returns newly detected speech samples, or -1 when the stream ends.
    int read(long start, short[] chunk, long countedThrough) throws InterruptedException;
  }

  private synchronized int readAcoustic(long start, short[] chunk, long countedThrough)
      throws InterruptedException {
    long end = start + chunk.length;
    while (!stopped && active == requested && captured < end) wait(120);
    long lastSpeech = active == null ? lastVoiceFrame : Math.max(active.sample(), lastVoiceFrame);
    if (stopped
        || active != requested
        || captured - start > acousticRing.length
        || end - lastSpeech > 4L * RATE) return -1;
    int pos = (int) (start % acousticRing.length);
    int n = Math.min(chunk.length, acousticRing.length - pos);
    System.arraycopy(acousticRing, pos, chunk, 0, n);
    System.arraycopy(acousticRing, 0, chunk, n, chunk.length - n);
    int speech = 0, frame = MicSensitivity.Detector.FRAME;
    for (long t = Math.max(start, countedThrough); t < end; t += frame) {
      if (acousticSpeech[(int) (t / frame % acousticSpeech.length)]) speech += frame;
    }
    return speech;
  }

  static void trackSound(
      AcousticModel acoustic, AcousticAlignment alignment, long anchorMs, AcousticInput input)
      throws ai.onnxruntime.OrtException, InterruptedException {
    trackSound(acoustic, alignment, anchorMs, input, 0);
  }

  private static void trackSound(
      AcousticModel acoustic,
      AcousticAlignment alignment,
      long anchorMs,
      AcousticInput input,
      long earliest)
      throws ai.onnxruntime.OrtException, InterruptedException {
    acoustic.reset();
    alignment.anchor(anchorMs);
    long read = Math.max(earliest, anchorMs * RATE / 1000 - RATE * 2L);
    short[] chunk = new short[AcousticModel.SAMPLES];
    long unmatchedSpeech = 0;
    long countedThrough = anchorMs * RATE / 1000;
    boolean retried = false;
    while (!alignment.awaitsPassageAfterFatiha()) {
      int speech = input.read(read, chunk, countedThrough);
      if (speech < 0) return;
      unmatchedSpeech += speech;
      read += chunk.length;
      countedThrough = Math.max(countedThrough, read);
      long time = read * 1000 / RATE;
      long lastConfirmed = alignment.confirmedTime();
      liftQuietAudio(chunk);
      acoustic.feed(chunk, alignment, time);
      if (alignment.confirmedTime() > lastConfirmed) {
        unmatchedSpeech = 0;
        retried = false;
      }
      // Quiet room speech can leave the streaming encoder emitting blank frames
      // across the next phrase. Retry the buffered phrase with fresh model state.
      // Only new capture spends the Whisper fallback budget during the replay.
      if (!retried && time - alignment.confirmedTime() >= 2240 && unmatchedSpeech >= RATE) {
        acoustic.reset();
        alignment.anchor(alignment.confirmedTime());
        read = Math.max(earliest, read - 4L * chunk.length);
        retried = true;
      }
      if (unmatchedSpeech > 5600L * RATE / 1000) return;
    }
  }

  private String micStatus(int message) {
    String text = app.getString(message);
    int channels = pickupChannels;
    if (!openHall || channels < 0) return text;
    String pickup =
        channels > 1
            ? app.getString(R.string.room_channels, channels)
            : app.getString(channels == 1 ? R.string.standard_pickup : R.string.room_pickup);
    return app.getString(R.string.pickup_status, pickup, text);
  }

  private Input openMicrophone() throws IOException {
    int min =
        AudioRecord.getMinBufferSize(
            RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
    if (openHall) {
      try {
        mic =
            startRecorder(
                MediaRecorder.AudioSource.MIC,
                Math.max(min, RoomChannels.FRAME * 8) * RoomChannels.COUNT,
                true);
        return roomInput();
      } catch (SecurityException e) {
        throw e;
      } catch (RuntimeException | IOException unavailable) {
        android.util.Log.i("QuranMic", "Room input unavailable; using mono", unavailable);
      }
    }
    return openMono(min);
  }

  private Input openMono(int min) throws IOException {
    try {
      mic = startRecorder(MediaRecorder.AudioSource.MIC, Math.max(min, RATE), false);
    } catch (IOException | IllegalArgumentException | IllegalStateException primary) {
      mic = startRecorder(MediaRecorder.AudioSource.VOICE_RECOGNITION, Math.max(min, RATE), false);
    }
    pickupChannels = 1;
    return block -> mic.read(block, 0, block.length);
  }

  private Input roomInput() {
    pickupChannels = 0;
    RoomChannels mixer = new RoomChannels();
    short[] interleaved = new short[RoomChannels.COUNT * RoomChannels.FRAME];
    return block -> {
      int filled = 0;
      while (!stopped && filled < interleaved.length) {
        int n = mic.read(interleaved, filled, interleaved.length - filled);
        if (n <= 0) return n;
        filled += n;
      }
      if (stopped) return 0;
      pickupChannels = Math.max(pickupChannels, mixer.mix(interleaved, block));
      return RoomChannels.FRAME;
    };
  }

  private AudioRecord startRecorder(int source, int bufferSize, boolean room) throws IOException {
    if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
        != PackageManager.PERMISSION_GRANTED) {
      throw new SecurityException(app.getString(R.string.mic_permission));
    }
    AudioRecord recorder =
        room
            ? new AudioRecord.Builder()
                .setAudioSource(source)
                .setAudioFormat(
                    new AudioFormat.Builder()
                        .setSampleRate(RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelIndexMask((1 << RoomChannels.COUNT) - 1)
                        .build())
                .setBufferSizeInBytes(bufferSize)
                .build()
            : new AudioRecord(
                source,
                RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize);
    boolean ready = false;
    try {
      if (recorder.getState() != AudioRecord.STATE_INITIALIZED
          || (room && recorder.getChannelCount() != RoomChannels.COUNT))
        throw new IOException(app.getString(R.string.mic_unavailable));
      AudioManager audio = app.getSystemService(AudioManager.class);
      if (source == MediaRecorder.AudioSource.MIC) {
        AudioDeviceInfo first = null, array = null;
        int builtIns = 0;
        for (AudioDeviceInfo device : audio.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
          if (device.getType() != AudioDeviceInfo.TYPE_BUILTIN_MIC) continue;
          builtIns++;
          if (first == null) first = device;
          if (room && array == null)
            for (int count : device.getChannelCounts())
              if (count == RoomChannels.COUNT) array = device;
        }
        AudioDeviceInfo preferred =
            array != null ? array : (!openHall || builtIns == 1 ? first : null);
        if (preferred != null) recorder.setPreferredDevice(preferred);
      }
      if (openHall) {
        try {
          recorder.setPreferredMicrophoneDirection(MicrophoneDirection.MIC_DIRECTION_UNSPECIFIED);
          recorder.setPreferredMicrophoneFieldDimension(-1f);
        } catch (UnsupportedOperationException ignored) {
          // The four-channel input can still be available without direction control.
        }
      }
      synchronized (this) {
        if (stopped) throw new IOException(app.getString(R.string.mic_unavailable));
        recorder.startRecording();
      }
      if (recorder.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
        throw new IOException(app.getString(R.string.mic_unavailable));
      if (room) {
        for (AudioRecordingConfiguration config : audio.getActiveRecordingConfigurations()) {
          if (config.getClientAudioSessionId() != recorder.getAudioSessionId()) continue;
          int channels = config.getFormat().getChannelCount();
          if (channels > 0 && channels < RoomChannels.COUNT)
            throw new IOException("Device supplied only " + channels + " capture channels");
        }
      }
      ready = true;
      return recorder;
    } finally {
      if (!ready) recorder.release();
    }
  }

  private static void liftQuietAudio(short[] samples) {
    int peak = 0;
    for (short s : samples) peak = Math.max(peak, Math.abs((int) s));
    if (peak == 0 || peak >= 8192) return;
    float gain = Math.min(64f, 8192f / peak);
    for (int i = 0; i < samples.length; i++) samples[i] = (short) Math.round(samples[i] * gain);
  }

  private void capture(Input input) {
    try {
      try {
        captureFrames(input);
      } catch (RuntimeException failure) {
        synchronized (this) {
          if (stopped) return;
          if (!openHall
              || mic == null
              || mic.getChannelCount() != RoomChannels.COUNT
              || failure instanceof SecurityException) throw failure;
          android.util.Log.i("QuranMic", "Room capture stopped; switching to mono", failure);
          mic.release();
          mic = null;
          input =
              openMono(
                  AudioRecord.getMinBufferSize(
                      RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT));
          available = 0;
          noiseRms = -1;
        }
        captureFrames(input);
      }
    } catch (RuntimeException | IOException | LinkageError e) {
      if (!stopped) events.error(app.getString(R.string.mic_disconnected));
      stop();
    }
  }

  private void captureFrames(Input input) {
    short[] block = new short[800];
    short[] frame = new short[MicSensitivity.Detector.FRAME];
    while (!stopped) {
      // The detector extends speech past its last frame. Drop that tail and any
      // partially filled frame on a swipe, without reopening the microphone.
      Focus sourceFocus = requested;
      int filled = 0;
      try (MicSensitivity.Detector detector = new MicSensitivity.Detector(sensitivity)) {
        while (!stopped && sourceFocus == requested) {
          int n = input.read(block);
          if (n <= 0) {
            if (!stopped) throw new IllegalStateException(app.getString(R.string.mic_disconnected));
            break;
          }
          for (int offset = 0; offset < n && sourceFocus == requested; ) {
            int copy = Math.min(n - offset, frame.length - filled);
            System.arraycopy(block, offset, frame, filled, copy);
            offset += copy;
            filled += copy;
            if (filled == frame.length) {
              consumeFrame(frame, detector, sourceFocus);
              filled = 0;
            }
          }
        }
      }
    }
  }

  synchronized void copyWaveform(float[] bars) {
    int tail = waveform.length - nextBar;
    System.arraycopy(waveform, nextBar, bars, 0, tail);
    System.arraycopy(waveform, 0, bars, tail, nextBar);
  }

  private void consumeFrame(short[] block, MicSensitivity.Detector detector, Focus sourceFocus) {
    int n = block.length;
    long energy = 0, sum = 0;
    for (int i = 0; i < n; i++) {
      sum += block[i];
      energy += (long) block[i] * block[i];
    }
    double mean = sum / (double) n;
    double rms = Math.sqrt(Math.max(0, energy / (double) n - mean * mean));
    if (noiseRms < 0) noiseRms = rms;
    // Keep the existing quiet-recitation energy trigger alongside speech detection.
    boolean speech = detector.detect(block);
    boolean sound =
        speech || (sensitivity != MicSensitivity.LOW && rms > Math.max(8, noiseRms * 1.8));
    noiseRms += (rms - noiseRms) * (rms < noiseRms ? .35 : .01);
    synchronized (this) {
      if (sourceFocus != requested) return;
      // One bar per 20 ms of input. Compress the range so quiet recitation is visible.
      waveform[nextBar] = (float) Math.min(1, Math.log1p(rms / 32) / Math.log(257));
      nextBar = (nextBar + 1) % waveform.length;
      int pos = (int) (captured % acousticRing.length);
      acousticSpeech[pos / MicSensitivity.Detector.FRAME] = sound;
      int first = Math.min(n, acousticRing.length - pos);
      System.arraycopy(block, 0, acousticRing, pos, first);
      System.arraycopy(block, first, acousticRing, 0, n - first);
      captured += n;
      if (rms > 1) hasSignal = true;
      // Keep the end of a phrase available while recognition is busy.
      // A fresh phrase after a pause should not inherit words from the last one.
      if (sound && captured - lastVoiceFrame > RATE * 2L) {
        available = 0;
        pendingVoiceStart = -1;
      }
      if (!sound && available >= RATE * 2 && written - voiced >= RATE) return;
      for (int i = 0; i < n; i++) {
        ring[(int) (written++ % ring.length)] = block[i];
      }
      available = Math.min(ring.length, available + n);
      if (sound) {
        if (pendingVoiceStart < 0) pendingVoiceStart = captured - n;
        voiced = written;
        lastVoiceFrame = captured;
      }
      notifyAll();
    }
  }
}
