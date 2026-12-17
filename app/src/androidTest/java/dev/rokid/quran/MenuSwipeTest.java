package dev.rokid.quran;

import android.app.Instrumentation;
import android.content.Intent;
import android.os.SystemClock;
import android.test.InstrumentationTestCase;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

public final class MenuSwipeTest extends InstrumentationTestCase {
  private ReaderActivity reader;
  private View hud;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    Instrumentation test = getInstrumentation();
    Intent launch =
        new Intent(test.getTargetContext(), ReaderActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
    reader = (ReaderActivity) test.startActivitySync(launch);
    hud = ((ViewGroup) reader.findViewById(android.R.id.content)).getChildAt(0);
    long deadline = SystemClock.uptimeMillis() + 10000;
    while (SystemClock.uptimeMillis() < deadline) {
      boolean[] ready = {false};
      test.runOnMainSync(() -> ready[0] = label().contains("Tap for mic"));
      if (ready[0]) break;
      SystemClock.sleep(50);
    }
  }

  @Override
  protected void tearDown() throws Exception {
    try {
      if (reader != null) getInstrumentation().runOnMainSync(reader::finish);
    } finally {
      super.tearDown();
    }
  }

  public void testClassicMenuSelectionAtBothDisplayLimits() throws Throwable {
    var height = readerField("height");
    var arabic = readerField("arabic");
    var setLanguage = readerMethod("setLanguage", boolean.class);
    runTestOnUiThread(() -> {
      reader.onBackPressed();
      tabs(1);
      try {
        int savedHeight = height.getInt(reader);
        boolean savedArabic = arabic.getBoolean(reader);
        try {
          for (boolean rtl : new boolean[] {false, true}) {
            setLanguage.invoke(reader, rtl);
            for (int position : new int[] {-5, 5}) {
              height.setInt(reader, position);
              var frame = captureHud();
              try {
                float scale = Math.min(frame.getWidth() / 480f, frame.getHeight() / 640f);
                int top = Math.round((frame.getHeight() - 640 * scale) / 2 + position * 17 * scale);
                int left = Math.round((frame.getWidth() - 480 * scale) / 2);
                assertTrue("Heading", litRows(frame, top, scale, 140, 180));
                assertTrue("Footer", litRows(frame, top, scale, 465, 505));
                int y = top + Math.round(318 * scale);
                for (int x : new int[] {68, 412})
                  assertTrue("Selected row ornament",
                      android.graphics.Color.green(frame.getPixel(left + Math.round(x * scale), y))
                          > 100);
                for (int x : new int[] {12, 106, 374, 468})
                  assertEquals(android.graphics.Color.BLACK,
                      frame.getPixel(left + Math.round(x * scale), y));
              } finally {
                frame.recycle();
              }
            }
          }
        } finally {
          height.setInt(reader, savedHeight);
          setLanguage.invoke(reader, savedArabic);
        }
      } catch (ReflectiveOperationException e) {
        throw new AssertionError(e);
      }
    });
  }

