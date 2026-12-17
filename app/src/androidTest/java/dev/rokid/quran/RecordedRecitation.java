package dev.rokid.quran;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.SystemClock;
import android.test.InstrumentationTestCase;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import java.io.File;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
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

  /** Replay a named 16 kHz fixture in real time on either the emulator or the glasses. */
  public void testTimedFollowReplay() throws Exception {
    android.os.Bundle args =
        ((android.test.InstrumentationTestRunner) getInstrumentation()).getArguments();
    String clip = args.getString("clip");
    if (clip == null) return;
    if (!"global".equals(args.getString("scope"))) selectPageThree();
    short[] pcm = read(new File(activity.getFilesDir(), clip + ".pcm"));
    boolean live = "true".equals(args.getString("live"));
    CountDownLatch ready = new CountDownLatch(1);
    long[] start = new long[1];
    int[] sent = new int[1];
    long opening = SystemClock.elapsedRealtime();
    try {
      getInstrumentation()
          .runOnMainSync(
              () ->
                  activity.startListening(
                      live
                          ? null
                          : block -> {
                            try {
                              ready.await();
                            } catch (InterruptedException e) {
                              Thread.currentThread().interrupt();
                              return -1;
                            }
                            int n = Math.min(block.length, Math.max(0, pcm.length - sent[0]));
                            if (n > 0) System.arraycopy(pcm, sent[0], block, 0, n);
                            Arrays.fill(block, n, block.length, (short) 0);
                            sent[0] += block.length;
                            long delay = start[0] + sent[0] / 16 - SystemClock.elapsedRealtime();
                            if (delay > 0) SystemClock.sleep(delay);
                            return block.length;
                          }));
      await("Mic ready", 30000, "finding ayah");
      android.os.Bundle startup = new android.os.Bundle();
      startup.putString("readyMs", String.valueOf(SystemClock.elapsedRealtime() - opening));
      getInstrumentation().sendStatus(1, startup);
      // Save the exact decoder evidence so both matchers can also be scored on identical windows.
      java.lang.reflect.Field reciterField = ReaderActivity.class.getDeclaredField("reciter");
      reciterField.setAccessible(true);
      Reciter reciter = (Reciter) reciterField.get(activity);
      java.lang.reflect.Field listenerField = Reciter.class.getDeclaredField("events");
      listenerField.setAccessible(true);
      Reciter.Listener delegate = (Reciter.Listener) listenerField.get(reciter);
      StringBuffer hypotheses = new StringBuffer();
      listenerField.set(
          reciter,
          new Reciter.Listener() {
            public void status(String value) {
              delegate.status(value);
            }

            public void error(String value) {
              delegate.error(value);
            }

            public int heard(String value, long begin, long end) {
              hypotheses
                  .append(SystemClock.elapsedRealtime() - start[0])
                  .append('|')
                  .append(begin)
                  .append('|')
                  .append(end)
                  .append('|')
                  .append(value.replace('\n', ' '))
                  .append('\n');
              return delegate.heard(value, begin, end);
            }
          });
      java.lang.reflect.Field display = ReaderActivity.class.getDeclaredField("displayedRow");
      display.setAccessible(true);
      java.lang.reflect.Field lock = ReaderActivity.class.getDeclaredField("lock");
      lock.setAccessible(true);
      int[] frame = new int[2];
      int lastWord = -1, lastRow = -1;
      boolean capture = live && "true".equals(args.getString("captureFixture"));
      java.lang.reflect.Field counter = null;
      short[] ring = null;
      long cursor = 0;
      ByteBuffer fixture = null;
      if (capture) {
        counter = Reciter.class.getDeclaredField("captured");
        counter.setAccessible(true);
        java.lang.reflect.Field buffer = Reciter.class.getDeclaredField("acousticRing");
        buffer.setAccessible(true);
        synchronized (reciter) {
          ring = (short[]) buffer.get(reciter);
          cursor = counter.getLong(reciter);
        }
        fixture = ByteBuffer.allocate(pcm.length * 2).order(ByteOrder.LITTLE_ENDIAN);
      }
      start[0] = SystemClock.elapsedRealtime();
      ready.countDown();
      if (live) {
        android.os.Bundle playback = new android.os.Bundle();
        playback.putString("playClip", clip);
        getInstrumentation().sendStatus(1, playback);
      }
      while (SystemClock.elapsedRealtime() - start[0] < pcm.length / 16 + 3500) {
        if (capture && fixture.hasRemaining()) {
          synchronized (reciter) {
            long end = counter.getLong(reciter);
            assertTrue(end - cursor <= ring.length);
            while (cursor < end && fixture.hasRemaining())
              fixture.putShort(ring[(int) (cursor++ % ring.length)]);
          }
        }
        getInstrumentation()
            .runOnMainSync(
                () -> {
                  try {
                    frame[0] = lock.getInt(activity);
                    frame[1] = Math.round(display.getFloat(activity));
                  } catch (IllegalAccessException e) {
                    throw new AssertionError(e);
                  }
                });
        if (frame[0] >= 0 && (frame[0] != lastWord || frame[1] != lastRow)) {
          lastWord = frame[0];
          lastRow = frame[1];
          android.os.Bundle event = new android.os.Bundle();
          event.putString(
              "follow",
              (SystemClock.elapsedRealtime() - start[0]) + "," + lastWord + "," + lastRow);
          getInstrumentation().sendStatus(1, event);
        }
        SystemClock.sleep(25);
      }
      android.os.Bundle trace = new android.os.Bundle();
      if (capture) {
        assertFalse("Room capture incomplete", fixture.hasRemaining());
        Files.write(
            new File(activity.getFilesDir(), "speaker-fixture.pcm").toPath(), fixture.array());
      }
      trace.putString("hypotheses", hypotheses.toString());
      getInstrumentation().sendStatus(1, trace);
      assertTrue("No passage acquired during " + clip + ": " + label(), lastWord >= 0);
    } finally {
      ready.countDown();
    }
  }

  public void testSilenceReportsNoMicSignalAndHoldsPage() {
    String page = label().split(", Tap for mic")[0];
    play(new short[0]);
    await("No mic signal", 12000);
    assertTrue(label(), label().startsWith(page + ","));
    getInstrumentation().runOnMainSync(() -> hud.performClick());
    await("Tap for mic", 1500);
  }

  /**
   * Exercise the two recognizers at device speed, independent of the emulator's real-time clock.
   */
  public void testAcousticHandoffOnRecordedSkip() throws Exception {
    android.os.Bundle args =
        ((android.test.InstrumentationTestRunner) getInstrumentation()).getArguments();
    String clip = args.getString("clip", "");
    if (!java.util.List.of("acoustic-skiphold", "acoustic-skipreturn", "acoustic-repeat")
        .contains(clip)) return;
    short[] pcm = read(new File(activity.getFilesDir(), clip + ".pcm"));
    Mushaf book = new Mushaf(activity.getAssets());
    RecitationSearch search = new RecitationSearch(book, 3);
    int openingSamples = 4 * 16000;
    long whisper = Reciter.load(Reciter.model(activity).getPath());
    assertTrue(whisper != 0);
    try {
      int lock = search.heard(Reciter.decode(whisper, Arrays.copyOf(pcm, openingSamples)), 0, 4000);
      assertTrue("Whisper failed to find the recorded opening", lock >= 0);
      assertEquals(16, book.words.get(lock).ayah());
    } finally {
      Reciter.free(whisper);
    }
    java.util.ArrayList<Integer> words = new java.util.ArrayList<>();
    AcousticAlignment alignment =
        new AcousticAlignment(activity.getAssets(), book, search, words::add);
    try (AcousticModel model = new AcousticModel(activity)) {
      Reciter.trackSound(
          model,
          alignment,
          4000,
          (start, chunk, countedThrough) -> {
            if (clip.equals("acoustic-skiphold") && alignment.confirmedTime() <= 8395)
              assertTrue(
                  "Jumped to the isolated eighth word", search.position() < book.pageFirst[4] - 4);
            return readFixture(pcm, start, chunk, countedThrough);
          });
    }
    assertTrue("Expected several acoustic advances", words.size() >= 5);
    assertEquals(17, book.words.get(search.position()).ayah());
  }

  /** Reuse a captured speaker playback with an identical passage anchor on slow emulators. */
  public void testSpeakerFixtureAfterLock() throws Exception {
    android.os.Bundle args =
        ((android.test.InstrumentationTestRunner) getInstrumentation()).getArguments();
    if (!"speaker-fixture".equals(args.getString("clip"))) return;
    short[] pcm = read(new File(activity.getFilesDir(), "speaker-fixture.pcm"));
    Mushaf book = new Mushaf(activity.getAssets());
    RecitationSearch search = new RecitationSearch(book, 3);
    int anchorMs = 4000;
    int anchor = search.heard("أولئك الذين", 0, anchorMs);
    assertEquals(book.pageFirst[4] - 10, anchor);
    java.util.List<Integer> words = new java.util.ArrayList<>();
    AcousticAlignment alignment =
        new AcousticAlignment(activity.getAssets(), book, search, words::add);
    try (AcousticModel model = new AcousticModel(activity)) {
      Reciter.trackSound(
          model,
          alignment,
          anchorMs,
          (start, chunk, countedThrough) -> readFixture(pcm, start, chunk, countedThrough));
    }
    assertTrue(
        "Did not advance through 2:16: " + words,
        words.stream().anyMatch(w -> w > anchor && w < book.pageFirst[4]));
    assertEquals("Final acoustic positions " + words, 17, book.words.get(search.position()).ayah());
  }

  private static int readFixture(short[] pcm, long start, short[] chunk, long countedThrough) {
    int end = (int) start + chunk.length;
    if (end > pcm.length) return -1;
    System.arraycopy(pcm, (int) start, chunk, 0, chunk.length);
    int speech = 0;
    for (int i = (int) Math.max(start, countedThrough); i < end; i++)
      if (Math.abs((int) pcm[i]) > 8) speech++;
    return speech;
  }

  private void selectSurah(int number) {
    getInstrumentation().runOnMainSync(activity::onBackPressed);
    Runnable tab =
        () ->
            activity.dispatchKeyEvent(
                new android.view.KeyEvent(
                    android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_TAB));
    getInstrumentation().runOnMainSync(tab);
    getInstrumentation().runOnMainSync(() -> hud.performClick());
    String selected = "Surahs, " + number + ",";
    for (int i = 0; i < 114 && !label().startsWith(selected); i++)
      getInstrumentation().runOnMainSync(tab);
    assertTrue(label(), label().startsWith(selected));
    getInstrumentation().runOnMainSync(() -> hud.performClick());
  }

  private void selectPageThree() {
    selectSurah(2);
    for (int i = 0; i < 24 && !label().contains("page 3,"); i++)
      getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_TAB);
    assertTrue(label(), label().contains("page 3,"));
  }

  public void testSelectedPageHoldsThenReacquiresAfterPrayerPause() throws Exception {
    selectPageThree();
    short[] ikhlas = read(new File(activity.getFilesDir(), "qa-112-1-604.pcm"));
    short[] baqarah = read(new File(activity.getFilesDir(), "qa-2-6-3.pcm"));
    int chosen = ikhlas.length + 16000 * 5;
    int resumed = chosen + baqarah.length + 16000 * 11;
    short[] audio = new short[resumed + ikhlas.length];
    System.arraycopy(ikhlas, 0, audio, 0, ikhlas.length);
    System.arraycopy(baqarah, 0, audio, chosen, baqarah.length);
    System.arraycopy(ikhlas, 0, audio, resumed, ikhlas.length);
    play(audio);
    await("No clear match", 7500);
    assertTrue(label(), label().contains("page 3,"));
    await("page 3, Following  ·  2:6", 25000);
    await("page 604, Following  ·  112:1", 65000);
  }

  public void testFatihaFollowedByADistantSurah() throws Exception {
    selectSurah(1);
    play(read(new File(activity.getFilesDir(), "fatiha-and-next.pcm")));
    await("page 1, Following  ·  1:7", 45000);
    await("page 604, Following  ·  112:1", 20000);
  }

  public void testDistinctiveFirstSecondFindsAlIkhlas() throws Exception {
    short[] clip = read(new File(activity.getFilesDir(), "muaiqly-112001.pcm"));
    assertTrue(clip.length >= 16000);
    ShortBuffer opening = ShortBuffer.wrap(clip, 0, 16000);
    CountDownLatch release = new CountDownLatch(1);
    try {
      getInstrumentation()
          .runOnMainSync(
              () ->
                  activity.startListening(
                      block -> {
                        if (opening.hasRemaining()) {
                          int count = Math.min(block.length, opening.remaining());
                          opening.get(block, 0, count);
                          return count;
                        }
                        // Hold the input clock at one second until the reader has matched.
                        try {
                          release.await();
                        } catch (InterruptedException interrupted) {
                          Thread.currentThread().interrupt();
                        }
                        return -1;
                      }));
      await("page 604, Following  ·  112:1", 20000);
    } finally {
      release.countDown();
    }
  }

  public void testSimilarAyahsFollowInOrder() throws Exception {
    play(read(new File(activity.getFilesDir(), "muaiqly-94-5-8.pcm")));
    for (int ayah = 5; ayah <= 8; ayah++) {
      await("page 597, Following  ·  94:" + ayah, 20000);
    }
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

  public void testSensitivityLevelsOnTheSameQuietRecitation() throws Exception {
    short[] recording = read(new File(activity.getFilesDir(), "qa-112-1-604.pcm"));
    int[] detected = new int[4];
    for (int attenuation = 32; attenuation <= 1024; attenuation *= 2) {
      for (MicSensitivity level : MicSensitivity.values()) {
        short[] frame = new short[MicSensitivity.Detector.FRAME];
        try (MicSensitivity.Detector detector = new MicSensitivity.Detector(level)) {
          for (int pos = 0; pos + frame.length <= recording.length; pos += frame.length) {
            for (int i = 0; i < frame.length; i++)
              frame[i] = (short) (recording[pos + i] / attenuation);
            if (detector.detect(frame)) detected[level.ordinal()]++;
          }
        }
      }
    }
    String counts = Arrays.toString(detected);
    assertTrue(counts, detected[0] <= detected[1]);
    assertTrue(counts, detected[1] < detected[2]);
    assertTrue(counts, detected[2] < detected[3]);
  }

  public void testLastPrintedLineKeepsNextPageVisibleDuringSilence() throws Exception {
    Mushaf book = new Mushaf(activity.getAssets());
    play(read(new File(activity.getFilesDir(), "page-end-002016.pcm")));
    await("page 3, Following  ·  2:16", 30000);
    int last = book.pageFirst[4] - 1;
    long deadline = SystemClock.elapsedRealtime() + 20000;
    while (lockedWord() != last && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(50);
    assertEquals(last, lockedWord());
    SystemClock.sleep(1600);
    assertTrue(label(), label().contains("page 3, Following  ·  2:16"));
    assertFollowingRows(book, last);
  }

  public void testMinshawiReachesLastWordAfterRepeatingPartOfAyah() throws Exception {
    Mushaf book = new Mushaf(activity.getAssets());
    int finalWord = book.pageFirst[4];
    while (book.words.get(finalWord + 1).ayah() == 17) finalWord++;
    java.lang.reflect.Field position = ReaderActivity.class.getDeclaredField("lock");
    position.setAccessible(true);
    play(read(new File(activity.getFilesDir(), "minshawi-002016-002017.pcm")));
    await("page 4, Following  ·  2:17", 35000);
    long deadline = SystemClock.elapsedRealtime() + 35000;
    // The visible ayah label alone would also pass if tracking stalled halfway through.
    while (position.getInt(activity) != finalWord && SystemClock.elapsedRealtime() < deadline)
      SystemClock.sleep(100);
    assertEquals("Expected the last word of 2:17", finalWord, position.getInt(activity));
  }

  public void testMissedPageEndingShowsNextLinesAndRecovers() throws Exception {
    short[] end = read(new File(activity.getFilesDir(), "page-end-002016.pcm"));
    short[] joined = read(new File(activity.getFilesDir(), "qa-2-17-4-from-2-16-3.pcm"));
    // Omit the final seconds of 2:16, pause at the page break, then resume at 2:17.
    int cut = 16000 * 7, resume = 16000 * 22;
    short[] skipped = new short[resume + joined.length - end.length];
    System.arraycopy(end, 0, skipped, 0, cut);
    System.arraycopy(joined, end.length, skipped, resume, joined.length - end.length);
    play(skipped);
    await("page 3, Following  ·  2:16", 18000);
    SystemClock.sleep(1600);
    assertTrue(label(), label().contains("page 3, Following"));
    assertFollowingRows(new Mushaf(activity.getAssets()), lockedWord());
    getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_LEFT);
    assertEquals(-1, lockedWord());
    getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_RIGHT);
    assertTrue(label(), label().contains("page 3,"));
    assertEquals(-1, lockedWord());
    await("page 4, Following  ·  2:17", 40000);
  }

  public void testRecitedLineIsSecondWithTwoLinesAhead() throws Exception {
    play(read(new File(activity.getFilesDir(), "qa-2-6-3.pcm")));
    await("page 3, Following  ·  2:6", 20000);
    SystemClock.sleep(400); // Allow the first visual scroll to settle.
    int position = lockedWord();
    assertFollowingRows(new Mushaf(activity.getAssets()), position);
  }

  public void testPrintedSurahOpeningSeparatesTwoPassages() throws Throwable {
    Mushaf book = new Mushaf(activity.getAssets());
    int opening = book.firstWord[113];
    int top = 220 + activity.getSharedPreferences("reader", 0).getInt("height", 0) * 17;
    ReadingRows.Row heading = new ReadingRows.Row(604, 253, 357, 0, 0);
    selectSurah(113);
    assertPrintedRow(hudFrame(), top, heading, "Al-Falaq heading and Basmala");

    runTestOnUiThread(
        () -> {
          swipeLine(false);
          scrollAnimation().end();
        });
    Bitmap before = hudFrame();
    assertPrintedRow(before, top + 96, heading, "Opening between two surahs");
    Mushaf.PrintedLine closing = book.lines.get(book.lineAt(opening) - 1);
    assertPrintedRow(
        before,
        top + 48,
        new ReadingRows.Row(closing.page(), closing.topPx(), closing.bottomPx(), 0, 0),
        "Al-Ikhlas ending");

    getInstrumentation().runOnMainSync(() -> activity.followAt(opening));
    SystemClock.sleep(400);
    assertEquals(opening, lockedWord());
    assertPrintedRow(hudFrame(), top, heading, "Opening while voice following");
  }

  public void testFourRowsAtBookEdgesAndInsidePageLongAyah() throws Exception {
    Mushaf book = new Mushaf(activity.getAssets());
    play(new short[0]);
    int middle = book.lines.get(book.lineAt(book.pageFirst[48]) + 7).firstWord();
    for (int word : new int[] {0, middle, book.words.size() - 1}) {
      getInstrumentation().runOnMainSync(() -> activity.followAt(word));
      SystemClock.sleep(400);
      assertFollowingRows(book, word);
    }
  }

  private void swipeLine(boolean forward) {
    long start = SystemClock.uptimeMillis();
    for (int i = 0; i <= 2; i++) {
      int action =
          i == 0
              ? MotionEvent.ACTION_DOWN
              : i == 1 ? MotionEvent.ACTION_MOVE : MotionEvent.ACTION_UP;
      float x = forward ? 350 - 130 * i : 90 + 130 * i;
      MotionEvent event = MotionEvent.obtain(start, start + i * 20, action, x, 320, 0);
      hud.dispatchTouchEvent(event);
      event.recycle();
    }
  }

  private void checkGlide(boolean forward, int rows) throws Throwable {
    int top = 220 + activity.getSharedPreferences("reader", 0).getInt("height", 0) * 17;
    runTestOnUiThread(
        () -> {
          Bitmap before = drawHudFrame();
          swipeLine(forward);
          ValueAnimator glide = scrollAnimation();
          assertNotNull("Each swipe should animate", glide);
          assertEquals(190L + 40 * rows, glide.getDuration());
          glide.setCurrentFraction(0);
          assertSameStrip(before, top, drawHudFrame(), top, 192);
          glide.setCurrentFraction(.5f);
          int moved = 24 * rows;
          assertSameStrip(
              before,
              top + (forward ? moved : 0),
              drawHudFrame(),
              top + (forward ? 0 : moved),
              192 - moved);
          glide.end();
        });
  }

  public void testManualGlideFromFreshPageAndAcrossSeam() throws Throwable {
    Mushaf book = new Mushaf(activity.getAssets());
    int seam = book.lineAt(book.pageFirst[2]);
    selectSurah(2);
    checkGlide(false, 2);
    assertTrue(label(), label().contains("page 1,"));
    assertFollowingRows(book, book.lines.get(seam - 1).firstWord());
    checkGlide(true, 2);
    assertTrue(label(), label().contains("page 2,"));
    assertFollowingRows(book, book.pageFirst[2]);
    runTestOnUiThread(
        () -> {
          swipeLine(true);
          scrollAnimation().setCurrentFraction(.5f);
          Bitmap halfway = drawHudFrame();
          swipeLine(true);
          scrollAnimation().setCurrentFraction(0);
          int top = 220 + activity.getSharedPreferences("reader", 0).getInt("height", 0) * 17;
          assertSameStrip(halfway, top, drawHudFrame(), top, 192);
          scrollAnimation().end();
        });
    assertFollowingRows(book, book.lines.get(seam + 2).firstWord());
    selectSurah(1);
    runTestOnUiThread(
        () -> {
          swipeLine(false);
          assertNull(scrollAnimation());
        });
    checkGlide(true, 1);
    assertFollowingRows(book, book.lines.get(1).firstWord());
  }

  public void testSwipeRefocusesAfterStalledMatch() throws Throwable {
    swipeToNewRecording(true);
  }

  public void testSwipeRefocusesBeforeFirstMatch() throws Throwable {
    swipeToNewRecording(false);
  }

  private void swipeToNewRecording(boolean matched) throws Throwable {
    Mushaf book = new Mushaf(activity.getAssets());
    selectPageThree();
    AtomicReference<ShortBuffer> audio =
        new AtomicReference<>(
            matched
                ? ShortBuffer.wrap(read(new File(activity.getFilesDir(), "qa-2-6-3.pcm")))
                : ShortBuffer.allocate(0));
    getInstrumentation()
        .runOnMainSync(
            () ->
                activity.startListening(
                    block -> {
                      SystemClock.sleep(50);
                      ShortBuffer current = audio.get();
                      int n = Math.min(current.remaining(), block.length);
                      current.get(block, 0, n);
                      Arrays.fill(block, n, block.length, (short) 0);
                      return block.length;
                    }));
    if (matched) {
      await("page 3, Following  ·  2:6", 30000);
      audio.set(ShortBuffer.allocate(0));
    } else await("Mic ready", 25000);
    int seam = book.lineAt(book.pageFirst[4]);
    int start = matched ? book.lineAt(lockedWord()) : book.lineAt(book.pageFirst[3]);
    runTestOnUiThread(
        () -> {
          assertTrue(start + 2 < seam);
          for (int line = start; line < seam; line++) swipeLine(true);
          swipeLine(false);
          swipeLine(false);
        });
    // The first line of page 4 is now row four, outside both the old lock and opening page.
    SystemClock.sleep(700);
    assertEquals(-1, lockedWord());
    assertFollowingRows(book, book.lines.get(seam - 2).firstWord());
    short[] joined = read(new File(activity.getFilesDir(), "qa-2-17-4-from-2-16-3.pcm"));
    int skip = read(new File(activity.getFilesDir(), "page-end-002016.pcm")).length;
    audio.set(ShortBuffer.wrap(joined, skip, joined.length - skip));
    await("page 4, Following  ·  2:17", 18000);
    assertEquals(seam, book.lineAt(lockedWord()));
  }

  public void testSwipeClearsOldMatchWithoutClaimingAWord() throws Throwable {
    Mushaf book = new Mushaf(activity.getAssets());
    int seam = book.lineAt(book.pageFirst[4]);
    int word = book.lines.get(seam - 1).firstWord();
    play(new short[0]);
    await("Mic ready", 25000);
    runTestOnUiThread(
        () -> {
          activity.followAt(word);
          if (scrollAnimation() != null) scrollAnimation().end();
        });
    checkGlide(true, 1);
    assertEquals(-1, lockedWord());
    assertFalse(label().contains("Following"));
    assertFollowingRows(book, book.pageFirst[4]);
    runTestOnUiThread(
        () -> {
          activity.followAt(book.words.size() - 1);
          scrollAnimation().end();
          swipeLine(true);
          assertNull(scrollAnimation());
        });
    assertFollowingRows(book, book.words.size() - 1);
  }

  public void testReturnSwipeDropsQueuedWordAndBufferedSpeech() throws Throwable {
    selectSurah(112);
    ShortBuffer opening =
        ShortBuffer.wrap(read(new File(activity.getFilesDir(), "qa-112-1-604.pcm")), 0, 15200);
    CountDownLatch buffered = new CountDownLatch(1), resume = new CountDownLatch(1);
    try {
      getInstrumentation()
          .runOnMainSync(
              () ->
                  activity.startListening(
                      block -> {
                        if (opening.hasRemaining()) {
                          opening.get(block);
                          return block.length;
                        }
                        // Pause before the first decode. Send only silence after the swipes.
                        buffered.countDown();
                        try {
                          resume.await();
                        } catch (InterruptedException e) {
                          Thread.currentThread().interrupt();
                          return -1;
                        }
                        SystemClock.sleep(50);
                        Arrays.fill(block, (short) 0);
                        return block.length;
                      }));
      assertTrue(buffered.await(10, java.util.concurrent.TimeUnit.SECONDS));
      await("Mic ready", 25000);
      var field = ReaderActivity.class.getDeclaredField("reciter");
      field.setAccessible(true);
      Reciter session = (Reciter) field.get(activity);
      var publish = Reciter.class.getDeclaredMethod("displayWord", int.class);
      publish.setAccessible(true);
      runTestOnUiThread(
          () -> {
            try {
              // Queue a completed result behind this gesture on the main looper.
              publish.invoke(session, 0);
            } catch (ReflectiveOperationException e) {
              throw new AssertionError(e);
            }
            swipeLine(true);
            swipeLine(false);
          });
      resume.countDown();
      await("Mic quiet", 10000);
      assertSame(session, field.get(activity));
      assertEquals(-1, lockedWord());
      assertTrue(label(), label().contains("page 604,"));
    } finally {
      resume.countDown();
    }
  }

  public void testMicPreviewsNextPassageAsItEntersRowFour() throws Throwable {
    Mushaf book = new Mushaf(activity.getAssets());
    ReadingRows rows = new ReadingRows(book, activity.getAssets());
    int top = 220 + activity.getSharedPreferences("reader", 0).getInt("height", 0) * 17;
    selectSurah(1);
    play(new short[0]);
    for (int opening : new int[] {book.pageFirst[4], book.firstWord[3], book.firstWord[114]}) {
      int line = book.lineAt(opening);
      int matched = book.lines.get(line - 2).firstWord();
      runTestOnUiThread(() -> {
        activity.followAt(book.lines.get(line - 3).firstWord());
        scrollAnimation().end();
        activity.followAt(matched);
        ValueAnimator preview = scrollAnimation();
        assertTrue("Fast as soon as the break enters the bottom", preview.getDuration() < 100);
        preview.end();
      });
      assertEquals("Preview must not advance recitation", matched, lockedWord());
      Bitmap frame = hudFrame();
      int row = rows.rowAtLine(line);
      assertPrintedRow(frame, top + 144, rows.get(row), "First verse in row four");
      assertPrintedRow(frame, top + 96, rows.get(row - 1), "Printed line or surah heading");
      int last = book.lines.get(line - 1).firstWord();
      runTestOnUiThread(() -> {
        activity.followAt(last);
        if (scrollAnimation() != null) {
          assertEquals("Normal speed once text appears", 230L, scrollAnimation().getDuration());
          scrollAnimation().end();
        }
      });
      assertFollowingRows(book, last);
    }
  }

  public void testMatchedLinesScrollContinuouslyAcrossPageBreak() throws Throwable {
    Mushaf book = new Mushaf(activity.getAssets());
    int seam = book.lineAt(book.pageFirst[4]);
    int start = book.lines.get(seam - 1).firstWord();
    int twoAhead = book.lines.get(seam + 1).firstWord();
    int top = 220 + activity.getSharedPreferences("reader", 0).getInt("height", 0) * 17;
    selectSurah(1); // A restored bookmark could already be on the target line.
    play(new short[0]);
    runTestOnUiThread(
        () -> {
          Bitmap manual = drawHudFrame();
          activity.followAt(start);
          ValueAnimator first = scrollAnimation();
          first.setCurrentFraction(0);
          assertSameStrip(manual, top, drawHudFrame(), top, 192);
          first.end();

          Bitmap before = drawHudFrame();
          activity.followAt(twoAhead);
          ValueAnimator move = scrollAnimation();
          assertNotNull(move);
          move.setCurrentFraction(.5f);
          Bitmap middle = drawHudFrame();
          // Half of a two-line scroll moves the same printed ink up exactly one row.
          assertSameStrip(before, top + 48, middle, top, 144);
          activity.followAt(twoAhead + 1);
          assertSame(move, scrollAnimation());
          activity.followAt(book.lines.get(seam + 2).firstWord());
          ValueAnimator retargeted = scrollAnimation();
          assertNotSame(move, retargeted);
          retargeted.setCurrentFraction(0);
          assertSameStrip(middle, top, drawHudFrame(), top, 192);
          retargeted.end();
        });
    assertFollowingRows(book, book.lines.get(seam + 2).firstWord());
  }

  private ValueAnimator scrollAnimation() {
    try {
      java.lang.reflect.Field field = ReaderActivity.class.getDeclaredField("followScroll");
      field.setAccessible(true);
      return (ValueAnimator) field.get(activity);
    } catch (ReflectiveOperationException e) {
      throw new AssertionError(e);
    }
  }

  private void assertSameStrip(Bitmap first, int y1, Bitmap second, int y2, int h) {
    int changed = 0, lit = 0, max = 0;
    for (int y = 0; y < h; y++)
      for (int x = 12; x < 458; x++) {
        int v = Color.green(first.getPixel(x, y1 + y)), w = Color.green(second.getPixel(x, y2 + y));
        if (v > 10 || w > 10) lit++;
        if (Math.abs(v - w) > 5) changed++;
        max = Math.max(max, Math.abs(v - w));
      }
    assertTrue(
        "Moving strip: " + changed + " changed, " + lit + " lit, max difference " + max,
        lit > 100 && changed < lit * .01);
  }

  public void testFourRowHudKeepsEmptyPixelsBlackWithFocus() throws Exception {
    Mushaf book = new Mushaf(activity.getAssets());
    play(new short[0]);
    int height = activity.getSharedPreferences("reader", 0).getInt("height", 0);
    for (boolean touch : new boolean[] {true, false}) {
      getInstrumentation().setInTouchMode(touch);
      getInstrumentation()
          .runOnMainSync(
              () -> {
                hud.requestFocus();
                activity.followAt(book.pageFirst[48] + 30);
              });
      SystemClock.sleep(400);
      assertTrue(hud.isFocused());
      assertEquals(touch, hud.isInTouchMode());
      int[] origin = new int[2];
      getInstrumentation().runOnMainSync(() -> hud.getLocationOnScreen(origin));
      float scale = Math.min(hud.getWidth() / 480f, hud.getHeight() / 640f);
      float x = origin[0] + (hud.getWidth() - 480 * scale) / 2;
      float y = origin[1] + (hud.getHeight() - 640 * scale) / 2 + height * 17 * scale;
      Bitmap screen = getInstrumentation().getUiAutomation().takeScreenshot();
      for (int[] point : new int[][] {{5, 270}, {235, 215}}) {
        assertEquals(
            Color.BLACK,
            screen.getPixel(Math.round(x + scale * point[0]), Math.round(y + scale * point[1])));
      }
      screen.recycle();
    }
    getInstrumentation().runOnMainSync(() -> hud.performClick());
    await("Tap for mic", 1500);
  }

  private int lockedWord() throws Exception {
    java.lang.reflect.Field lock = ReaderActivity.class.getDeclaredField("lock");
    lock.setAccessible(true);
    return lock.getInt(activity);
  }

  private void assertFollowingRows(Mushaf book, int position) throws Exception {
    Bitmap frame = hudFrame();
    int panelY = 220 + activity.getSharedPreferences("reader", 0).getInt("height", 0) * 17;
    ReadingRows layout = new ReadingRows(book, activity.getAssets());
    int current = layout.rowAtLine(book.lineAt(position));
    for (int row = 0; row < 4; row++) {
      int index = current - 1 + row;
      if (index < 0 || index >= layout.size()) {
        for (int y = panelY + row * 48; y < panelY + (row + 1) * 48; y += 2)
          for (int x = 12; x < 458; x += 2) assertEquals(Color.BLACK, frame.getPixel(x, y));
        continue;
      }
      assertPrintedRow(
          frame, panelY + row * 48, layout.get(index), "Printed text in row " + (row + 1));
    }
  }

  private void assertPrintedRow(
      Bitmap frame, int rowY, ReadingRows.Row row, String description) throws Exception {
    Bitmap page;
    try (InputStream in =
        activity
            .getAssets()
            .open(String.format(java.util.Locale.ROOT, "pages/%03d.webp", row.page()))) {
      page = BitmapFactory.decodeStream(in);
    }
    float h = row.height();
    float scale = Math.min(446f / page.getWidth(), 48f / h);
    float left = 235 - page.getWidth() * scale / 2;
    float top = rowY + (48 - h * scale) / 2;
    int ink = 0, matches = 0;
    // Short closing lines can have very few bright pixels, so sample every pixel.
    for (int y = (int) Math.ceil(top) + 1; y < top + h * scale - 1; y++) {
      int sourceY = row.topPx() + (int) ((y + .5f - top) / scale);
      if (row.gapTopPx() > 0 && sourceY >= row.gapTopPx())
        sourceY += row.gapBottomPx() - row.gapTopPx();
      for (int x = (int) Math.ceil(left) + 1; x < left + page.getWidth() * scale - 1; x++) {
        if (Color.green(page.getPixel((int) ((x + .5f - left) / scale), sourceY)) > 200) {
          ink++;
          if (Color.green(frame.getPixel(x, y)) > 70) matches++;
        }
      }
    }
    page.recycle();
    assertTrue(
        description + " on page " + row.page() + " (" + matches + "/" + ink + ")",
        ink > 35 && matches > ink * .80);
  }

  private Bitmap hudFrame() {
    AtomicReference<Bitmap> result = new AtomicReference<>();
    getInstrumentation().runOnMainSync(() -> result.set(drawHudFrame()));
    return result.get();
  }

  private Bitmap drawHudFrame() {
    Bitmap frame = Bitmap.createBitmap(480, 640, Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(frame);
    float scale = Math.min(hud.getWidth() / 480f, hud.getHeight() / 640f);
    canvas.scale(1 / scale, 1 / scale);
    canvas.translate(-(hud.getWidth() - 480 * scale) / 2, -(hud.getHeight() - 640 * scale) / 2);
    hud.draw(canvas);
    return frame;
  }

  public void testFollowingUsesThePlainPrintedPage() throws Exception {
    play(read(new File(activity.getFilesDir(), "qa-112-1-604.pcm")));
    await("page 604, Juz 30, Following  ·  112:1", 20000);
    SystemClock.sleep(2200); // Let the final phrase finish decoding.
    Bitmap following = hudFrame();
    getInstrumentation().runOnMainSync(() -> hud.performClick());
    Bitmap plain = hudFrame();
    int height = activity.getSharedPreferences("reader", 0).getInt("height", 0);
    int top = 220 + height * 17;
    // Al-Ikhlas has only two printed lines. The mic preview brings Al-Falaq
    // into row four, then manual reading centers the matched line again.
    Mushaf book = new Mushaf(activity.getAssets());
    ReadingRows rows = new ReadingRows(book, activity.getAssets());
    int opening = rows.rowAtLine(book.lineAt(book.firstWord[113]));
    assertPrintedRow(following, top + 144, rows.get(opening), "Al-Falaq during Al-Ikhlas");
    assertPrintedRow(plain, top, rows.get(opening - 4), "Al-Ikhlas heading after stopping");
    assertSameStrip(following, top, plain, top + 48, 144);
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
