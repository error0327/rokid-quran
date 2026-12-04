package dev.rokid.quran;

import android.content.Context;
import android.media.*;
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
  private AudioRecord mic;

  Reciter(Context context, Listener events) {
    app = context.getApplicationContext();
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
      throw new IOException("Incomplete recitation model");
    return f;
  }

  void start() {
    start(null);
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
      events.status("Listening…");
      long local = load(model(app).getPath());
      if (local == 0) throw new IOException("Cannot load recitation model");
      synchronized (this) {
        handle = local;
      }
      long last = 0, lastVoice = 0;
      while (!stopped) {
        short[] samples;
        synchronized (this) {
          while (!stopped
              && (written < RATE * 2 || written - last < RATE * 3 / 2 || voiced <= lastVoice))
            wait(250);
          if (stopped) break;
          int length = (int) Math.min(ring.length, written);
          samples = new short[length];
          int begin = (int) ((written - length) % ring.length);
          int n = Math.min(length, ring.length - begin);
          System.arraycopy(ring, begin, samples, 0, n);
          System.arraycopy(ring, 0, samples, n, length - n);
          last = written;
          lastVoice = voiced;
        }
        String transcript = decode(local, samples);
        if (!stopped && !transcript.trim().isEmpty()) events.heard(transcript);
      }
    } catch (Exception | LinkageError e) {
      if (!stopped)
        events.error(e.getMessage() == null ? "Microphone unavailable" : e.getMessage());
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
    mic =
        new AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            Math.max(min, RATE));
    if (mic.getState() != AudioRecord.STATE_INITIALIZED)
      throw new IOException("Microphone unavailable");
    mic.startRecording();
    if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
      throw new IOException("Microphone unavailable");
    return block -> mic.read(block, 0, block.length);
  }

  private void capture(Input input) {
    short[] block = new short[800];
    try {
      while (!stopped) {
        int n = input.read(block);
        if (n <= 0) {
          if (!stopped) throw new IllegalStateException("Microphone disconnected");
          break;
        }
        long energy = 0;
        synchronized (this) {
          for (int i = 0; i < n; i++) {
            short s = block[i];
            ring[(int) (written++ % ring.length)] = s;
            energy += (long) s * s;
          }
          if (energy > n * 55L * 55L) voiced = written;
          notifyAll();
        }
      }
    } catch (RuntimeException e) {
      if (!stopped) events.error("Microphone disconnected");
      stop();
    }
  }
}
