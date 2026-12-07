package dev.rokid.quran;

import android.app.Instrumentation;
import android.content.Intent;
import android.media.AudioManager;
import android.os.SystemClock;
import android.test.InstrumentationTestCase;
import android.view.View;
import android.view.ViewGroup;
import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

public final class RecognizerStartupTest extends InstrumentationTestCase {
  private final CountDownLatch releaseWorker = new CountDownLatch(1);
  private ExecutorService worker;
  private AudioManager audio;
  private ReaderActivity reader;
  private View hud;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    Instrumentation test = getInstrumentation();
    audio = test.getTargetContext().getSystemService(AudioManager.class);
    // Hold the model worker to make the loading state independent of emulator speed.
    Field field = Reciter.class.getDeclaredField("worker");
    field.setAccessible(true);
    worker = (ExecutorService) field.get(null);
    worker.execute(
        () -> {
          try {
            releaseWorker.await(30, TimeUnit.SECONDS);
          } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
          }
        });
    reader =
        (ReaderActivity)
            test.startActivitySync(
                new Intent(test.getTargetContext(), ReaderActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    hud = ((ViewGroup) reader.findViewById(android.R.id.content)).getChildAt(0);
    awaitLabel("Tap for mic");
  }

  @Override
  protected void tearDown() throws Exception {
    try {
      getInstrumentation().runOnMainSync(reader::finish);
      getInstrumentation().waitForIdleSync();
      releaseWorker.countDown();
      worker.submit(() -> {}).get(30, TimeUnit.SECONDS);
    } finally {
      releaseWorker.countDown();
      super.tearDown();
    }
  }

  public void testEarlyTapStartsMicrophoneOnlyWhenRecognizerIsReady() {
    getInstrumentation().runOnMainSync(hud::performClick);
    awaitLabel("Loading recitation recognizer");
    assertTrue(audio.getActiveRecordingConfigurations().isEmpty());

    releaseWorker.countDown();
    awaitLabel("Mic ready");
    assertFalse(audio.getActiveRecordingConfigurations().isEmpty());
  }

  public void testOpeningQuranReusesPreparationAndLeavingCancelsEarlyTap() throws Exception {
    Instrumentation test = getInstrumentation();
    test.runOnMainSync(hud::performClick);
    awaitLabel("Loading recitation recognizer");
    test.runOnMainSync(reader::onBackPressed);
    awaitLabel("Menu, Open Quran");

    releaseWorker.countDown();
    worker.submit(() -> {}).get(30, TimeUnit.SECONDS);
    assertTrue(audio.getActiveRecordingConfigurations().isEmpty());

    test.runOnMainSync(
        () -> {
          hud.performClick(); // Open Quran
          assertTrue(String.valueOf(hud.getContentDescription()).contains("Swipe to read"));
          hud.performClick();
          assertTrue(String.valueOf(hud.getContentDescription()).contains("Opening microphone"));
        });
    awaitLabel("Mic ready");
    assertFalse(audio.getActiveRecordingConfigurations().isEmpty());
  }

  public void testOpeningReaderPreparesRecognizerWithoutMicrophoneTap() throws Exception {
    releaseWorker.countDown();
    worker.submit(() -> {}).get(30, TimeUnit.SECONDS);
    getInstrumentation().runOnMainSync(() -> {
      assertTrue(audio.getActiveRecordingConfigurations().isEmpty());
      hud.performClick();
      assertTrue(String.valueOf(hud.getContentDescription()).contains("Opening microphone"));
    });
  }

  private void awaitLabel(String expected) {
    long deadline = SystemClock.uptimeMillis() + 10000;
    String[] label = {""};
    do {
      getInstrumentation().runOnMainSync(() -> label[0] = String.valueOf(hud.getContentDescription()));
      if (label[0].contains(expected)) return;
      SystemClock.sleep(30);
    } while (SystemClock.uptimeMillis() < deadline);
    fail("Expected " + expected + ", saw " + label[0]);
  }
}
