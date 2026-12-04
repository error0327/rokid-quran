package dev.rokid.quran;

import android.content.Context;
import android.media.*;
import android.os.SystemClock;
import java.io.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class Reciter {
  static {
    System.loadLibrary("quran_recitation");
  }

  static native long load(String path);

  static native String decode(long handle, short[] pcm);

  static native void cancel(long handle);

  static native void free(long handle);

  interface Listener {
    void status(String message);

    void heard(String text);

    void error(String message);
  }

  interface Input {
    int read(short[] block);
  }

  private static final ExecutorService worker = Executors.newSingleThreadExecutor();
  private static final int RATE = 16000;
  private final short[] ring = new short[RATE * 6];
  private final Context app;
  private final Listener events;
  private volatile boolean stopped;
  private long handle, written, voiced;
  private long captured, lastVoiceFrame;
  private int available;
  private double noiseRms = -1;
  private boolean hasSignal;
  private AudioRecord mic;

  Reciter(Context context, Listener events) {
    app = context;
    this.events = events;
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

  synchronized void stop() {
    stopped = true;
    if (handle != 0) cancel(handle);
    notifyAll();
  }

  private void run(Input source) {
    Thread capture = null;
    try {
      if (stopped) return;
      Input input = source == null ? openMicrophone() : source;
      capture = new Thread(() -> capture(input), "Quran microphone");
      capture.start();
      events.status(app.getString(R.string.mic_loading));
      long local = load(model(app).getPath());
      if (local == 0) throw new IOException(app.getString(R.string.model_error));
      synchronized (this) {
        handle = local;
      }
      events.status(app.getString(R.string.mic_ready));
      long readyAt = SystemClock.elapsedRealtime();
      String lastHint = "";
      long last = 0, lastVoice = 0;
      while (!stopped) {
        short[] samples;
        synchronized (this) {
          while (!stopped
              && (available < RATE * 2
                  || voiced <= lastVoice
                  || (written - last < RATE * 3 / 2 && written - voiced < RATE / 2))) {
            if (voiced == 0 && SystemClock.elapsedRealtime() - readyAt >= 2200) {
              String hint =
                  hasSignal
                      ? app.getString(R.string.mic_quiet)
                      : app.getString(R.string.mic_no_signal);
              if (!hint.equals(lastHint)) {
                events.status(hint);
                lastHint = hint;
              }
            }
            wait(250);
          }
          if (stopped) break;
          int length = available;
          samples = new short[length];
          int begin = (int) ((written - length) % ring.length);
          int n = Math.min(length, ring.length - begin);
          System.arraycopy(ring, begin, samples, 0, n);
          System.arraycopy(ring, 0, samples, n, length - n);
          last = written;
          lastVoice = voiced;
        }
        events.status(app.getString(R.string.mic_matching));
        liftQuietAudio(samples);
        String transcript = decode(local, samples);
        if (!stopped) events.heard(transcript);
      }
    } catch (Exception | LinkageError e) {
      if (!stopped)
        events.error(
            e.getMessage() == null ? app.getString(R.string.mic_unavailable) : e.getMessage());
    } finally {
      stop();
      if (mic != null && mic.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) mic.stop();
      if (capture != null)
        try {
          capture.join();
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
      if (mic != null) mic.release();
      synchronized (this) {
        if (handle != 0) {
          free(handle);
          handle = 0;
        }
      }
    }
  }

  private Input openMicrophone() throws IOException {
    int min =
        AudioRecord.getMinBufferSize(
            RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
    try {
      mic = startRecorder(MediaRecorder.AudioSource.MIC, Math.max(min, RATE));
    } catch (IOException | IllegalArgumentException | IllegalStateException primary) {
      mic = startRecorder(MediaRecorder.AudioSource.VOICE_RECOGNITION, Math.max(min, RATE));
    }
    return block -> mic.read(block, 0, block.length);
  }

  private AudioRecord startRecorder(int source, int bufferSize) throws IOException {
    AudioRecord recorder =
        new AudioRecord(
            source, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSize);
    boolean started = false;
    try {
      if (recorder.getState() != AudioRecord.STATE_INITIALIZED)
        throw new IOException(app.getString(R.string.mic_unavailable));
      if (source == MediaRecorder.AudioSource.MIC) {
        AudioManager audio = app.getSystemService(AudioManager.class);
        for (AudioDeviceInfo device : audio.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
          if (device.getType() == AudioDeviceInfo.TYPE_BUILTIN_MIC) {
            recorder.setPreferredDevice(device);
            break;
          }
        }
      }
      recorder.startRecording();
      started = recorder.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING;
      if (!started) throw new IOException(app.getString(R.string.mic_unavailable));
      return recorder;
    } finally {
      if (!started) recorder.release();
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
    short[] block = new short[800];
    try {
      while (!stopped) {
        int n = input.read(block);
        if (n <= 0) {
          if (!stopped) throw new IllegalStateException(app.getString(R.string.mic_disconnected));
          break;
        }
        long energy = 0, sum = 0;
        for (int i = 0; i < n; i++) {
          sum += block[i];
          energy += (long) block[i] * block[i];
        }
        double mean = sum / (double) n;
        double rms = Math.sqrt(Math.max(0, energy / (double) n - mean * mean));
        if (noiseRms < 0) noiseRms = rms;
        boolean sound = rms > Math.max(8, noiseRms * 1.8);
        noiseRms += (rms - noiseRms) * (rms < noiseRms ? .35 : .01);
        synchronized (this) {
          captured += n;
          if (rms > 1) hasSignal = true;
          // Keep the end of a phrase available while the model starts or is busy.
          // A fresh phrase after a pause should not inherit words from the last one.
          if (sound && captured - lastVoiceFrame > RATE * 2L) available = 0;
          if (!sound && available >= RATE * 2 && written - voiced >= RATE) continue;
          for (int i = 0; i < n; i++) {
            ring[(int) (written++ % ring.length)] = block[i];
          }
          available = Math.min(ring.length, available + n);
          if (sound) {
            voiced = written;
            lastVoiceFrame = captured;
          }
          notifyAll();
        }
      }
    } catch (RuntimeException e) {
      if (!stopped) events.error(app.getString(R.string.mic_disconnected));
      stop();
    }
  }
}