  public void testOneMovementPerSwipeAcrossMenus() throws Throwable {
    runTestOnUiThread(
        () -> {
          long t = SystemClock.uptimeMillis();
          // Two axes and a held-key repeat can describe one temple swipe.
          key(t, KeyEvent.KEYCODE_DPAD_RIGHT, 0);
          key(t + 15, KeyEvent.KEYCODE_DPAD_DOWN, 0);
          key(t + 35, KeyEvent.KEYCODE_DPAD_RIGHT, 1);
          assertEquals("Menu, Open Quran", label());
          key(t + 300, KeyEvent.KEYCODE_DPAD_RIGHT, 0);
          key(t + 320, KeyEvent.KEYCODE_DPAD_DOWN, 0);
          assertEquals("Menu, Surahs", label());
          key(t + 340, KeyEvent.KEYCODE_ENTER, 0);
          int first = surah();
          touch(t + 345, t + 345, MotionEvent.ACTION_DOWN, 350);
          touch(t + 345, t + 349, MotionEvent.ACTION_MOVE, 80);
          touch(t + 345, t + 350, MotionEvent.ACTION_CANCEL, 80);
          assertEquals(first, surah());
          // Two complete, closely spaced finger contacts must each count.
          swipe(t + 360, 45, true);
          assertEquals(first % 114 + 1, surah());
          swipe(t + 420, 45, true);
          assertEquals((first + 1) % 114 + 1, surah());
          // A trailing key from the second contact must not move again.
          key(t + 475, KeyEvent.KEYCODE_DPAD_RIGHT, 0);
          assertEquals((first + 1) % 114 + 1, surah());
          swipe(t + 700, 650, false);
          assertEquals(first % 114 + 1, surah());
          reader.onBackPressed();
          swipe(t + 1400, 40, false);
          assertEquals("Menu, Bookmarks", label());
          swipe(t + 1500, 40, false);
          assertEquals("Menu, Full printed page", label());
          swipe(t + 1550, 40, false);
          assertEquals("Menu, Settings", label());
          key(t + 1590, KeyEvent.KEYCODE_ENTER, 0);
          assertTrue(label(), label().startsWith("Display,"));
          hud.performClick();
          assertTrue(label(), label().startsWith("Move up,"));
          swipe(t + 1600, 450, true);
          assertTrue(label(), label().startsWith("Center display,"));
          key(t + 2400, KeyEvent.KEYCODE_DPAD_LEFT, 0);
          key(t + 2415, KeyEvent.KEYCODE_DPAD_UP, 0);
          assertTrue(label(), label().startsWith("Move up,"));
          reader.onBackPressed();
          assertTrue(label(), label().startsWith("Display,"));
          reader.onBackPressed();
          key(t + 2800, KeyEvent.KEYCODE_DPAD_RIGHT, 0);
          touch(t + 2900, t + 2900, MotionEvent.ACTION_DOWN, 230);
          touch(t + 2900, t + 2920, MotionEvent.ACTION_UP, 230);
          assertEquals("Menu, Surahs", label());
          touch(t + 3020, t + 3020, MotionEvent.ACTION_DOWN, 230);
          touch(t + 3020, t + 3040, MotionEvent.ACTION_UP, 230);
          assertTrue("Double-tapping the main menu must exit the reader", reader.isFinishing());
        });
  }

  public void testBookmarkSaveRenameUpdateOpenAndDelete() throws Throwable {
    runTestOnUiThread(() -> {
      reader.onBackPressed();
      tabs(5);
      assertEquals("Menu, Bookmarks", label());
      hud.performClick();
      assertEquals("Bookmark 1 · Empty", label());
      tabs(4);
      assertEquals("Bookmark 5 · Empty", label());
      hud.performClick();
      assertTrue(label(), label().startsWith("Bookmark 5 · Page "));
      hud.performClick();
      tabs(2);
      assertEquals("Rename bookmark", label());
      hud.performClick();
      hud.performClick();
      hud.performClick();
      tabs(6);
      hud.performClick();
      reader.onBackPressed();
      assertTrue(label(), label().startsWith("a · Page "));
      reader.onBackPressed();
      tabs(-1);
      assertEquals("Menu, Full printed page", label());
      hud.performClick();
      key(SystemClock.uptimeMillis(), KeyEvent.KEYCODE_DPAD_RIGHT, 0);
      reader.onBackPressed();
      tabs(5);
      hud.performClick();
      tabs(4);
      hud.performClick();
      tabs(1);
      assertEquals("Update to current place", label());
      hud.performClick();
      String updated = label();
      assertTrue(updated, updated.startsWith("a · Page "));
      hud.performClick();
      hud.performClick();
      assertTrue(label(), label().contains("page " + updated.substring(updated.lastIndexOf(' ') + 1)));
      reader.onBackPressed();
      tabs(5);
      hud.performClick();
      tabs(4);
      hud.performClick();
      tabs(3);
      hud.performClick();
      assertEquals("Cancel", label());
      tabs(1);
      hud.performClick();
      assertEquals("Bookmark 5 · Empty", label());
    });
  }

