package dev.rokid.quran;

import android.Manifest;
import android.app.Activity;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.os.*;
import android.view.*;
import java.io.*;
import java.util.Locale;

public final class ReaderActivity extends Activity {
  enum Screen {
    READER,
    MENU,
    SURAHS,
    SETTINGS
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
    NONE, MENU_SELECTION, PAUSED_SCROLL, RESUME_SCROLL
  }

  private static final String[] MENU = {
    "Find my recitation",
    "Surahs",
    "Silent auto-scroll",
    "Read manually",
    "Settings",
    "Full printed page"
  };
  private static final String[] SETTINGS = {
    "Move up", "Center display", "Move down", "Reading speed", "Back to reader"
  };
  private static final int[] SECONDS = {12, 8, 5, 3};
  private static final String[] SPEED = {"Very slow", "Slow", "Medium", "Fast"};
  private final Handler main = new Handler(Looper.getMainLooper());
  private SharedPreferences prefs;
  private Mushaf book;
  private Hud hud;
  private Screen screen = Screen.READER;
  private Mode mode = Mode.READY;
  private int page, menu, surah = 1, setting, height, speed, preferredSurah, generation;
  private volatile int lock = -1;
  private float offset;
  private String status = "Opening mushaf…";
  private Reciter reciter;
  private android.animation.ValueAnimator followScroll;
  private boolean foreground, permissionIntent;
  private long lastFrame, endSince;
  private Bitmap bitmap;
  private int loadedPage;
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
    page = Math.max(1, Math.min(604, prefs.getInt("page", 1)));
    offset = prefs.getFloat("offset", 0);
    speed = prefs.getInt("speed", 1);
    height = prefs.getInt("height", 0);
    preferredSurah = prefs.getInt("surah", 0);
    permissionIntent = state != null && state.getBoolean("permissionIntent");
    hud = new Hud();
    setContentView(hud);
    hud.requestFocus();
    new Thread(
            () -> {
              try {
                Mushaf loaded = new Mushaf(getAssets());
                runOnUiThread(
                    () -> {
                      if (isDestroyed()) return;
                      book = loaded;
                      offset = book.clamp(page, offset);
                      status = "";
                      refresh();
                    });
              } catch (Exception e) {
                runOnUiThread(
                    () -> {
                      status = "Could not open mushaf";
                      refresh();
                    });
              }
            },
            "Load mushaf index")
        .start();
  }

  @Override
  public void onResume() {
    super.onResume();
    foreground = true;
  }

  @Override
  public void onPause() {
    hud.pendingTap = PendingTap.NONE;
    lastSwipeDirection = 0;
    foreground = false;
    stopMic();
    if (mode == Mode.SILENT) mode = Mode.PAUSED;
    save();
    super.onPause();
  }

  @Override
  public void onSaveInstanceState(Bundle s) {
    super.onSaveInstanceState(s);
    s.putBoolean("permissionIntent", permissionIntent);
  }

  private void save() {
    if (book != null)
      prefs
          .edit()
          .putInt("page", page)
          .putFloat("offset", offset)
          .putInt("height", height)
          .putInt("surah", preferredSurah)
          .putInt("speed", speed)
          .apply();
  }

  private void stopMic() {
    generation++;
    if (followScroll != null) followScroll.cancel();
    if (reciter != null) {
      reciter.stop();
      reciter = null;
    }
    if (mode == Mode.LISTEN) {
      mode = Mode.READY;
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
    screen = Screen.READER;
    mode = Mode.LISTEN;
    status = "Opening microphone…";
    refresh();
    final int session = generation;
    reciter =
        new Reciter(
            this,
            new Reciter.Listener() {
              public void status(String s) {
                main.post(
                    () -> {
                      if (session == generation && lock < 0 && !s.equals(status)) {
                        status = s;
                        refresh();
                      }
                    });
              }

              public void heard(String text) {
                int position = book.locate(text, lock);
                main.post(
                    () -> {
                      if (session != generation || !foreground) return;
                      followAt(position);
                    });
              }

              public void error(String s) {
                main.post(
                    () -> {
                      if (session == generation) {
                        stopMic();
                        status = s + "  ·  Tap to retry";
                        refresh();
                      }
                    });
              }
            });
    reciter.start(source);
  }

  private void followAt(int next) {
    if (next < 0) {
      if (mode == Mode.LISTEN && lock < 0) {
        status = "No clear match · keep reciting";
        refresh();
      }
      return;
    }
    lock = next;
    Mushaf.Word w = book.words.get(next);
    preferredSurah = w.surah();
    boolean change = w.page() != page;
    page = w.page();
    float target = book.clamp(page, w.y() - .075f);
    if (change) {
      if (followScroll != null) followScroll.cancel();
      offset = w.y() < book.top[page] + .18f ? book.top[page] : target;
    } else if (w.y() < offset + .028f || w.y() > offset + Mushaf.WINDOW * .54f) {
      if (followScroll != null) followScroll.cancel();
      followScroll = android.animation.ValueAnimator.ofFloat(offset, target);
      followScroll.setDuration(260);
      followScroll.addUpdateListener(
          a -> {
            offset = (float) a.getAnimatedValue();
            hud.invalidate();
          });
      followScroll.start();
    }
    status = "Following  ·  " + w.surah() + ":" + w.ayah();
    refresh();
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
      status = "Mic permission needed  ·  Tap to retry";
      refresh();
    }
  }

  private void openMenu() {
    hud.pendingTap = PendingTap.NONE;
    stopMic();
    mode = Mode.READY;
    screen = Screen.MENU;
    menu = 0;
    status = "";
    save();
    refresh();
  }

  private void silent() {
    screen = Screen.READER;
    mode = Mode.SILENT;
    lastFrame = SystemClock.uptimeMillis();
    endSince = 0;
    refresh();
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
            screen = Screen.READER;
            listen();
          }
          case 1 -> {
            surah = displayedSurah();
            screen = Screen.SURAHS;
          }
          case 2 -> silent();
          case 3 -> {
            mode = Mode.MANUAL;
            screen = Screen.READER;
          }
          case 4 -> {
            screen = Screen.SETTINGS;
            setting = 0;
          }
          case 5 -> {
            screen = Screen.READER;
            mode = Mode.OVERVIEW;
          }
        }
      }
      case SURAHS -> {
        Mushaf.Word start = book.words.get(book.firstWord[surah]);
        preferredSurah = surah;
        page = start.page();
        offset = book.clamp(page, start.y() - .18f);
        mode = Mode.MANUAL;
        screen = Screen.READER;
        save();
      }
      case SETTINGS -> {
        if (setting == 0) height = Math.max(-5, height - 1);
        if (setting == 1) height = 0;
        if (setting == 2) height = Math.min(5, height + 1);
        if (setting == 3) speed = (speed + 1) % SPEED.length;
        if (setting == 4) screen = Screen.READER;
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
      case SETTINGS -> setting = Math.floorMod(setting + direction, SETTINGS.length);
      case MENU -> menu = Math.floorMod(menu + direction, MENU.length);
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
        if (mode != Mode.MANUAL) {
          openMenu();
          return;
        }
        if (direction > 0 && offset >= book.bottom[page] - .0001f && page < 604) {
          page++;
          offset = book.top[page];
        } else if (direction < 0 && offset <= book.top[page] + .0001f && page > 1) {
          page--;
          offset = book.bottom[page];
        } else offset = book.clamp(page, offset + direction * .065f);
        save();
      }
    }
    refresh();
  }

  @Override
  public void onBackPressed() {
    lastSwipeDirection = 0;
    if (screen == Screen.MENU) {
      hud.pendingTap = PendingTap.NONE;
      finishAndRemoveTask();
    } else if (screen == Screen.READER && book == null) super.onBackPressed();
    else openMenu();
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
      } else if (k == KeyEvent.KEYCODE_TAB
          || (screen == Screen.READER && (mode == Mode.MANUAL || mode == Mode.OVERVIEW))) {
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
      case MANUAL -> "Swipe to read  ·  Tap for mic";
      case SILENT -> "Auto-scroll  ·  " + SPEED[speed] + "  ·  Tap to pause";
      case PAUSED -> "Paused  ·  " + SPEED[speed] + "  ·  Tap to resume";
      case OVERVIEW -> "Swipe pages  ·  Tap for mic";
      default -> "Tap for mic  ·  Swipe for menu";
    };
  }

  private void refresh() {
    if (book != null && screen == Screen.READER && loadedPage != page) {
      String file = String.format(Locale.ROOT, "pages/%03d.webp", page);
      try (InputStream in = getAssets().open(file)) {
        Bitmap next = BitmapFactory.decodeStream(in);
        if (next == null) throw new IOException(file);
        bitmap = next;
        loadedPage = page;
      } catch (IOException e) {
        bitmap = null;
        status = "Page unavailable";
      }
    }
    String label =
        book == null
            ? status
            : switch (screen) {
              case READER -> book.names[displayedSurah()] + ", page " + page + ", " + footer();
              case MENU -> "Menu, " + MENU[menu];
              case SURAHS -> "Surahs, " + surah + ", " + book.names[surah];
              case SETTINGS -> SETTINGS[setting] + ", position " + height + ", " + SPEED[speed];
            };
    hud.setContentDescription(label);
    hud.invalidate();
  }

  private int displayedSurah() {
    if (lock >= 0) return book.words.get(lock).surah();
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
    if (offset < book.bottom[page]) {
      offset = book.clamp(page, offset + dt / (15 * SECONDS[speed]));
      endSince = 0;
    } else if (endSince == 0) endSince = now;
    else if (now - endSince >= 1000L * SECONDS[speed]) {
      if (page < 604) {
        page++;
        offset = book.top[page];
        endSince = 0;
      } else {
        mode = Mode.PAUSED;
      }
      save();
      refresh();
    }
    hud.postInvalidateDelayed(40);
  }

  private final class Hud extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final int bright = Color.rgb(138, 255, 137), quiet = Color.rgb(103, 208, 113);
    private final LightingColorFilter green = new LightingColorFilter(bright, 0);
    private float downX, downY;
    private boolean fingerDown, longPressed;
    private PendingTap pendingTap = PendingTap.NONE;

    Hud() {
      super(ReaderActivity.this);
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
                  if (screen == Screen.MENU) {
                    pendingTap = PendingTap.MENU_SELECTION;
                  } else if (screen == Screen.READER && mode == Mode.PAUSED) {
                    pendingTap = PendingTap.RESUME_SCROLL;
                  } else if (screen == Screen.READER && mode == Mode.SILENT) {
                    performClick();
                    pendingTap = PendingTap.PAUSED_SCROLL;
                  } else performClick();
                }
                return true;
              }

              @Override
              public boolean onSingleTapConfirmed(MotionEvent e) {
                if (pendingTap == PendingTap.MENU_SELECTION || pendingTap == PendingTap.RESUME_SCROLL)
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
      paint.setColor(color);
      paint.setTextSize(size);
      paint.setTextAlign(align);
      paint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
      float span = (align == Paint.Align.CENTER ? 445 : align == Paint.Align.RIGHT ? 285 : 420);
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
      else drawList(c);
      c.restore();
    }

    private void drawPage(Canvas c) {
      if (mode == Mode.SILENT) tick(SystemClock.uptimeMillis());
      if (mode == Mode.OVERVIEW && bitmap != null) {
        c.save();
        c.translate(0, -height * 17);
        // Reserve vertical travel for the entire overview, including its header.
        c.translate(0, height * 10);
        float w = 280, h = w * bitmap.getHeight() / bitmap.getWidth();
        label(c, book.names[book.surahAt(page, offset)], 20, 78, 20, quiet, Paint.Align.LEFT);
        label(c, "Page " + page, 460, 78, 20, quiet, Paint.Align.RIGHT);
        paint.setColor(Color.WHITE);
        paint.setColorFilter(green);
        c.drawBitmap(bitmap, null, new RectF(240 - w / 2, 98, 240 + w / 2, 98 + h), paint);
        paint.setColorFilter(null);
        label(c, footer(), 240, 578, 18, quiet, Paint.Align.CENTER);
        c.restore();
        return;
      }
      int active = displayedSurah();
      label(c, book.names[active], 18, 191, 21, quiet, Paint.Align.LEFT);
      label(c, "Page " + page, 462, 191, 21, quiet, Paint.Align.RIGHT);
      if (bitmap != null) {
        int h = bitmap.getHeight(), y = Math.round(offset * h);
        Rect src =
            new Rect(0, y, bitmap.getWidth(), Math.min(h, y + Math.round(Mushaf.WINDOW * h)));
        float destHeight = 446f * src.height() / bitmap.getWidth();
        paint.setColor(Color.WHITE);
        paint.setColorFilter(green);
        c.drawBitmap(bitmap, src, new RectF(12, 220, 458, 220 + destHeight), paint);
        paint.setColorFilter(null);
        paint.setColor(0xff224b27);
        c.drawRect(467, 220, 469, 220 + destHeight, paint);
        paint.setColor(quiet);
        float mark = offset * destHeight;
        c.drawRect(466, 220 + mark, 469, 220 + mark + destHeight * Mushaf.WINDOW, paint);
      }
      label(c, footer(), 18, 458, 19, quiet, Paint.Align.LEFT);
    }

    private void drawList(Canvas c) {
      boolean index = screen == Screen.SURAHS, settings = screen == Screen.SETTINGS;
      String title = index ? "Surahs" : settings ? "Settings" : "Reader menu";
      label(c, title, 35, 169, 27, bright, Paint.Align.LEFT);
      int current = index ? surah - 1 : settings ? setting : menu;
      int count = index ? 114 : settings ? SETTINGS.length : MENU.length;
      if (index) label(c, surah + " / 114", 445, 169, 21, quiet, Paint.Align.RIGHT);
      for (int j = -1; j <= 1; j++) {
        int i = Math.floorMod(current + j, count), y = 320 + j * 68;
        String s = index ? (i + 1) + "  " + book.names[i + 1] : settings ? SETTINGS[i] : MENU[i];
        int col = j == 0 ? bright : quiet;
        if (j == 0) {
          paint.setColor(bright);
          c.drawRect(30, y - 24, 34, y + 6, paint);
        }
        label(c, s, 46, y, index ? 23 : 28, col, Paint.Align.LEFT);
        if (index) label(c, book.arabic[i + 1], 445, y, 31, col, Paint.Align.RIGHT);
      }
      String hint =
          settings
              ? "Height " + (height > 0 ? "+" : "") + height + "  ·  " + SPEED[speed]
              : index ? "Swipe to browse  ·  Tap to select" : "Tap to select  ·  Double-tap to exit";
      label(c, hint, 240, 474, 20, quiet, Paint.Align.CENTER);
    }
  }
}
