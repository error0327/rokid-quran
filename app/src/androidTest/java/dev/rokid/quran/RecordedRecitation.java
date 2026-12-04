package dev.rokid.quran;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.test.InstrumentationTestCase;
import android.view.ViewGroup;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Send recorded 16 kHz mono PCM through the same rolling buffer and recognizer as the microphone.
 */
public final class RecordedRecitation extends InstrumentationTestCase {
  public void testRecordingFindsPrintedPage() throws Exception {
    Context app = getInstrumentation().getTargetContext();
    File[] inputs =
        app.getFilesDir()
            .listFiles(
                (dir, name) ->
                    name.matches("qa-[0-9]+-[0-9]+-[0-9]+(-from-[0-9]+-[0-9]+-[0-9]+)?[.]pcm"));
    assertTrue(
        "Stage an audio fixture as files/qa-SURAH-AYAH-PAGE.pcm",
        inputs != null && inputs.length > 0);
    for (File file : inputs) checkAudio(app, file);
  }

  private void checkAudio(Context app, File file) throws Exception {
    String[] ref = file.getName().replace(".pcm", "").split("-");
    ShortBuffer samples =
        ByteBuffer.wrap(Files.readAllBytes(file.toPath()))
            .order(ByteOrder.LITTLE_ENDIAN)
            .asShortBuffer();
    Intent intent =
        new Intent(app, ReaderActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
    ReaderActivity activity = (ReaderActivity) getInstrumentation().startActivitySync(intent);
    ViewGroup root = activity.findViewById(android.R.id.content);
    AtomicReference<String> state = new AtomicReference<>("");
    for (int i = 0; i < 100; i++) {
      getInstrumentation()
          .runOnMainSync(
              () -> state.set(String.valueOf(root.getChildAt(0).getContentDescription())));
      if (state.get().contains("page ")) break;
      SystemClock.sleep(100);
    }
    CountDownLatch found = new CountDownLatch(1);
    String expected = "Following  ·  " + ref[1] + ":" + ref[2];
    Reciter stream =
        new Reciter(
            app,
            new Reciter.Listener() {
              boolean sawStart = ref.length == 4;

              public void status(String message) {}

              public void error(String message) {
                state.set(message);
                found.countDown();
              }

              public void heard(String transcript) {
                getInstrumentation()
                    .runOnMainSync(
                        () -> {
                          activity.followAt(activity.matchTranscript(transcript));
                          state.set(String.valueOf(root.getChildAt(0).getContentDescription()));
                          android.util.Log.i(
                              "QuranFixture",
                              file.getName() + " transcript " + transcript + " -> " + state.get());
                          if (!sawStart
                              && state.get().endsWith("Following  ·  " + ref[5] + ":" + ref[6])
                              && state.get().contains("page " + ref[7] + ",")) sawStart = true;
                          if (sawStart
                              && state.get().endsWith(expected)
                              && state.get().contains("page " + ref[3] + ",")) found.countDown();
                        });
              }
            });
    try {
      stream.start(
          block -> {
            SystemClock.sleep(50);
            int n = Math.min(samples.remaining(), block.length);
            samples.get(block, 0, n);
            Arrays.fill(block, n, block.length, (short) 0);
            return block.length;
          });
      boolean matched = found.await(45, TimeUnit.SECONDS);
      assertTrue(file.getName() + " -> " + state.get(), matched);
      assertTrue(state.get(), state.get().endsWith(expected));
    } finally {
      stream.stop();
      getInstrumentation().runOnMainSync(activity::finish);
    }
  }
}