  public void testReaderLabelsJuzAcrossPagesInEnglishAndArabic() throws Throwable {
    var page = readerField("page");
    var offset = readerField("offset");
    var mode = readerField("mode");
    var arabic = readerField("arabic");
    var refresh = readerMethod("refresh");
    var setLanguage = readerMethod("setLanguage", boolean.class);
    runTestOnUiThread(() -> {
      try {
        int originalPage = page.getInt(reader);
        float originalOffset = offset.getFloat(reader);
        Object originalMode = mode.get(reader);
        boolean originalArabic = arabic.getBoolean(reader);
        try {
          setLanguage.invoke(reader, false);
          page.setInt(reader, 21);
          mode.set(reader, ReaderActivity.Mode.OVERVIEW);
          refresh.invoke(reader);
          assertTrue(label(), label().contains("page 21, Juz 1"));
          key(SystemClock.uptimeMillis(), KeyEvent.KEYCODE_DPAD_RIGHT, 0);
          assertTrue(label(), label().contains("page 22, Juz 2"));

          mode.set(reader, ReaderActivity.Mode.MANUAL);
          setLanguage.invoke(reader, true);
          refresh.invoke(reader);
          assertTrue(label(), label().contains("الصفحة ٢٢، الجزء ٢"));

          page.setInt(reader, 62);
          refresh.invoke(reader);
          assertTrue(label(), label().contains("الصفحة ٦٢، الجزآن ٣ و٤"));
          page.setInt(reader, 604);
          refresh.invoke(reader);
          assertTrue(label(), label().contains("الصفحة ٦٠٤، الجزء ٣٠"));
        } finally {
          page.setInt(reader, originalPage);
          offset.setFloat(reader, originalOffset);
          mode.set(reader, originalMode);
          setLanguage.invoke(reader, originalArabic);
          refresh.invoke(reader);
        }
      } catch (ReflectiveOperationException e) {
        throw new AssertionError(e);
      }
    });
  }

  private void openTranslationSetting() {
    reader.onBackPressed();
    tabs(3);
    assertEquals("Menu, Settings", label());
    hud.performClick();
    tabs(-1);
  }

  public void testOfflineTranslationInSilentAndRecitationModes() throws Throwable {
    var drawnAyah = hud.getClass().getDeclaredField("translationAyah");
    drawnAyah.setAccessible(true);
    var translation = hud.getClass().getDeclaredField("translationLayout");
    translation.setAccessible(true);
    var mode = ReaderActivity.class.getDeclaredField("mode");
    mode.setAccessible(true);
    Mushaf book = new Mushaf(reader.getAssets());
    runTestOnUiThread(() -> {
      openTranslationSetting();
      assertEquals("English translation, Off", label());
      hud.performClick();
      assertEquals("English translation, On", label());
      assertTrue(reader.getSharedPreferences("reader", 0).getBoolean("englishTranslation", false));
      reader.onBackPressed();
      tabs(2);
      hud.performClick();
      assertTrue(label(), label().contains("Auto-scroll"));
      hud.performClick();
      assertTrue(label(), label().contains("Paused"));
      drawHud();
      try {
        assertTrue(drawnAyah.getInt(hud) > 0);
        mode.set(reader, ReaderActivity.Mode.LISTEN);
        reader.followAt(book.firstWord[112]);
        drawHud();
        assertEquals(112001, drawnAyah.getInt(hud));
        assertTrue(((android.text.StaticLayout) translation.get(hud)).getText().toString()
            .startsWith("112:1  Say: He is Allah"));
        reader.followAt(book.firstWord[114]);
        drawHud();
        assertEquals(114001, drawnAyah.getInt(hud));
      } catch (IllegalAccessException e) {
        throw new AssertionError(e);
      }
      openTranslationSetting();
      assertEquals("English translation, On", label());
      hud.performClick();
      assertEquals("English translation, Off", label());
      assertFalse(reader.getSharedPreferences("reader", 0).getBoolean("englishTranslation", true));
    });
  }

  public void testTranslationAddsOneBlankRowBelowUnchangedReader() throws Throwable {
    var mode = readerField("mode");
    var height = readerField("height");
    var translation = readerField("showTranslation");
    runTestOnUiThread(() -> {
      try {
        mode.set(reader, ReaderActivity.Mode.PAUSED);
        height.setInt(reader, 0);
        translation.setBoolean(reader, false);
        var without = captureHud();
        translation.setBoolean(reader, true);
        var with = captureHud();
        try {
          float scale = Math.min(with.getWidth() / 480f, with.getHeight() / 640f);
          int top = Math.round((with.getHeight() - 640 * scale) / 2);
          for (int y = top; y < top + 467 * scale; y++) {
            for (int x = 0; x < with.getWidth(); x++) {
              if (without.getPixel(x, y) != with.getPixel(x, y))
                fail("Translation moved the Arabic reader or controls at row " + y);
            }
          }
          assertFalse("Leave one blank row below the status", litRows(with, top, scale, 463, 484));
          assertTrue("Translation should start below that row", litRows(with, top, scale, 486, 522));
        } finally {
          without.recycle();
          with.recycle();
        }
      } catch (IllegalAccessException e) {
        throw new AssertionError(e);
      }
    });
  }

