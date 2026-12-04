package dev.rokid.quran;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.test.InstrumentationTestCase;
import android.view.View;
import android.view.ViewGroup;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Recorded input exercises the same capture loop, recognizer and HUD callbacks as the glasses mic.
 */
public final class RecordedRecitation extends InstrumentationTestCase {
  private ReaderActivity activity;
  private View hud;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    Context app = getInstrumentation().getTargetContext();
    Intent intent =
        new Intent(app, ReaderActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
    activity = (ReaderActivity) getInstrumentation().startActivitySync(intent);
    hud = ((ViewGroup) activity.findViewById(android.R.id.content)).getChildAt(0);
    await("Tap for mic", 10000);
  }

  @Override
  protected void tearDown() throws Exception {
    try {
      if (activity != null) getInstrumentation().runOnMainSync(activity::finish);
    } finally {
      super.tearDown();
    }
  }

  private String label() {
    AtomicReference<String> s = new AtomicReference<>();
    getInstrumentation().runOnMainSync(() -> s.set(String.valueOf(hud.getContentDescription())));
    return s.get();
  }

  private void await(String expected, long timeout) {
    long until = SystemClock.elapsedRealtime() + timeout;
    String current;
    do {
      current = label();
      if (current.contains(expected)) return;
      SystemClock.sleep(50);
    } while (SystemClock.elapsedRealtime() < until);
    fail("Expected " + expected + ", saw " + current);
  }

  private void play(short[] audio) {
    ShortBuffer samples = ShortBuffer.wrap(audio);
    getInstrumentation()
        .runOnMainSync(
            () ->
                activity.startListening(
                    block -> {
                      SystemClock.sleep(50);
                      int n = Math.min(samples.remaining(), block.length);
                      samples.get(block, 0, n);
                      Arrays.fill(block, n, block.length, (short) 0);
                      return block.length;
                    }));
  }

  private short[] read(File file) throws Exception {
    ShortBuffer source =
        ByteBuffer.wrap(Files.readAllBytes(file.toPath()))
            .order(ByteOrder.LITTLE_ENDIAN)
            .asShortBuffer();
    short[] samples = new short[source.remaining()];
    source.get(samples);
    return samples;
  }

  public void testSilenceReportsNoMicSignalAndHoldsPage() {
    String page = label().split(", Tap for mic")[0];
    play(new short[0]);
    await("No mic signal", 12000);
    assertTrue(label(), label().startsWith(page + ","));
    getInstrumentation().runOnMainSync(() -> hud.performClick());
    await("Tap for mic", 1500);
  }

  public void testQuietRecitationFindsAlIkhlas() throws Exception {
    File file = new File(activity.getFilesDir(), "qa-112-1-604.pcm");
    short[] samples = read(file);
    double maxRms = 0;
    for (int i = 0; i < samples.length; i += 800) {
      double sum = 0;
      int end = Math.min(i + 800, samples.length);
      for (int j = i; j < end; j++) sum += (double) samples[j] * samples[j];
      maxRms = Math.max(maxRms, Math.sqrt(sum / (end - i)));
    }
    assertTrue(maxRms > 0);
    for (int i = 0; i < samples.length; i++)
      samples[i] = (short) Math.round(samples[i] * 32 / maxRms);
    play(samples);
    await("page 604, Following  ·  112:1", 20000);
  }

  public void testSharedRefrainAsksForMoreWordsAndHoldsPage() throws Exception {
    String page = label().split(", Tap for mic")[0];
    short[] samples = read(new File(activity.getFilesDir(), "shared-refrain.pcm"));
    play(samples);
    await("No clear match", 15000);
    SystemClock.sleep(samples.length * 1000L / 16000 + 2000);
    String current = label();
    assertTrue(current, current.startsWith(page + ",") && current.contains("No clear match"));
  }

  public void testRecordingFindsPrintedPage() throws Exception {
    File[] inputs =
        activity
            .getFilesDir()
            .listFiles(
                (dir, name) ->
                    name.matches("qa-[0-9]+-[0-9]+-[0-9]+(-from-[0-9]+-[0-9]+-[0-9]+)?[.]pcm"));
    assertTrue("Stage the recitation fixtures", inputs != null && inputs.length > 0);
    for (File file : inputs) {
      String[] ref = file.getName().replace(".pcm", "").split("-");
      play(read(file));
      if (ref.length > 4)
        await("page " + ref[7] + ", Following  ·  " + ref[5] + ":" + ref[6], 45000);
      await("page " + ref[3] + ", Following  ·  " + ref[1] + ":" + ref[2], 45000);
      getInstrumentation().runOnMainSync(() -> hud.performClick());
      await("Tap for mic", 1500);
    }
  }
}
