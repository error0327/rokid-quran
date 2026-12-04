package dev.rokid.quran;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.SystemClock;
import android.test.InstrumentationTestCase;
import android.view.View;
import android.view.ViewGroup;
import java.io.File;
import java.io.InputStream;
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
    await(expected, timeout, null);
  }

  private void await(String expected, long timeout, String alternate) {
    long until = SystemClock.elapsedRealtime() + timeout;
    String current;
    do {
      current = label();
      if (current.contains(expected) || (alternate != null && current.contains(alternate))) return;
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

  public void testLastAyahRecordingTurnsPageWithoutNextAyah() throws Exception {
    play(read(new File(activity.getFilesDir(), "page-end-002016.pcm")));
    await("page 4, Continue  ·  2:17", 30000);
    SystemClock.sleep(1600);
    assertTrue(label(), label().contains("page 4, Continue  ·  2:17"));
  }

  public void testOpeningAyahStaysAtTopOfPrintedPage() throws Exception {
    play(read(new File(activity.getFilesDir(), "qa-2-6-3.pcm")));
    await("page 3, Following  ·  2:6", 20000);
    SystemClock.sleep(400); // Let a same-page scroll settle before sampling the HUD.
    Bitmap page;
    try (InputStream in = activity.getAssets().open("pages/003.webp")) {
      page = BitmapFactory.decodeStream(in);
    }
    Mushaf book = new Mushaf(activity.getAssets());
    Bitmap frame = hudFrame();
    int height = activity.getSharedPreferences("reader", 0).getInt("height", 0);
    int panelY = 220 + height * 17;
    float pixelsPerSourcePixel = 446f / page.getWidth();
    int startY = Math.round(book.top[3] * page.getHeight());
    int ink = 0, hits = 0;
    for (int y = 0; y < 170; y += 2) {
      int sourceY = startY + (int) ((y + .5f) / pixelsPerSourcePixel);
      for (int x = 2; x < 444; x += 2) {
        int actual = Color.green(frame.getPixel(12 + x, panelY + y));
        if (Color.green(page.getPixel((int) ((x + .5f) / pixelsPerSourcePixel), sourceY)) > 180) {
          ink++;
          if (actual > 80) hits++;
        }
      }
    }
    assertTrue("Printed ink must align with the top of page 3", ink > 100 && hits > ink * .85);
  }

  private Bitmap hudFrame() {
    Bitmap frame = Bitmap.createBitmap(480, 640, Bitmap.Config.ARGB_8888);
    getInstrumentation()
        .runOnMainSync(
            () -> {
              Canvas canvas = new Canvas(frame);
              float scale = Math.min(hud.getWidth() / 480f, hud.getHeight() / 640f);
              canvas.scale(1 / scale, 1 / scale);
              canvas.translate(
                  -(hud.getWidth() - 480 * scale) / 2, -(hud.getHeight() - 640 * scale) / 2);
              hud.draw(canvas);
            });
    return frame;
  }

  public void testOnlyLatestMatchedWordGainsWeight() throws Exception {
    play(read(new File(activity.getFilesDir(), "qa-112-1-604.pcm")));
    await("page 604, Following  ·  112:1", 20000);
    SystemClock.sleep(2200); // Let the final phrase finish decoding.
    Bitmap following = hudFrame();
    getInstrumentation().runOnMainSync(() -> hud.performClick());
    Bitmap plain = hudFrame();
    Mushaf book = new Mushaf(activity.getAssets());
    int height = activity.getSharedPreferences("reader", 0).getInt("height", 0);
    int top = 220 + height * 17;
    // Independent bounds for أَحَدٌ (112:1:4) in the printed 345 × 550 viewBox.
    float scale = 446f / 345;
    int windowY = Math.round(book.top[604] * 893);
    int y1 = top + (int) (80.31f * scale - windowY * 446f / 560) - 4;
    int y2 = top + (int) (104.77f * scale - windowY * 446f / 560) + 4;
    int left = 12 + (int) (242.12f * scale) - 4;
    int right = 12 + (int) (267.48f * scale) + 4;
    int gained = 0;
    for (int y = top; y < top + 192; y++) {
      for (int x = 12; x < 458; x++) {
        int delta = Color.green(following.getPixel(x, y)) - Color.green(plain.getPixel(x, y));
        if (delta == 0) continue;
        assertTrue(
            "Ink changed outside the matched word", x >= left && x <= right && y >= y1 && y <= y2);
        if (delta > 40) gained++;
      }
    }
    assertTrue("The heard word should have visibly heavier strokes", gained > 40);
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
      if (ref.length > 4) {
        Mushaf book = new Mushaf(activity.getAssets());
        int startPage = Integer.parseInt(ref[7]);
        String atTurn = null;
        if (startPage < 604) {
          int boundary = book.pageFirst[startPage + 1];
          Mushaf.Word end = book.words.get(boundary - 1), next = book.words.get(boundary);
          if (end.surah() == Integer.parseInt(ref[5]) && end.ayah() == Integer.parseInt(ref[6]))
            atTurn = "page " + next.page() + ", Continue  ·  " + next.surah() + ":" + next.ayah();
        }
        await("page " + ref[7] + ", Following  ·  " + ref[5] + ":" + ref[6], 45000, atTurn);
      }
      await("page " + ref[3] + ", Following  ·  " + ref[1] + ":" + ref[2], 45000);
      getInstrumentation().runOnMainSync(() -> hud.performClick());
      await("Tap for mic", 1500);
    }
  }
}