  public void testSilentScrollAcceleratesAtBottomOfWindow() throws Throwable {
    var book = new Mushaf(reader.getAssets());
    var mode = readerField("mode");
    var speed = readerField("speed");
    var page = readerField("page");
    var offset = readerField("offset");
    var lastFrame = readerField("lastFrame");
    var foreground = readerField("foreground");
    var refresh = readerMethod("refresh");
    var tick = readerMethod("tick", long.class);
    runTestOnUiThread(() -> {
      try {
        foreground.setBoolean(reader, true);
        speed.setInt(reader, 1);
        mode.set(reader, ReaderActivity.Mode.SILENT);
        page.setInt(reader, 3);
        refresh.invoke(reader);
        int nextLine = book.lineAt(book.pageFirst[4]);
        int imageHeight = 893;
        float gapStart = book.lines.get(nextLine - 1).bottomPx() / (float) imageHeight - Mushaf.WINDOW;
        float gapEnd = book.scrollLimit(3) + book.lines.get(nextLine).topPx() / (float) imageHeight
            - book.top[4] - Mushaf.WINDOW;
        float step = .25f / (15 * 8);
        for (float start : new float[] {gapStart - .01f, gapStart + .001f, gapEnd + .001f,
            gapStart + Mushaf.WINDOW - .08f + .001f}) {
          offset.setFloat(reader, start);
          lastFrame.setLong(reader, 0);
          tick.invoke(reader, 250L);
          float advanced = offset.getFloat(reader) - start;
          if (start > gapStart && start < gapEnd)
            assertEquals("The gap should pass faster", step * 6, advanced, .0001f);
          else assertEquals("Reading pace", step, advanced, .0001f);
        }
        offset.setFloat(reader, gapEnd - .001f);
        lastFrame.setLong(reader, 0);
        tick.invoke(reader, 250L);
        assertTrue(offset.getFloat(reader) > gapEnd);
        assertTrue("Resume normal speed inside the incoming line", offset.getFloat(reader) < gapEnd + step);

        page.setInt(reader, 1);
        refresh.invoke(reader);
        offset.setFloat(reader, book.bottom[1]);
        lastFrame.setLong(reader, 0);
        tick.invoke(reader, 250L);
        assertEquals("New surah across pages", step * 6, offset.getFloat(reader) - book.bottom[1], .0001f);

        // The expanded preview already shows Al-Baqarah at this offset.
        var height = readerField("height");
        int originalHeight = height.getInt(reader);
        height.setInt(reader, 0);
        float visible = book.bottom[1] + .12f;
        offset.setFloat(reader, visible);
        lastFrame.setLong(reader, 0);
        tick.invoke(reader, 250L);
        height.setInt(reader, originalHeight);
        assertEquals("Decorated preview", step, offset.getFloat(reader) - visible, .0001f);

        page.setInt(reader, 604);
        refresh.invoke(reader);
        int nas = book.lineAt(book.firstWord[114]);
        float heading = book.lines.get(nas - 1).bottomPx() / (float) imageHeight - Mushaf.WINDOW;
        offset.setFloat(reader, heading - step / 2);
        lastFrame.setLong(reader, 0);
        tick.invoke(reader, 250L);
        assertEquals("Speed up mid-frame at the An-Nas heading",
            heading + 3 * step, offset.getFloat(reader), .0001f);
        float verse = book.lines.get(nas).topPx() / (float) imageHeight - Mushaf.WINDOW;
        offset.setFloat(reader, verse + .001f);
        lastFrame.setLong(reader, 0);
        tick.invoke(reader, 250L);
        assertEquals("Normal pace at An-Nas", verse + .001f + step, offset.getFloat(reader), .0001f);
        mode.set(reader, ReaderActivity.Mode.PAUSED);
      } catch (ReflectiveOperationException e) {
        throw new AssertionError(e);
      }
    });
  }

