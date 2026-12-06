package dev.rokid.quran;

import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.test.InstrumentationTestCase;
import android.test.InstrumentationTestRunner;
import android.view.View;
import android.view.ViewGroup;
import java.lang.reflect.Field;

/** Observe the real microphone and reader while the emulator plays a clocked audio fixture. */
public final class MicrophoneProbe extends InstrumentationTestCase {
  private ReaderActivity reader;
  private View hud;

  public void testClockedPlayback() throws Exception {
    Bundle arguments = ((InstrumentationTestRunner) getInstrumentation()).getArguments();
    if (!arguments.containsKey("durationMs")) return;
    long duration = Long.parseLong(arguments.getString("durationMs"));
    assertTrue(duration > 0 && duration <= 600_000);
    try {
      reader =
          (ReaderActivity)
              getInstrumentation()
                  .startActivitySync(
                      new Intent(getInstrumentation().getTargetContext(), ReaderActivity.class)
                          .addFlags(
                              Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
      hud = ((ViewGroup) reader.findViewById(android.R.id.content)).getChildAt(0);
      // Read the accepted word alongside the rendered label without adding production telemetry.
      Field lock = ReaderActivity.class.getDeclaredField("lock");
      lock.setAccessible(true);
      Field page = ReaderActivity.class.getDeclaredField("page");
      Field offset = ReaderActivity.class.getDeclaredField("offset");
      page.setAccessible(true);
      offset.setAccessible(true);
      float previousTop = -1;
      int previousPage = -1;
      String last = "";
      boolean tapped = false;
      long ready = 0, started = SystemClock.elapsedRealtime();
      while (true) {
        int[] position = {-1};
        int[] displayed = {-1};
        float[] top = {0};
        String[] label = {""};
        getInstrumentation()
            .runOnMainSync(
                () -> {
                  label[0] = String.valueOf(hud.getContentDescription());
                  try {
                    position[0] = lock.getInt(reader);
                    displayed[0] = page.getInt(reader);
                    top[0] = offset.getFloat(reader);
                  } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                  }
                });
        long now = SystemClock.elapsedRealtime();
        if (!tapped && label[0].contains("Tap for mic")) {
          getInstrumentation().runOnMainSync(hud::performClick);
          tapped = true;
        }
        // Live input can have buffered speech by the time the models load. In that case
        // the ready label is immediately replaced by the first matching status.
        if (ready == 0
            && (label[0].contains("Mic ready")
                || label[0].contains("finding ayah")
                || label[0].contains("No clear match"))) {
          ready = now;
        }
        String state = position[0] + "|" + label[0];
        long time = ready == 0 ? -1 : now - ready;
        if (displayed[0] != previousPage || Math.abs(top[0] - previousTop) >= .01f) {
          Bundle viewport = new Bundle();
          viewport.putString("viewport", time + "|" + displayed[0] + "|" + top[0]);
          getInstrumentation().sendStatus(1, viewport);
          previousPage = displayed[0];
          previousTop = top[0];
        }
        if (!last.equals(state)) {
          Bundle frame = new Bundle();
          frame.putString("frame", time + "|" + state);
          getInstrumentation().sendStatus(1, frame);
          last = state;
        }
        if (ready != 0 && now - ready >= duration) break;
        if (ready == 0 && now - started > 20000)
          throw new IllegalStateException("Microphone did not become ready: " + last);
        SystemClock.sleep(50);
      }
    } finally {
      if (reader != null) getInstrumentation().runOnMainSync(reader::finish);
    }
  }
}
