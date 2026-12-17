package dev.rokid.quran;

import android.Manifest;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.*;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public final class ReaderActivity extends Activity {
  enum Screen {
    READER,
    MENU,
    SURAHS,
    SETTINGS,
    DISPLAY,
    CHOICE,
    BOOKMARKS,
    BOOKMARK_ACTIONS,
    BOOKMARK_DELETE,
    BOOKMARK_RENAME
  }

  enum Mode {
    READY,
    MANUAL,
    LISTEN,
    SILENT,
    PAUSED,
    OVERVIEW
  }

  private enum PendingTap {
    NONE,
    SINGLE_TAP,
    PAUSED_SCROLL,
    RESUME_SCROLL
  }

  private static final int[] MENU = {
    R.string.open_quran,
    R.string.surahs,
    R.string.silent_scroll,
    R.string.settings,
    R.string.full_page,
    R.string.bookmarks,
    R.string.english_translation
  };
  private static final int BOOKMARK_COUNT = 5;
  private static final int[] BOOKMARK_ACTIONS = {
    R.string.open_bookmark, R.string.update_bookmark, R.string.rename_bookmark,
    R.string.delete_bookmark
  };
  private static final int[] DELETE_ACTIONS = {R.string.keyboard_cancel, R.string.delete_bookmark};
  private record Bookmark(int page, float offset, int line, int surah, String name) {}
  private static final int[] SETTINGS = {
    R.string.display,
    R.string.reading_speed,
    R.string.app_language,
    R.string.audio_source,
    R.string.mic_sensitivity
  };
  private static final int[] DISPLAY = {
    R.string.move_up, R.string.center_display, R.string.move_down
  };
  private static final int[] SECONDS = {12, 8, 5, 3};
  private static final float TRANSLATION_ANCHOR = .08f;
  private static final float PAGE_GAP_SPEEDUP = 6f;
  private static final int TRANSLATION_GAP = 28;
  private static final int TRANSLATION_BOTTOM = 630;
  private static final int MIN_TRANSLATION_LINE_HEIGHT = 28;
  private static final int[] SPEED = {
    R.string.very_slow, R.string.slow, R.string.medium, R.string.fast
  };
  private static final String[] LANGUAGES = {"العربية", "English"};
  private Context ui;
  private int batteryPercent = -1;
  private String batteryText = "";
  private final BroadcastReceiver batteryReceiver =
      new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
          int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
          int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 0);
          int percent =
              intent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true)
                      && level >= 0
                      && level <= scale
                      && scale > 0
                  ? Math.round(100f * level / scale)
                  : -1;
          if (percent != batteryPercent) {
            batteryPercent = percent;
            formatBattery();
            refresh();
          }
        }
      };
  private boolean arabic;
  private boolean showTranslation;
  private Map<Integer, String> englishAyahs = Collections.emptyMap();
  private int bookmarkSlot, bookmarkAction;
  private BookmarkKeyboard bookmarkKeyboard;
  private int choice;
  private boolean openHall;
  private MicSensitivity sensitivity;
  private final Handler main = new Handler(Looper.getMainLooper());
  private SharedPreferences prefs;
  private Mushaf book;
  private ReadingRows readingRows;
  private Hud hud;
  private Screen screen = Screen.READER;
  private Mode mode = Mode.READY;
  private int page,
      menu,
      surah = 1,
      setting,
      displayChoice,
      height,
      speed,
      preferredSurah,
      generation;
  private volatile int lock = -1;
  private float offset;
  private String status;
  private Reciter reciter;
  private Reciter.Models recognizer = new Reciter.Models();
  private boolean microphoneReady;
  private static final int ROW_HEIGHT = 48, ROW_COUNT = 4;
  private static final int HIGHEST_DISPLAY_POSITION = -5;
  private int followedLine = -1;
  private float displayedRow;
  private ValueAnimator followScroll;
  private Bitmap outgoingPanel;
  private float scrollStart;
  private final Paint outgoingPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
  private boolean foreground, permissionIntent, surahPageSelected;
  private long lastFrame;
  private Bitmap bitmap;
  private final android.util.LruCache<Integer, Bitmap> pageImages = new android.util.LruCache<>(3);
  // Rokid can report one temple swipe as a burst of horizontal and vertical D-pad keys.
  private static final long SWIPE_REPORT_GAP_MS = 200;
  private int lastSwipeDirection;
  private long lastSwipeReport;

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    getWindow().setBackgroundDrawableResource(android.R.color.black);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    getWindow().getDecorView().setSystemUiVisibility(5894);
    prefs = getSharedPreferences("reader", MODE_PRIVATE);
    // Older installs can have a saved reading position but no explicit sensitivity choice.
    if (prefs.getAll().isEmpty()) {
      prefs.edit()
          .putInt("micSensitivity", MicSensitivity.HIGH.ordinal())
          .putInt("height", HIGHEST_DISPLAY_POSITION)
          .apply();
    }
    openHall = prefs.getBoolean("openHall", false);
    showTranslation = prefs.getBoolean("englishTranslation", false);
    sensitivity =
        MicSensitivity.fromLevel(prefs.getInt("micSensitivity", MicSensitivity.NORMAL.ordinal()));
    setLanguage("ar".equals(prefs.getString("language", "en")));
    status = ui.getString(R.string.opening_book);
    page = Math.max(1, Math.min(604, prefs.getInt("page", 1)));
    offset = prefs.getFloat("offset", 0);
    speed = prefs.getInt("speed", 1);
    height = prefs.getInt("height", 0);
    preferredSurah = prefs.getInt("surah", 0);
    permissionIntent = state != null && state.getBoolean("permissionIntent");
    surahPageSelected = state != null && state.getBoolean("surahPageSelected");
    hud = new Hud();
    setContentView(hud);
    hud.requestFocus();
    new Thread(
            () -> {
              try {
                Mushaf loaded = new Mushaf(getAssets());
                ReadingRows loadedRows = new ReadingRows(loaded, getAssets());
                Map<Integer, String> loadedEnglish = loadEnglishAyahs();
                runOnUiThread(
                    () -> {
                      if (isDestroyed()) return;
                      book = loaded;
                      readingRows = loadedRows;
                      englishAyahs = loadedEnglish;
                      offset = Math.max(book.top[page], Math.min(offset, book.scrollLimit(page)));
                      int savedLine = prefs.getInt("line", -1);
                      if (savedLine >= 0
                          && savedLine < book.lines.size()
                          && book.lines.get(savedLine).page() == page)
                        setReadingLine(savedLine);
                      status = "";
                      refresh();
                    });
              } catch (Exception e) {
                runOnUiThread(
                    () -> {
                      status = ui.getString(R.string.book_error);
                      refresh();
                    });
              }
            },
            "Load mushaf index")
        .start();
  }

  @Override
  protected void onStart() {
    super.onStart();
    registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
  }

  @Override
  protected void onStop() {
    unregisterReceiver(batteryReceiver);
    recognizer.release();
    recognizer = new Reciter.Models();
    super.onStop();
  }

  @Override
  public void onResume() {
    super.onResume();
    foreground = true;
    if (screen == Screen.READER) recognizer.prepare(ui);
  }

  @Override
  public void onPause() {
    hud.pendingTap = PendingTap.NONE;
    lastSwipeDirection = 0;
    foreground = false;
    finishFollowScroll();
    stopMic();
    if (mode == Mode.SILENT) mode = Mode.PAUSED;
    save();
    super.onPause();
  }

  @Override
  public void onSaveInstanceState(Bundle s) {
    super.onSaveInstanceState(s);
    s.putBoolean("permissionIntent", permissionIntent);
    s.putBoolean("surahPageSelected", surahPageSelected);
  }

  private void setLanguage(boolean useArabic) {
    arabic = useArabic;
    Configuration config = new Configuration(getResources().getConfiguration());
    config.setLocale(arabic ? Locale.forLanguageTag("ar") : Locale.ENGLISH);
    ui = getApplicationContext().createConfigurationContext(config);
    formatBattery();
  }

  private void formatBattery() {
    batteryText =
        batteryPercent < 0
            ? ""
            : NumberFormat.getPercentInstance(
                    ui.getResources().getConfiguration().getLocales().get(0))
                .format(batteryPercent / 100d);
  }

  private String surahName(int number) {
    return arabic ? book.arabic[number] : book.names[number];
  }

  private String juzLabel(int printedPage) {
    int juz = Mushaf.juzAtPageEnd(printedPage);
    return Mushaf.startsJuzWithinPage(printedPage)
        ? ui.getString(R.string.juz_range, juz - 1, juz)
        : ui.getString(R.string.juz_number, juz);
  }

  private String pageLocation(int printedPage) {
    return ui.getString(
        R.string.page_location,
        ui.getString(R.string.page_number, printedPage),
        juzLabel(printedPage));
  }

  private void save() {
    if (book != null)
      prefs
          .edit()
          .putInt("page", page)
          .putInt("line", followedLine)
          .putFloat("offset", offset)
          .putInt("height", height)
          .putInt("surah", preferredSurah)
          .putInt("speed", speed)
          .apply();
  }

  private void stopMic() {
    generation++;
    microphoneReady = false;
    if (reciter != null) {
      reciter.stop();
      reciter = null;
    }
    if (mode == Mode.LISTEN) {
      finishFollowScroll();
      displayedRow = readingRows.rowAtLine(followedLine);
      mode = Mode.MANUAL;
      status = "";
    }
    lock = -1;
  }

  private void listen() {
    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
        != PackageManager.PERMISSION_GRANTED) {
      permissionIntent = true;
      requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 12);
      return;
    }
    startListening(null);
  }

  void startListening(Reciter.Input source) {
    stopMic();
    alignReadingLines();
    screen = Screen.READER;
    mode = Mode.LISTEN;
    if (headingAtBottom(followedLine)) {
      finishFollowScroll();
      scrollToLine(followedLine);
    }
    status =
        ui.getString(recognizer.isReady() ? R.string.opening_mic : R.string.recognizer_loading);
    refresh();
    final int session = generation;
    RecitationSearch search = new RecitationSearch(book, surahPageSelected ? page : 0);
    surahPageSelected = false;
    reciter =
        new Reciter(
            ui,
            recognizer,
            openHall,
            sensitivity,
            book,
            search,
            word -> {
              if (session == generation && foreground) followAt(word);
            },
            new Reciter.Listener() {
              public void status(String s) {
                updateStatus(s, false);
              }

              public void ready(String s) {
                updateStatus(s, true);
              }

              private void updateStatus(String s, boolean ready) {
                main.post(
                    () -> {
                      if (session != generation) return;
                      if (ready) microphoneReady = true;
                      if (lock < 0 && !s.equals(status)) {
                        status = s;
                        refresh();
                      }
                    });
              }

              public int heard(String text, long voiceStartMs, long voiceEndMs) {
                return search.heard(text, voiceStartMs, voiceEndMs);
              }

              public void error(String s) {
                main.post(
                    () -> {
                      if (session == generation) {
                        stopMic();
                        status = ui.getString(R.string.retry, s);
                        refresh();
                      }
                    });
              }
            });
    reciter.start(source);
  }

  void followAt(int next) {
    if (next < 0) {
      if (mode == Mode.LISTEN && lock < 0) {
        status = ui.getString(R.string.no_match);
        refresh();
      }
      return;
    }
    Mushaf.Word word = book.words.get(next);
    scrollToLine(book.lineAt(next));
    lock = next;
    preferredSurah = word.surah();
    status = ui.getString(R.string.following, word.surah(), word.ayah());
    refresh();
  }

  private void alignReadingLines() {
    if (followedLine >= 0) return;
    // Saved positions without a line use the first visible printed line.
    int line = book.lineAt(book.pageFirst[page]);
    while (line + 1 < book.lines.size()
        && book.lines.get(line + 1).page() == page
        && book.words.get(book.lines.get(line).firstWord()).y() < offset) line++;
    setReadingLine(line);
  }

  private void setReadingLine(int line) {
    followedLine = line;
    displayedRow = readingRows.rowAtLine(line);
  }

  private void updateReadingPosition() {
    page = book.lines.get(followedLine).page();
    // Silent auto-scroll still uses the top of the visible window in page coordinates.
    Mushaf.PrintedLine first = book.lines.get(Math.max(0, followedLine - 1));
    Bitmap current = pageImage(page);
    offset =
        first.page() == page && current != null
            ? book.clamp(page, first.topPx() / (float) current.getHeight())
            : book.top[page];
  }

  private boolean headingAtBottom(int line) {
    // The matched line normally sits in row two. A heading adds one artwork row
    // between the next two printed lines.
    int ahead = line + ROW_COUNT - 2;
    return ahead < book.lines.size()
        && readingRows.rowAtLine(ahead) > readingRows.rowAtLine(ahead - 1) + 1;
  }

  private void scrollToLine(int target) {
    boolean preview = mode == Mode.LISTEN && headingAtBottom(target);
    int targetRow = readingRows.rowAtLine(target) + (preview ? 1 : 0);
    if (target == followedLine && (followScroll != null || displayedRow == targetRow)) return;
    float distance = targetRow - displayedRow;
    // Nearby matches share printed rows. For a new passage, slide one screenful
    // directly from the visible text into its destination without rendering intervening pages.
    boolean capture = outgoingPanel != null || Math.abs(distance) > ROW_COUNT;
    Bitmap outgoing = capture ? hud.captureReadingPanel() : null;
    finishFollowScroll();
    distance = Math.max(-ROW_COUNT, Math.min(ROW_COUNT, distance));
    followedLine = target;
    updateReadingPosition();
    // The last line can already be in row two after previewing a heading.
    displayedRow = scrollStart = targetRow - distance;
    if (distance == 0) return;
    outgoingPanel = outgoing;
    outgoingPaint.setAlpha(255);
    followScroll = ValueAnimator.ofFloat(scrollStart, targetRow);
    int bottomRow = targetRow + ROW_COUNT - 2;
    boolean pageTurn = bottomRow < readingRows.size()
        && readingRows.get(bottomRow).page() != readingRows.get(bottomRow - 1).page();
    long duration = 190 + Math.round(40 * Math.abs(distance));
    if (mode == Mode.LISTEN && !capture && distance > 0 && (preview || pageTurn))
      duration = Math.round(duration / PAGE_GAP_SPEEDUP);
    followScroll.setDuration(duration);
    followScroll.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
    followScroll.addUpdateListener(
        a -> {
          displayedRow = (float) a.getAnimatedValue();
          // Blend out a long jump interrupted by a nearby match or swipe.
          if (outgoingPanel != null && Math.abs(targetRow - scrollStart) < ROW_COUNT)
            outgoingPaint.setAlpha(Math.round(255 * (1 - a.getAnimatedFraction())));
          hud.invalidate();
        });
    followScroll.addListener(
        new AnimatorListenerAdapter() {
          @Override
          public void onAnimationEnd(Animator animation) {
            displayedRow = targetRow;
            outgoingPanel = null;
            followScroll = null;
            hud.invalidate();
          }
        });
    followScroll.start();
  }

  private void finishFollowScroll() {
    if (followScroll != null) followScroll.end();
  }

  @Override
  public void onRequestPermissionsResult(int req, String[] names, int[] grants) {
    super.onRequestPermissionsResult(req, names, grants);
    if (req != 12 || !permissionIntent) return;
    permissionIntent = false;
    if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) {
      hud.post(
          () -> {
            if (!isFinishing() && !isDestroyed()) listen();
          });
    } else {
      status = ui.getString(R.string.retry, ui.getString(R.string.mic_permission));
      refresh();
    }
  }

  private void openMenu() {
    hud.pendingTap = PendingTap.NONE;
    stopMic();
    mode = Mode.READY;
    surahPageSelected = false;
    finishFollowScroll();
    screen = Screen.MENU;
    menu = 0;
    status = "";
    save();
    refresh();
  }

  private void silent() {
    followedLine = -1;
    screen = Screen.READER;
    mode = Mode.SILENT;
    lastFrame = SystemClock.uptimeMillis();
    refresh();
  }

  private String bookmarkKey(int slot) {
    return "bookmark." + slot + ".";
  }

  private Bookmark bookmark(int slot) {
    String key = bookmarkKey(slot);
    int savedPage = prefs.getInt(key + "page", 0);
    if (savedPage == 0) return null;
    return new Bookmark(savedPage, prefs.getFloat(key + "offset", 0),
        prefs.getInt(key + "line", -1), prefs.getInt(key + "surah", 0),
        prefs.getString(key + "name", ""));
  }

  private void saveBookmark() {
    String key = bookmarkKey(bookmarkSlot);
    prefs.edit().putInt(key + "page", page).putFloat(key + "offset", offset)
        .putInt(key + "line", followedLine).putInt(key + "surah", preferredSurah).apply();
    screen = Screen.BOOKMARKS;
  }

  private void openBookmark(Bookmark saved) {
    page = saved.page();
    offset = saved.offset();
    followedLine = -1;
    preferredSurah = saved.surah();
    if (saved.line() >= 0) setReadingLine(saved.line());
    else alignReadingLines();
    mode = Mode.MANUAL;
    screen = Screen.READER;
    recognizer.prepare(ui);
    save();
  }

  private String bookmarkName(int slot, Bookmark saved) {
    if (saved != null && !saved.name().isEmpty()) return saved.name();
    return ui.getString(R.string.bookmark_number, slot + 1);
  }

  private String bookmarkRow(int slot) {
    Bookmark saved = bookmark(slot);
    String detail = saved == null ? ui.getString(R.string.bookmark_empty)
        : ui.getString(R.string.page_number, saved.page());
    return bookmarkName(slot, saved) + " · " + detail;
  }

  private void tap() {
    if (book == null) return;
    hud.pendingTap = PendingTap.NONE;
    lastSwipeDirection = 0;
    switch (screen) {
      case READER -> {
        if (mode == Mode.LISTEN) {
          stopMic();
          save();
        } else if (mode == Mode.SILENT) {
          mode = Mode.PAUSED;
          save();
        } else if (mode == Mode.PAUSED) {
          silent();
          return;
        } else {
          listen();
          return;
        }
      }
      case MENU -> {
        switch (menu) {
          case 0 -> {
            alignReadingLines();
            mode = Mode.MANUAL;
            screen = Screen.READER;
            recognizer.prepare(ui);
          }
          case 1 -> {
            surah = displayedSurah();
            screen = Screen.SURAHS;
          }
          case 2 -> silent();
          case 3 -> {
            screen = Screen.SETTINGS;
            setting = 0;
          }
          case 4 -> {
            followedLine = -1;
            screen = Screen.READER;
            mode = Mode.OVERVIEW;
            recognizer.prepare(ui);
          }
          case 5 -> {
            bookmarkSlot = 0;
            screen = Screen.BOOKMARKS;
          }
          case 6 -> {
            showTranslation = !showTranslation;
            prefs.edit().putBoolean("englishTranslation", showTranslation).apply();
          }
        }
      }
      case BOOKMARKS -> {
        if (bookmark(bookmarkSlot) == null) saveBookmark();
        else {
          bookmarkAction = 0;
          screen = Screen.BOOKMARK_ACTIONS;
        }
      }
      case BOOKMARK_ACTIONS -> {
        Bookmark saved = bookmark(bookmarkSlot);
        switch (bookmarkAction) {
          case 0 -> openBookmark(saved);
          case 1 -> saveBookmark();
          case 2 -> {
            bookmarkKeyboard = new BookmarkKeyboard(saved.name());
            screen = Screen.BOOKMARK_RENAME;
          }
          case 3 -> {
            bookmarkAction = 0;
            screen = Screen.BOOKMARK_DELETE;
          }
        }
      }
      case BOOKMARK_DELETE -> {
        if (bookmarkAction == 1) {
          String key = bookmarkKey(bookmarkSlot);
          prefs.edit().remove(key + "page").remove(key + "offset").remove(key + "line")
              .remove(key + "surah").remove(key + "name").apply();
          screen = Screen.BOOKMARKS;
        } else {
          bookmarkAction = 3;
          screen = Screen.BOOKMARK_ACTIONS;
        }
      }
      case BOOKMARK_RENAME -> {
        switch (bookmarkKeyboard.select(ui)) {
          case SAVE -> {
            prefs.edit().putString(bookmarkKey(bookmarkSlot) + "name", bookmarkKeyboard.name())
                .apply();
            closeBookmarkKeyboard();
          }
          case CANCEL -> closeBookmarkKeyboard();
          case EDITING -> { }
        }
      }
      case SURAHS -> {
        surahPageSelected = true;
        preferredSurah = surah;
        setReadingLine(book.lineAt(book.firstWord[surah]));
        updateReadingPosition();
        mode = Mode.MANUAL;
        screen = Screen.READER;
        recognizer.prepare(ui);
        save();
      }
      case CHOICE -> {
        if (SETTINGS[setting] == R.string.app_language) {
          setLanguage(choice == 0);
          prefs.edit().putString("language", arabic ? "ar" : "en").apply();
        } else if (SETTINGS[setting] == R.string.mic_sensitivity) {
          sensitivity = MicSensitivity.fromLevel(choice);
          prefs.edit().putInt("micSensitivity", choice).apply();
        } else {
          openHall = choice == 1;
          prefs.edit().putBoolean("openHall", openHall).apply();
        }
        screen = Screen.SETTINGS;
      }
      case SETTINGS -> {
        if (SETTINGS[setting] == R.string.display) {
          screen = Screen.DISPLAY;
          displayChoice = 0;
        } else if (SETTINGS[setting] == R.string.reading_speed) {
          speed = (speed + 1) % SPEED.length;
          save();
        } else {
          choice = savedChoice();
          screen = Screen.CHOICE;
        }
      }
      case DISPLAY -> {
        height =
            switch (displayChoice) {
              case 0 -> Math.max(HIGHEST_DISPLAY_POSITION, height - 1);
              case 1 -> 0;
              default -> Math.min(5, height + 1);
            };
        save();
      }
    }
    refresh();
  }

  private void move(int direction) {
    if (book == null) return;
    hud.pendingTap = PendingTap.NONE;
    switch (screen) {
      case SURAHS -> surah = 1 + Math.floorMod(surah - 1 + direction, 114);
      case CHOICE -> choice = Math.floorMod(choice + direction, choiceCount());
      case SETTINGS -> setting = Math.floorMod(setting + direction, SETTINGS.length);
      case DISPLAY -> displayChoice = Math.floorMod(displayChoice + direction, DISPLAY.length);
      case MENU -> menu = Math.floorMod(menu + direction, MENU.length);
      case BOOKMARKS -> bookmarkSlot = Math.floorMod(bookmarkSlot + direction, BOOKMARK_COUNT);
      case BOOKMARK_ACTIONS -> bookmarkAction =
          Math.floorMod(bookmarkAction + direction, BOOKMARK_ACTIONS.length);
      case BOOKMARK_DELETE -> bookmarkAction = Math.floorMod(bookmarkAction + direction, 2);
      case BOOKMARK_RENAME -> bookmarkKeyboard.move(direction);
      case READER -> {
        if (mode == Mode.SILENT || mode == Mode.PAUSED) {
          speed = Math.max(0, Math.min(SPEED.length - 1, speed + direction));
          save();
          break;
        }
        if (mode == Mode.OVERVIEW) {
          page = Math.max(1, Math.min(604, page + direction));
          offset = book.top[page];
          save();
          break;
        }
        if (mode == Mode.READY) {
          openMenu();
          return;
        }
        // Count from the pending destination, but animate from the current frame.
        int target = followedLine + direction;
        if (target < 0 || target >= book.lines.size()) return;
        if (mode == Mode.LISTEN) {
          reciter.refocus(target);
          lock = -1;
          if (microphoneReady) status = ui.getString(R.string.mic_ready);
        }
        scrollToLine(target);
        save();
      }
    }
    refresh();
  }

  @Override
  public void onBackPressed() {
    lastSwipeDirection = 0;
    hud.pendingTap = PendingTap.NONE;
    if (screen == Screen.MENU) {
      finishAndRemoveTask();
    } else if (screen == Screen.BOOKMARK_RENAME) {
      if (!bookmarkKeyboard.back()) closeBookmarkKeyboard();
      refresh();
    } else if (screen == Screen.BOOKMARK_DELETE) {
      bookmarkAction = 3;
      screen = Screen.BOOKMARK_ACTIONS;
      refresh();
    } else if (screen == Screen.BOOKMARK_ACTIONS) {
      screen = Screen.BOOKMARKS;
      refresh();
    } else if (screen == Screen.BOOKMARKS) {
      screen = Screen.MENU;
      refresh();
    } else if (screen == Screen.DISPLAY || screen == Screen.CHOICE) {
      screen = Screen.SETTINGS;
      refresh();
    } else if (screen == Screen.READER && book == null) super.onBackPressed();
    else openMenu();
  }

  private void closeBookmarkKeyboard() {
    bookmarkKeyboard = null;
    screen = Screen.BOOKMARK_ACTIONS;
  }

  @Override
  public boolean dispatchKeyEvent(KeyEvent event) {
    int k = event.getKeyCode();
    boolean next =
        k == KeyEvent.KEYCODE_DPAD_RIGHT
            || k == KeyEvent.KEYCODE_DPAD_DOWN
            || k == KeyEvent.KEYCODE_TAB;
    boolean prev = k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_UP;
    boolean select =
        k == KeyEvent.KEYCODE_ENTER
            || k == KeyEvent.KEYCODE_DPAD_CENTER
            || k == KeyEvent.KEYCODE_SPACE;
    if (!next && !prev && !select) return super.dispatchKeyEvent(event);
    if (event.getAction() == KeyEvent.ACTION_DOWN) {
      int direction = prev || event.isShiftPressed() ? -1 : 1;
      if (select) {
        if (event.getRepeatCount() == 0) tap();
      } else if (k == KeyEvent.KEYCODE_TAB || (screen == Screen.READER && mode == Mode.OVERVIEW)) {
        move(direction);
      } else if (!hud.fingerDown) {
        long time = event.getEventTime();
        boolean separate =
            direction != lastSwipeDirection
                || time < lastSwipeReport
                || time - lastSwipeReport >= SWIPE_REPORT_GAP_MS;
        lastSwipeDirection = direction;
        lastSwipeReport = time;
        if (separate && event.getRepeatCount() == 0) move(direction);
      }
    }
    return true;
  }

  private String footer() {
    if (!status.isEmpty()) return status;
    return switch (mode) {
      case MANUAL -> ui.getString(R.string.manual_hint);
      case SILENT -> ui.getString(R.string.scroll_hint, ui.getString(SPEED[speed]));
      case PAUSED -> ui.getString(R.string.paused_hint, ui.getString(SPEED[speed]));
      case OVERVIEW -> ui.getString(R.string.overview_hint);
      default -> ui.getString(R.string.ready_hint);
    };
  }

  private Bitmap pageImage(int number) {
    Bitmap image = pageImages.get(number);
    if (image != null) return image;
    String file = String.format(Locale.ROOT, "pages/%03d.webp", number);
    try (InputStream in = getAssets().open(file)) {
      image = BitmapFactory.decodeStream(in);
      if (image == null) throw new IOException(file);
      pageImages.put(number, image);
    } catch (IOException e) {
      status = ui.getString(R.string.page_error);
    }
    return image;
  }

  private void loadPage() {
    if (book != null && screen == Screen.READER) bitmap = pageImage(page);
  }

  private void refresh() {
    loadPage();
    String label =
        book == null
            ? status
            : switch (screen) {
              case READER ->
                  ui.getString(
                      R.string.reader_label, surahName(displayedSurah()), page, juzLabel(page), footer());
              case MENU -> ui.getString(R.string.menu_label, menuRow(menu));
              case BOOKMARKS -> bookmarkRow(bookmarkSlot);
              case BOOKMARK_ACTIONS -> ui.getString(BOOKMARK_ACTIONS[bookmarkAction]);
              case BOOKMARK_DELETE -> ui.getString(DELETE_ACTIONS[bookmarkAction]);
              case BOOKMARK_RENAME -> ui.getString(R.string.item_value,
                  bookmarkKeyboard.preview(), bookmarkKeyboard.key(bookmarkKeyboard.selection, ui));
              case SURAHS -> ui.getString(R.string.surah_label, surah, surahName(surah));
              case SETTINGS ->
                  ui.getString(
                      R.string.item_value, ui.getString(SETTINGS[setting]), settingValue());
              case DISPLAY ->
                  ui.getString(
                      R.string.item_value, ui.getString(DISPLAY[displayChoice]), displayHeight());
              case CHOICE ->
                  ui.getString(
                      R.string.item_value, ui.getString(SETTINGS[setting]), choiceRow(choice));
            };
    if (book != null && screen == Screen.READER && batteryPercent >= 0)
      label = ui.getString(R.string.reader_battery, label, batteryText);
    hud.setContentDescription(label);
    hud.invalidate();
  }

  private String menuRow(int index) {
    if (MENU[index] != R.string.english_translation) return ui.getString(MENU[index]);
    return ui.getString(R.string.item_value, ui.getString(R.string.english_translation),
        ui.getString(showTranslation ? R.string.translation_on : R.string.translation_off));
  }

  private Map<Integer, String> loadEnglishAyahs() {
    Map<Integer, String> verses = new HashMap<>(8192);
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(
        getAssets().open("english-pickthall.tsv"), StandardCharsets.UTF_8))) {
      for (String line; (line = reader.readLine()) != null; ) {
        String[] fields = line.split("\t", 3);
        verses.put(Integer.parseInt(fields[0]) * 1000 + Integer.parseInt(fields[1]), fields[2]);
      }
    } catch (IOException | RuntimeException e) {
      android.util.Log.e("Quran", "Could not load English translation", e);
      return Collections.emptyMap();
    }
    return verses;
  }

  private Mushaf.Word translationWord() {
    if (!showTranslation || screen != Screen.READER) return null;
    if (mode == Mode.LISTEN) return lock < 0 ? null : book.words.get(lock);
    if (mode != Mode.SILENT && mode != Mode.PAUSED) return null;
    int visiblePage = page;
    float y = offset + TRANSLATION_ANCHOR;
    if (page < 604 && y >= book.scrollLimit(page)) {
      visiblePage++;
      y = book.top[visiblePage] + y - book.scrollLimit(page);
    }
    int line = book.lineAt(book.pageFirst[visiblePage]);
    while (line + 1 < book.lines.size()) {
      Mushaf.PrintedLine next = book.lines.get(line + 1);
      if (next.page() != visiblePage || book.words.get(next.firstWord()).y() > y) break;
      line++;
    }
    int first = book.lines.get(line).firstWord();
    int end = line + 1 < book.lines.size() ? book.lines.get(line + 1).firstWord() : book.words.size();
    Mushaf.Word start = book.words.get(first);
    float nextY = end < book.words.size() && book.words.get(end).page() == visiblePage
        ? book.words.get(end).y() : book.bottom[visiblePage] + Mushaf.WINDOW;
    // Spread the reading position across the words when several ayahs share one printed line.
    float progress = (y - start.y()) / Math.max(.001f, nextY - start.y());
    int word = first + Math.max(0, Math.min(end - first - 1, (int) (progress * (end - first))));
    return book.words.get(word);
  }

  private String translationText(Mushaf.Word word) {
    String verse = englishAyahs.get(word.surah() * 1000 + word.ayah());
    return verse == null ? "" : word.surah() + ":" + word.ayah() + "  " + verse;
  }

  private int choiceCount() {
    return SETTINGS[setting] == R.string.mic_sensitivity ? MicSensitivity.values().length : 2;
  }

  private int savedChoice() {
    if (SETTINGS[setting] == R.string.mic_sensitivity) return sensitivity.ordinal();
    if (SETTINGS[setting] == R.string.app_language) return arabic ? 0 : 1;
    return openHall ? 1 : 0;
  }

  private String choiceName(int index) {
    if (SETTINGS[setting] == R.string.mic_sensitivity)
      return ui.getString(MicSensitivity.fromLevel(index).label);
    if (SETTINGS[setting] == R.string.app_language) return LANGUAGES[index];
    return ui.getString(index == 0 ? R.string.personal_reading : R.string.hall_reading);
  }

  private String choiceRow(int index) {
    String name = choiceName(index);
    return index == savedChoice() ? ui.getString(R.string.selected_choice, name) : name;
  }

  private String displayHeight() {
    return ui.getString(R.string.display_height, height);
  }

  private String settingValue() {
    if (SETTINGS[setting] == R.string.display) return displayHeight();
    if (SETTINGS[setting] == R.string.reading_speed) return ui.getString(SPEED[speed]);
    return choiceName(savedChoice());
  }

  private int displayedSurah() {
    if (followedLine >= 0) {
      int word =
          lock >= 0 && book.lineAt(lock) == followedLine
              ? lock
              : book.lines.get(followedLine).firstWord();
      return book.words.get(word).surah();
    }
    if (preferredSurah >= 1 && preferredSurah <= 114) {
      Mushaf.Word start = book.words.get(book.firstWord[preferredSurah]);
      if (start.page() == page && start.y() >= offset && start.y() < offset + Mushaf.WINDOW)
        return preferredSurah;
    }
    return book.surahAt(page, offset);
  }

  private void tick(long now) {
    if (mode != Mode.SILENT || !foreground) return;
    float dt = Math.min(now - lastFrame, 250) / 1000f;
    lastFrame = now;
    float limit = book.scrollLimit(page);
    offset = advanceAcrossGap(dt / (15 * SECONDS[speed]));
    if (offset >= limit) {
      if (page < 604) {
        // The top of the next page has reached the top of the reading window.
        page++;
        offset = book.top[page] + (offset - limit);
      } else {
        offset = limit;
        mode = Mode.PAUSED;
      }
      save();
      refresh();
    }
    if (mode == Mode.SILENT) hud.postInvalidateDelayed(40);
  }

  // Decorated page openings expand the bottom of the clip as they enter the HUD.
  // Use the same bounds for timing and drawing, including at low display positions.
  private float previewExtraHeight(float seam, float scaledHeight) {
    float heading = book.words.get(book.pageFirst[page + 1]).y() - book.top[page + 1];
    float reveal =
        Math.min(1, Math.min((Mushaf.WINDOW - seam) / .08f, (seam + Mushaf.PAGE_GAP) / .06f));
    float extra = Math.max(0, reveal) * Math.max(0, Math.min(.13f, heading - .05f)) * scaledHeight;
    float available = TRANSLATION_BOTTOM - height * 17 - 458
        - TRANSLATION_GAP - MIN_TRANSLATION_LINE_HEIGHT;
    return Math.min(extra, Math.max(0, available));
  }

  private boolean gapAtBottom(float start) {
    int visiblePage = page;
    float y = start + Mushaf.WINDOW;
    Bitmap image = bitmap;
    if (page < 604 && start >= book.bottom[page]) {
      float scaledHeight = 446f * image.getHeight() / image.getWidth();
      float seam = book.bottom[page] + Mushaf.WINDOW - start;
      y += previewExtraHeight(seam, scaledHeight) / scaledHeight;
      if (y < book.scrollLimit(page)) return true; // Page number and divider.
      visiblePage++;
      y = book.top[visiblePage] + y - book.scrollLimit(page);
      image = pageImage(visiblePage);
      if (image == null) return false;
    }
    // Printed line crops abut within a passage. The space between passages
    // contains the surah heading and any unnumbered Basmala.
    float pixel = y * image.getHeight();
    for (int i = book.lineAt(book.pageFirst[visiblePage]); i < book.lines.size(); i++) {
      Mushaf.PrintedLine line = book.lines.get(i);
      if (line.page() != visiblePage) break;
      if (pixel < line.bottomPx()) return pixel < line.topPx();
    }
    return visiblePage < 604;
  }

  private float advanceAcrossGap(float distance) {
    float next = offset + distance;
    if (bitmap == null || distance <= 0) return next;
    boolean inGap = gapAtBottom(offset);
    if (inGap) next = offset + distance * PAGE_GAP_SPEEDUP;
    if (gapAtBottom(next) == inGap) return next;

    // Split a frame that straddles an edge. The growing page preview makes
    // the visible edge move nonlinearly, so locate it in scroll coordinates.
    float low = offset, high = next;
    for (int i = 0; i < 10; i++) {
      float mid = (low + high) / 2;
      if (gapAtBottom(mid) == inGap) low = mid;
      else high = mid;
    }
    return high + (next - high) * (inGap ? 1 / PAGE_GAP_SPEEDUP : PAGE_GAP_SPEEDUP);
  }

  private final class Hud extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint menuPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface menuBold = Typeface.create(Typeface.SERIF, Typeface.BOLD);
    private final Drawable ornament = getDrawable(R.drawable.menu_ornament);
    private final TextPaint translationPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private StaticLayout translationLayout;
    private int translationAyah;
    private long translationSince;
    private final Paint meter = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] waveform = new float[Reciter.WAVEFORM_BARS];
    private final int bright = Color.rgb(138, 255, 137), quiet = Color.rgb(103, 208, 113);
    private final LightingColorFilter green = new LightingColorFilter(bright, 0);
    private float downX, downY;
    private boolean fingerDown, longPressed;
    private PendingTap pendingTap = PendingTap.NONE;

    Hud() {
      super(ReaderActivity.this);
      menuPaint.setTextAlign(Paint.Align.CENTER);
      menuPaint.setStrokeWidth(1.5f);
      setBackgroundColor(Color.BLACK);
      setFocusableInTouchMode(true);
      setDefaultFocusHighlightEnabled(false);
      setClickable(true);
      setOnLongClickListener(
          v -> {
            openMenu();
            return true;
          });
    }

    private final GestureDetector gestures =
        new GestureDetector(
            ReaderActivity.this,
            new GestureDetector.SimpleOnGestureListener() {
              @Override
              public boolean onDown(android.view.MotionEvent e) {
                return true;
              }

              @Override
              public boolean onSingleTapUp(android.view.MotionEvent e) {
                float dx = e.getX() - downX, dy = e.getY() - downY;
                if (Math.max(Math.abs(dx), Math.abs(dy)) < getWidth() * .055f) {
                  if (screen == Screen.READER && mode == Mode.PAUSED) {
                    pendingTap = PendingTap.RESUME_SCROLL;
                  } else if (screen == Screen.READER && mode == Mode.SILENT) {
                    performClick();
                    pendingTap = PendingTap.PAUSED_SCROLL;
                  } else if (screen == Screen.SURAHS) performClick();
                  else pendingTap = PendingTap.SINGLE_TAP;
                }
                return true;
              }

              @Override
              public boolean onSingleTapConfirmed(MotionEvent e) {
                if (pendingTap == PendingTap.SINGLE_TAP || pendingTap == PendingTap.RESUME_SCROLL)
                  performClick();
                pendingTap = PendingTap.NONE;
                return true;
              }

              @Override
              public boolean onDoubleTap(MotionEvent e) {
                if (pendingTap != PendingTap.NONE) onBackPressed();
                return true;
              }

              @Override
              public void onLongPress(MotionEvent e) {
                performLongClick();
              }
            });

    @Override
    public boolean onTouchEvent(MotionEvent e) {
      int action = e.getActionMasked();
      if (action == MotionEvent.ACTION_DOWN) {
        fingerDown = true;
        longPressed = false;
        downX = e.getX();
        downY = e.getY();
      }
      gestures.onTouchEvent(e);
      if (action == MotionEvent.ACTION_UP && fingerDown && !longPressed) {
        float dx = e.getX() - downX, dy = e.getY() - downY;
        if (Math.max(Math.abs(dx), Math.abs(dy)) >= getWidth() * .055f) {
          lastSwipeDirection = (Math.abs(dx) > Math.abs(dy) ? dx : dy) < 0 ? 1 : -1;
          lastSwipeReport = e.getEventTime();
          move(lastSwipeDirection);
        }
      }
      if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)
        fingerDown = false;
      return true;
    }

    @Override
    public boolean performLongClick() {
      longPressed = true;
      return super.performLongClick();
    }

    @Override
    public boolean performClick() {
      super.performClick();
      tap();
      return true;
    }

    private void label(
        Canvas c, String s, float x, float y, int size, int color, Paint.Align align) {
      float span = align == Paint.Align.CENTER ? 445 : align == Paint.Align.RIGHT ? 285 : 420;
      label(c, s, x, y, size, color, align, span);
    }

    private void label(
        Canvas c, String s, float x, float y, int size, int color, Paint.Align align, float span) {
      paint.setColor(color);
      paint.setTextSize(size);
      Paint.Align textAlign = align;
      if (arabic && align != Paint.Align.CENTER) {
        x = 480 - x;
        textAlign = align == Paint.Align.LEFT ? Paint.Align.RIGHT : Paint.Align.LEFT;
      }
      paint.setTextAlign(textAlign);
      paint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
      if (paint.measureText(s) > span) paint.setTextSize(size * span / paint.measureText(s));
      c.drawText(s, x, y, paint);
    }

    @Override
    protected void onDraw(Canvas c) {
      super.onDraw(c);
      c.drawColor(Color.BLACK);
      float scale = Math.min(getWidth() / 480f, getHeight() / 640f);
      c.save();
      c.translate((getWidth() - 480 * scale) / 2, (getHeight() - 640 * scale) / 2);
      c.scale(scale, scale);
      c.translate(0, height * 17);
      if (book == null) label(c, status, 240, 320, 23, quiet, Paint.Align.CENTER);
      else if (screen == Screen.READER) drawPage(c);
      else if (screen == Screen.BOOKMARK_RENAME) drawBookmarkKeyboard(c);
      else drawList(c);
      c.restore();
    }

    private void drawPageHeader(Canvas c, int surahNumber, int margin, int baseline, int size) {
      String name = surahName(surahNumber);
      String location = pageLocation(page);
      label(c, location, 480 - margin, baseline, size, quiet, Paint.Align.RIGHT, 230);
      float locationWidth = paint.measureText(location);
      meter.setColor(quiet);
      meter.setTextSize(16);
      // Reserve a fixed slot for the battery so the header has room at every charge level.
      float meterWidth = batteryPercent >= 0 ? Math.max(70, 27 + meter.measureText(batteryText)) : 0;
      float inset = arabic && batteryPercent >= 0 ? meterWidth + 9 : 0;
      float nameWidth = 480 - 2 * margin - locationWidth - meterWidth - 21;
      label(c, name, margin + inset, baseline, size, quiet, Paint.Align.LEFT, nameWidth);
      if (batteryPercent >= 0) {
        float x = arabic ? 480 - margin - meterWidth : margin + paint.measureText(name) + 9;
        float top = baseline - 13;
        meter.setStyle(Paint.Style.STROKE);
        meter.setStrokeWidth(1.5f);
        c.drawRoundRect(x, top, x + 19, top + 10, 2, 2, meter);
        meter.setStyle(Paint.Style.FILL);
        c.drawRect(x + 20, top + 3, x + 22, top + 7, meter);
        c.drawRect(x + 2, top + 2, x + 2 + 15 * batteryPercent / 100f, top + 8, meter);
        c.drawText(batteryText, x + 27, baseline - 1, meter);
      }
    }

    private void drawPage(Canvas c) {
      if (mode == Mode.SILENT) tick(SystemClock.uptimeMillis());
      if (mode == Mode.OVERVIEW && bitmap != null) {
        c.save();
        c.translate(0, -height * 17);
        // Reserve vertical travel for the entire overview, including its header.
        c.translate(0, height * 10);
        float w = 280, h = w * bitmap.getHeight() / bitmap.getWidth();
        drawPageHeader(c, book.surahAt(page, offset), 20, 78, 20);
        paint.setColor(Color.WHITE);
        paint.setColorFilter(green);
        c.drawBitmap(bitmap, null, new RectF(240 - w / 2, 98, 240 + w / 2, 98 + h), paint);
        paint.setColorFilter(null);
        label(c, footer(), 240, 578, 18, quiet, Paint.Align.CENTER);
        c.restore();
        return;
      }
      drawPageHeader(c, displayedSurah(), 18, 191, 21);
      if (followedLine >= 0) {
        drawFollowingLines(c);
        drawReaderFooter(c, 458);
        return;
      }
      float extraHeight = 0;
      if (bitmap != null) {
        float scaledHeight = 446f * bitmap.getHeight() / bitmap.getWidth();
        float destHeight = Mushaf.WINDOW * scaledHeight;
        int firstPage = page;
        float start = offset;
        float end = book.bottom[firstPage] + Mushaf.WINDOW;
        float seam = end - start;
        boolean overlap = firstPage < 604 && start > book.bottom[firstPage];
        if (overlap) {
          extraHeight = previewExtraHeight(seam, scaledHeight);
        }
        c.save();
        c.clipRect(12, 220, 458, 220 + destHeight + extraHeight);
        drawPageSlice(c, firstPage, start, 220, end);
        if (overlap) {
          float dividerY = 220 + seam * scaledHeight;
          float nextY = dividerY + Mushaf.PAGE_GAP * scaledHeight;
          label(
              c,
              pageLocation(firstPage + 1),
              240,
              nextY - 5,
              14,
              quiet,
              Paint.Align.CENTER);
          drawPageSlice(
              c,
              firstPage + 1,
              book.top[firstPage + 1],
              nextY,
              book.bottom[firstPage + 1] + Mushaf.WINDOW);
        }
        c.restore();
        paint.setColor(0xff224b27);
        c.drawRect(467, 220, 469, 220 + destHeight, paint);
        paint.setColor(quiet);
        float mark = Math.max(0, Math.min(1 - Mushaf.WINDOW, offset)) * destHeight;
        c.drawRect(466, 220 + mark, 469, 220 + mark + destHeight * Mushaf.WINDOW, paint);
      }
      drawReaderFooter(c, 458 + extraHeight);
    }

    private void drawReaderFooter(Canvas c, float baseline) {
      drawTranslation(c, baseline + TRANSLATION_GAP);
      if (!microphoneReady) {
        label(c, footer(), 18, baseline, 19, quiet, Paint.Align.LEFT);
        return;
      }
      int width = waveform.length * 3;
      label(c, footer(), 18, baseline, 19, quiet, Paint.Align.LEFT, 480 - 36 - width - 12);
      reciter.copyWaveform(waveform);
      float left = arabic ? 18 : 480 - 18 - width;
      float center = baseline - 7;
      meter.setColor(quiet);
      for (int i = 0; i < waveform.length; i++) {
        float x = left + 3 * i;
        float halfHeight = 1 + 10 * waveform[i];
        c.drawRect(x, center - halfHeight, x + 2, center + halfHeight, meter);
      }
      postInvalidateDelayed(80);
    }

    private void drawTranslation(Canvas c, float top) {
      Mushaf.Word word = translationWord();
      if (word == null) {
        translationAyah = 0;
        return;
      }
      int key = word.surah() * 1000 + word.ayah();
      if (key != translationAyah) {
        translationAyah = key;
        translationSince = SystemClock.uptimeMillis();
        String text = translationText(word);
        translationPaint.setColor(bright);
        translationPaint.setTextSize(21);
        translationLayout = StaticLayout.Builder.obtain(text, 0, text.length(), translationPaint, 444)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build();
      }
      int lineHeight = translationLayout.getLineBottom(0);
      if (lineHeight == 0) return;
      int lines = translationLayout.getLineCount();
      int rows = Math.min(5, (int) ((TRANSLATION_BOTTOM - height * 17 - top) / lineHeight));
      if (rows < 1) return;
      int pages = (lines + rows - 1) / rows;
      long elapsed = SystemClock.uptimeMillis() - translationSince;
      int first = (int) (elapsed / 6500 % pages) * rows;
      c.save();
      c.clipRect(18, top, 462, top + rows * lineHeight);
      c.translate(18, top - translationLayout.getLineTop(first));
      translationLayout.draw(c);
      c.restore();
      if (pages > 1) postInvalidateDelayed(6500 - elapsed % 6500);
    }

    private Bitmap captureReadingPanel() {
      Bitmap panel = Bitmap.createBitmap(446, ROW_COUNT * ROW_HEIGHT, Bitmap.Config.ARGB_8888);
      Canvas canvas = new Canvas(panel);
      canvas.drawColor(Color.BLACK);
      canvas.translate(-12, -220);
      drawFollowingLines(canvas);
      return panel;
    }

    private void drawFollowingLines(Canvas canvas) {
      canvas.save();
      canvas.clipRect(12, 220, 458, 220 + ROW_COUNT * ROW_HEIGHT);
      int first = (int) Math.floor(displayedRow) - 1;
      int limit = (int) Math.ceil(displayedRow) - 1 + ROW_COUNT;
      for (int index = first; index < limit; index++) {
        if (index < 0 || index >= readingRows.size()) continue;
        ReadingRows.Row row = readingRows.get(index);
        Bitmap image = pageImage(row.page());
        if (image == null) continue;
        float scale = Math.min(446f / image.getWidth(), (float) ROW_HEIGHT / row.height());
        float centerY = 220 + (index - displayedRow + 1.5f) * ROW_HEIGHT;
        float top = centerY - row.height() * scale / 2;
        paint.setColor(Color.WHITE);
        paint.setColorFilter(green);
        if (row.gapTopPx() > 0) {
          drawRowSlice(canvas, image, row.topPx(), row.gapTopPx(), top, scale);
          top += (row.gapTopPx() - row.topPx()) * scale;
          drawRowSlice(canvas, image, row.gapBottomPx(), row.bottomPx(), top, scale);
        } else {
          drawRowSlice(canvas, image, row.topPx(), row.bottomPx(), top, scale);
        }
        paint.setColorFilter(null);
      }
      if (outgoingPanel != null) {
        float y = 220 + (scrollStart - displayedRow) * ROW_HEIGHT;
        canvas.drawBitmap(
            outgoingPanel, null, new RectF(12, y, 458, y + ROW_COUNT * ROW_HEIGHT), outgoingPaint);
      }
      canvas.restore();
    }

    private void drawRowSlice(
        Canvas canvas, Bitmap image, int start, int end, float top, float scale) {
      float halfWidth = image.getWidth() * scale / 2;
      canvas.drawBitmap(
          image,
          new Rect(0, start, image.getWidth(), end),
          new RectF(235 - halfWidth, top, 235 + halfWidth, top + (end - start) * scale),
          paint);
    }

    private void drawPageSlice(Canvas c, int number, float start, float panelY, float end) {
      Bitmap image = pageImage(number);
      if (image == null || start >= end) return;
      int h = image.getHeight();
      float scale = 446f / image.getWidth();
      int y = Math.round(start * h);
      int bottom = Math.min(h, Math.round(end * h));
      c.save();
      c.clipRect(12, panelY, 458, panelY + (bottom - y) * scale);
      c.translate(12, panelY - y * scale);
      c.scale(scale, scale);
      paint.setColor(Color.WHITE);
      paint.setColorFilter(green);
      c.drawBitmap(image, null, new Rect(0, 0, image.getWidth(), h), paint);
      paint.setColorFilter(null);
      c.restore();
    }

    private void drawOrnament(Canvas c, int x, int y, int radius) {
      ornament.setBounds(x - radius, y - radius, x + radius, y + radius);
      ornament.draw(c);
    }

    private void drawMenuText(Canvas c, String text, int y, int size, boolean selected) {
      menuPaint.setTypeface(selected ? menuBold : Typeface.SERIF);
      menuPaint.setTextSize(size);
      menuPaint.setColor(selected ? bright : quiet);
      float width = menuPaint.measureText(text);
      // Give long labels more room by moving the ornaments out before scaling the type.
      int clearance = 40; // 29 px to the tip of the line plus space before the text.
      int inset = Math.max(36, Math.min(68, (int) (240 - clearance - width / 2)));
      int span = selected ? 480 - 2 * (inset + clearance) : 424;
      if (width > span) menuPaint.setTextSize(size * span / width);
      float baseline = y - (menuPaint.ascent() + menuPaint.descent()) / 2;
      c.drawText(text, 240, baseline, menuPaint);
      if (!selected) return;
      drawSelectionMark(c, inset, y);
      drawSelectionMark(c, 480 - inset, y);
    }

    private void drawSelectionMark(Canvas c, int x, int y) {
      drawOrnament(c, x, y, 15);
      c.drawLine(x - 29, y, x - 18, y, menuPaint);
      c.drawLine(x + 18, y, x + 29, y, menuPaint);
    }

    private void drawList(Canvas c) {
      boolean index = screen == Screen.SURAHS, settings = screen == Screen.SETTINGS;
      boolean choices = screen == Screen.CHOICE;
      int title, current, count;
      switch (screen) {
        case SURAHS -> {
          title = R.string.surahs;
          current = surah - 1;
          count = 114;
        }
        case SETTINGS -> {
          title = R.string.settings;
          current = setting;
          count = SETTINGS.length;
        }
        case DISPLAY -> {
          title = R.string.display;
          current = displayChoice;
          count = DISPLAY.length;
        }
        case CHOICE -> {
          title = SETTINGS[setting];
          current = choice;
          count = choiceCount();
        }
        case BOOKMARKS -> {
          title = R.string.bookmarks;
          current = bookmarkSlot;
          count = BOOKMARK_COUNT;
        }
        case BOOKMARK_ACTIONS -> {
          title = R.string.bookmarks;
          current = bookmarkAction;
          count = BOOKMARK_ACTIONS.length;
        }
        case BOOKMARK_DELETE -> {
          title = R.string.delete_bookmark;
          current = bookmarkAction;
          count = DELETE_ACTIONS.length;
          choices = true;
        }
        default -> {
          title = R.string.reader_menu;
          current = menu;
          count = MENU.length;
        }
      }
      String heading = ui.getString(title);
      if (index) {
        // Keep the current number first in the fraction even within an RTL heading.
        heading += "   \u2066" + ui.getString(R.string.index_count, surah, 114) + "\u2069";
      }
      drawMenuText(c, heading, 160, arabic ? 29 : 24, false);
      menuPaint.setColor(Color.rgb(53, 127, 66));
      c.drawLine(85, 197, 210, 197, menuPaint);
      c.drawLine(270, 197, 395, 197, menuPaint);
      drawOrnament(c, 240, 197, 20);
      c.drawLine(125, 438, 228, 438, menuPaint);
      c.drawLine(252, 438, 355, 438, menuPaint);
      c.save();
      c.rotate(45, 240, 438);
      c.drawRect(236, 434, 244, 442, menuPaint);
      c.restore();
      for (int row = 0; row < (choices ? count : 3); row++) {
        int i = choices ? row : Math.floorMod(current + row - 1, count);
        int y = choices ? 318 + (2 * row - count + 1) * 28 : 250 + row * 68;
        String s =
            switch (screen) {
              case SURAHS -> ui.getString(R.string.index_name, i + 1, surahName(i + 1));
              case CHOICE -> choiceRow(i);
              case SETTINGS -> ui.getString(SETTINGS[i]);
              case DISPLAY -> ui.getString(DISPLAY[i]);
              case BOOKMARKS -> bookmarkRow(i);
              case BOOKMARK_ACTIONS -> ui.getString(BOOKMARK_ACTIONS[i]);
              case BOOKMARK_DELETE -> ui.getString(DELETE_ACTIONS[i]);
              default -> menuRow(i);
            };
        if (index) {
          String alternate = arabic ? book.names[i + 1] : book.arabic[i + 1];
          s += "  ·  " + alternate;
        }
        int size = i == current ? 43 : 26;
        if (arabic) size += 5;
        if (choices && count == 4) size = Math.min(size, 32);
        drawMenuText(c, s, y, size, i == current);
      }
      String hint;
      if (settings) hint = settingValue();
      else if (screen == Screen.DISPLAY) hint = displayHeight();
      else if (screen == Screen.BOOKMARKS && bookmark(bookmarkSlot) == null)
        hint = ui.getString(R.string.save_bookmark_here);
      else if (screen == Screen.BOOKMARK_ACTIONS || screen == Screen.BOOKMARK_DELETE)
        hint = bookmarkName(bookmarkSlot, bookmark(bookmarkSlot));
      else hint = ui.getString(screen == Screen.MENU ? R.string.menu_hint : R.string.browse_hint);
      label(c, hint, 240, 489, 20, quiet, Paint.Align.CENTER);
    }

    private void drawBookmarkKeyboard(Canvas c) {
      label(c, ui.getString(R.string.rename_bookmark), 35, 169, 27, bright, Paint.Align.LEFT);
      label(c, bookmarkKeyboard.preview(), 240, 260, 28, bright, Paint.Align.CENTER);
      int count = bookmarkKeyboard.count();
      float width = 444f / count;
      for (int key = 0; key < count; key++) {
        float left = 18 + key * width;
        boolean selected = key == bookmarkKeyboard.selection;
        if (selected) {
          paint.setColor(bright);
          c.drawRect(left + 3, 391, left + width - 3, 395, paint);
        }
        label(c, bookmarkKeyboard.key(key, ui), left + width / 2, 380, 21,
            selected ? bright : quiet, Paint.Align.CENTER, width - 6);
      }
      label(c, ui.getString(R.string.browse_hint), 240, 474, 20, quiet, Paint.Align.CENTER);
    }
  }
}