  private java.lang.reflect.Field readerField(String name) throws ReflectiveOperationException {
    var field = ReaderActivity.class.getDeclaredField(name);
    field.setAccessible(true);
    return field;
  }

  private java.lang.reflect.Method readerMethod(String name, Class<?>... parameters)
      throws ReflectiveOperationException {
    var method = ReaderActivity.class.getDeclaredMethod(name, parameters);
    method.setAccessible(true);
    return method;
  }

  private boolean litRows(android.graphics.Bitmap bitmap, int top, float scale, int start, int end) {
    for (int y = top + (int) (start * scale); y < top + (int) (end * scale); y++)
      for (int x = 0; x < bitmap.getWidth(); x++)
        if (android.graphics.Color.green(bitmap.getPixel(x, y)) > 35) return true;
    return false;
  }

  private void drawHud() {
    captureHud().recycle();
  }

  private android.graphics.Bitmap captureHud() {
    var frame = android.graphics.Bitmap.createBitmap(hud.getWidth(), hud.getHeight(),
        android.graphics.Bitmap.Config.ARGB_8888);
    hud.draw(new android.graphics.Canvas(frame));
    return frame;
  }

  private void tabs(int offset) {
    int code = offset < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_TAB;
    for (int i = 0; i < Math.abs(offset); i++)
      key(SystemClock.uptimeMillis() + i * 250, code, 0);
  }

  public void testOpenQuranSwipesDuringAndAfterMicrophone() throws Throwable {
    Mushaf book = new Mushaf(reader.getAssets());
    android.content.SharedPreferences saved = reader.getSharedPreferences("reader", 0);
    runTestOnUiThread(
        () -> {
          reader.onBackPressed();
          hud.performClick();
          assertTrue(label(), label().contains("Swipe to read"));
        });
    tapAndWait();
    runTestOnUiThread(
        () -> {
          int page = saved.getInt("page", 1);
          int direction = page == 604 ? -1 : 1;
          long t = SystemClock.uptimeMillis();
          for (int i = 0; i < 24 && saved.getInt("page", 1) == page; i++)
            swipe(t + i * 80, 40, direction > 0);
          assertEquals(page + direction, saved.getInt("page", 1));
          assertFalse(label(), label().contains("Tap for mic"));
          assertFalse(label(), label().startsWith("Menu"));
          if (direction > 0) swipe(t + 2000, 40, false);
          int last = book.lineAt(book.pageFirst[saved.getInt("page", 1) + 1]) - 1;
          assertEquals(last, saved.getInt("line", -1));
          swipe(t + 2080, 40, false);
          key(t + 2125, KeyEvent.KEYCODE_DPAD_UP, 0);
          assertEquals(last - 1, saved.getInt("line", -1));
          swipe(t + 2160, 40, true);
          assertEquals(last, saved.getInt("line", -1));
        });
    int beforeStop = saved.getInt("line", -1);
    tapAndWait();
    runTestOnUiThread(
        () -> {
          assertTrue(label(), label().contains("Swipe to read"));
          assertEquals(beforeStop, saved.getInt("line", -1));
          long t = SystemClock.uptimeMillis();
          swipe(t, 40, false);
          assertEquals(beforeStop - 1, saved.getInt("line", -1));
          swipe(t + 80, 40, true);
          assertEquals(beforeStop, saved.getInt("line", -1));
          fingerTap(t + 400);
          fingerTap(t + 500);
          assertEquals("Menu, Open Quran", label());
        });
  }

  public void testReaderDoubleTapOpensMenuWhileListening() throws Throwable {
    runTestOnUiThread(
        () -> {
          reader.onBackPressed();
          hud.performClick();
          assertTrue(label(), label().contains("Swipe to read"));
        });
    tapAndWait();
    runTestOnUiThread(
        () -> {
          String listening = label();
          assertFalse(listening, listening.contains("Tap for mic"));
          long t = SystemClock.uptimeMillis();
          fingerTap(t);
          assertEquals(listening, label());
          fingerTap(t + 100);
          assertEquals("Menu, Open Quran", label());
        });
  }

