package dev.rokid.quran;

import java.util.Locale;

/** Touchpad keyboard using the Rokid Browser's letter groups and tools row. */
final class BookmarkKeyboard {
  private static final String[] LETTERS = {"abcde", "fghij", "klmno", "pqrst", "uvwxyz"};
  private static final String[] DIGITS = {"12345", "67890", "-_,.'"};
  private static final int[] TOOLS = {
    R.string.keyboard_space, R.string.keyboard_delete, R.string.keyboard_shift,
    R.string.keyboard_symbols, R.string.keyboard_left, R.string.keyboard_right,
    R.string.keyboard_done, R.string.keyboard_cancel
  };
  private static final int MAX_LENGTH = 32;
  private final StringBuilder name;
  private int cursor;
  private int group = -1;
  private int category;
  private boolean symbols, shifted;
  int selection;

  BookmarkKeyboard(String existingName) {
    name = new StringBuilder(existingName);
    cursor = name.length();
  }

  String name() {
    return name.toString().trim();
  }

  String preview() {
    return name.substring(0, cursor) + "│" + name.substring(cursor);
  }

  private String[] groups() {
    return symbols ? DIGITS : LETTERS;
  }

  int count() {
    if (group < 0) return groups().length + 2;
    if (group == groups().length) return TOOLS.length;
    return groups()[group].length();
  }

  String key(int index, android.content.Context ui) {
    if (group == groups().length) return ui.getString(TOOLS[index]);
    if (group >= 0) {
      String letter = String.valueOf(groups()[group].charAt(index));
      return shifted ? letter.toUpperCase(Locale.ROOT) : letter;
    }
    if (index == groups().length) return ui.getString(R.string.keyboard_tools);
    if (index > groups().length) return ui.getString(R.string.keyboard_done);
    String letters = groups()[index];
    return symbols ? letters : (letters.charAt(0) + "–" + letters.charAt(letters.length() - 1))
        .toUpperCase(Locale.ROOT);
  }

  void move(int direction) {
    selection = Math.floorMod(selection + direction, count());
  }

  enum Result { EDITING, SAVE, CANCEL }

  Result select(android.content.Context ui) {
    if (group < 0) {
      if (selection > groups().length) return Result.SAVE;
      category = group = selection;
      selection = 0;
    } else if (group < groups().length) {
      insert(key(selection, ui));
      shifted = false;
      back();
    } else {
      switch (selection) {
        case 0 -> insert(" ");
        case 1 -> { if (cursor > 0) name.deleteCharAt(--cursor); }
        case 2 -> { shifted = !shifted; back(); }
        case 3 -> { symbols = !symbols; category = 0; back(); }
        case 4 -> cursor = Math.max(0, cursor - 1);
        case 5 -> cursor = Math.min(name.length(), cursor + 1);
        case 6 -> { return Result.SAVE; }
        case 7 -> { return Result.CANCEL; }
      }
    }
    return Result.EDITING;
  }

  boolean back() {
    if (group < 0) return false;
    group = -1;
    selection = category;
    return true;
  }

  private void insert(String text) {
    if (name.length() >= MAX_LENGTH) return;
    name.insert(cursor, text);
    cursor += text.length();
  }
}