  public void testAppLanguageSelection() throws Throwable {
    runTestOnUiThread(
        () -> {
          reader.onBackPressed();
          long t = SystemClock.uptimeMillis();
          for (int i = 0; i < 3; i++) key(t, KeyEvent.KEYCODE_TAB, 0);
          hud.performClick();
          for (int i = 0; i < 2; i++) key(t, KeyEvent.KEYCODE_TAB, 0);
          assertEquals("App language, English", label());
          hud.performClick();
          swipe(t + 100, 45, false);
          assertEquals("App language, العربية", label());
          reader.onBackPressed();
          assertEquals("App language, English", label());
          hud.performClick();
          swipe(t + 200, 45, false);
          hud.performClick();
          assertEquals("لغة التطبيق، العربية", label());
          assertEquals("ar", reader.getSharedPreferences("reader", 0).getString("language", ""));
          hud.performClick();
          assertEquals("لغة التطبيق، العربية ✓", label());
          swipe(t + 300, 45, true);
          hud.performClick();
          assertEquals("App language, English", label());
          assertEquals("en", reader.getSharedPreferences("reader", 0).getString("language", ""));
        });
  }

  public void testAudioSourceAndSensitivityAreIndependent() throws Throwable {
    runTestOnUiThread(
        () -> {
          reader.onBackPressed();
          long t = SystemClock.uptimeMillis();
          for (int i = 0; i < 3; i++) key(t, KeyEvent.KEYCODE_TAB, 0);
          hud.performClick();
          assertEquals("Display, Height -5", label());
          hud.performClick();
          hud.performClick();
          assertEquals("Move up, Height -5", label());
          reader.onBackPressed();
          for (int i = 0; i < 3; i++) key(t, KeyEvent.KEYCODE_TAB, 0);
          assertEquals("Audio source, Personal reading", label());
          hud.performClick();
          key(t, KeyEvent.KEYCODE_TAB, 0);
          hud.performClick();
          assertEquals("Audio source, Open hall reading", label());
          key(t, KeyEvent.KEYCODE_TAB, 0);
          assertEquals("Microphone sensitivity, High", label());
          String[] levels = {"Super high", "Low", "Normal", "High"};
          int[] saved = {3, 0, 1, 2};
          for (int i = 0; i < levels.length; i++) {
            hud.performClick();
            key(t, KeyEvent.KEYCODE_TAB, 0);
            hud.performClick();
            assertEquals("Microphone sensitivity, " + levels[i], label());
            assertEquals(
                saved[i], reader.getSharedPreferences("reader", 0).getInt("micSensitivity", -1));
            assertTrue(reader.getSharedPreferences("reader", 0).getBoolean("openHall", false));
          }
          swipe(t + 100, 45, false);
          assertEquals("Audio source, Open hall reading", label());
          hud.performClick();
          key(t, KeyEvent.KEYCODE_TAB, 0);
          hud.performClick();
          assertEquals("Audio source, Personal reading", label());
        });
  }

  public void testSilentScrollGestures() throws Throwable {
    runTestOnUiThread(
        () -> {
          reader.onBackPressed();
          selectSilentScroll();
          long t = SystemClock.uptimeMillis();
          // Reach the minimum from any saved speed and check both end stops.
          for (int i = 0; i < 4; i++) swipe(t + 60 * i, 40, false);
          assertTrue(label(), label().contains("Auto-scroll  ·  Very slow"));
          swipe(t + 250, 40, true);
          key(t + 295, KeyEvent.KEYCODE_DPAD_DOWN, 0);
          assertTrue(label(), label().contains("Auto-scroll  ·  Slow"));
          swipe(t + 310, 40, true);
          assertTrue(label(), label().contains("Auto-scroll  ·  Medium"));
          swipe(t + 370, 40, true);
          swipe(t + 430, 40, true);
          assertTrue(label(), label().contains("Auto-scroll  ·  Fast"));
        });

    tapAndWait();
    runTestOnUiThread(
        () -> {
          assertTrue(label(), label().contains("Paused  ·  Fast"));
          swipe(SystemClock.uptimeMillis(), 40, false);
          assertTrue(label(), label().contains("Paused  ·  Medium"));
        });
    tapAndWait();
    runTestOnUiThread(
        () -> {
          assertTrue(label(), label().contains("Auto-scroll  ·  Medium"));
          doubleTapToMenu();
          selectSilentScroll();
        });
    tapAndWait();
    runTestOnUiThread(
        () -> {
          assertTrue(label(), label().contains("Paused  ·  Medium"));
          doubleTapToMenu();
        });
  }

  private void selectSilentScroll() {
    long t = SystemClock.uptimeMillis();
    key(t, KeyEvent.KEYCODE_TAB, 0);
    key(t + 5, KeyEvent.KEYCODE_TAB, 0);
    assertEquals("Menu, Silent auto-scroll", label());
    key(t + 10, KeyEvent.KEYCODE_ENTER, 0);
  }

  public void testSilentScrollContinuesPastLastLines() throws Throwable {
    Mushaf book = new Mushaf(reader.getAssets());
    runTestOnUiThread(
        () -> {
          reader.onBackPressed();
          long t = SystemClock.uptimeMillis();
          key(t, KeyEvent.KEYCODE_TAB, 0);
          hud.performClick();
          for (int steps = (115 - surah()) % 114; steps > 0; steps--)
            key(t, KeyEvent.KEYCODE_TAB, 0);
          assertEquals(1, surah());
          hud.performClick();
          // Start Silent at the last readable window of Al-Fatihah.
          for (int i = 1; i < book.lineAt(book.pageFirst[2]); i++) key(t, KeyEvent.KEYCODE_TAB, 0);
          assertTrue(label(), label().contains("page 1,"));
          reader.onBackPressed();
          selectSilentScroll();
          for (int i = 0; i < 3; i++) key(t, KeyEvent.KEYCODE_TAB, 0);
        });
    SystemClock.sleep(3500);
    tapAndWait();
    runTestOnUiThread(
        () -> {
          assertTrue(label(), label().contains("page 1, Juz 1, Paused"));
          float offset = reader.getSharedPreferences("reader", 0).getFloat("offset", 0);
          assertTrue("Next page must be in view", offset > book.bottom[1] + Mushaf.PAGE_GAP);
          assertTrue(
              "Closing lines must still be in view", offset < book.bottom[1] + Mushaf.WINDOW);
        });
    tapAndWait();
    long deadline = SystemClock.uptimeMillis() + 16000;
    do {
      boolean[] crossed = {false};
      runTestOnUiThread(() -> crossed[0] = label().contains("page 2, Juz 1, Auto-scroll"));
      if (crossed[0]) return;
      SystemClock.sleep(100);
    } while (SystemClock.uptimeMillis() < deadline);
    fail("Silent scrolling should continue onto page 2");
  }

  private void doubleTapToMenu() {
    long t = SystemClock.uptimeMillis();
    fingerTap(t);
    assertTrue(label(), label().contains("Paused"));
    fingerTap(t + 100);
    assertEquals("Menu, Open Quran", label());
    assertFalse(reader.isFinishing());
  }

  private void tapAndWait() throws Throwable {
    runTestOnUiThread(() -> fingerTap(SystemClock.uptimeMillis()));
    SystemClock.sleep(android.view.ViewConfiguration.getDoubleTapTimeout() + 100);
  }

  private void fingerTap(long time) {
    touch(time, time, MotionEvent.ACTION_DOWN, 230);
    touch(time, time + 20, MotionEvent.ACTION_UP, 230);
  }

  private String label() {
    return String.valueOf(hud.getContentDescription());
  }

  private int surah() {
    return Integer.parseInt(label().split(", ")[1]);
  }

  private void key(long time, int code, int repeats) {
    reader.dispatchKeyEvent(new KeyEvent(time, time, KeyEvent.ACTION_DOWN, code, repeats));
    reader.dispatchKeyEvent(new KeyEvent(time, time + 1, KeyEvent.ACTION_UP, code, 0));
  }

  private void swipe(long start, int duration, boolean forward) {
    int from = forward ? 350 : 80, to = forward ? 80 : 350;
    touch(start, start, MotionEvent.ACTION_DOWN, from);
    touch(start, start + duration / 3, MotionEvent.ACTION_MOVE, (2 * from + to) / 3);
    key(
        start + duration / 2,
        forward ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT,
        0);
    touch(start, start + duration * 2 / 3, MotionEvent.ACTION_MOVE, (from + 2 * to) / 3);
    touch(start, start + duration, MotionEvent.ACTION_UP, to);
  }

  private void touch(long start, long time, int action, int x) {
    MotionEvent event = MotionEvent.obtain(start, time, action, x, 320, 0);
    try {
      hud.dispatchTouchEvent(event);
    } finally {
      event.recycle();
    }
  }
}
