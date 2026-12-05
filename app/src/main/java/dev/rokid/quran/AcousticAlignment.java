package dev.rokid.quran;

import android.content.res.AssetManager;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.IntConsumer;
import org.json.JSONObject;

/** Align CTC frame likelihoods directly to letter offsets in nearby printed words. */
final class AcousticAlignment {
  private static final int BLANK = 1024;
  private final String[] letters = new String[BLANK];
  private final boolean[] boundary = new boolean[BLANK];
  private final Mushaf book;
  private final RecitationSearch search;
  private final IntConsumer display;
  private final Set<Integer> previousWord = new HashSet<>();
  private final int[] alternatives = new int[BLANK];
  private long[] offsets = new long[0];
  private int first, count, previousToken;
  private boolean open, committed;
  private long anchorTime, confirmedTime, lastLetterTime;

  AcousticAlignment(AssetManager assets, Mushaf book, RecitationSearch search, IntConsumer display)
      throws Exception {
    this.book = book;
    this.search = search;
    this.display = display;
    try (InputStream in = assets.open("acoustic/vocab.json")) {
      JSONObject vocab =
          new JSONObject(new String(AcousticFeatures.read(in), StandardCharsets.UTF_8));
      Iterator<String> keys = vocab.keys();
      while (keys.hasNext()) {
        String piece = keys.next();
        int id = vocab.getInt(piece);
        if (id >= BLANK) continue;
        boundary[id] = piece.startsWith("▁");
        letters[id] = Mushaf.normalize(piece);
      }
    }
  }

  void anchor(long time) {
    anchorTime = confirmedTime = time;
    previousToken = BLANK;
    previousWord.clear();
    open = false;
  }

  long confirmedTime() {
    return confirmedTime;
  }

  void frame(FloatBuffer scores, int base, long time) {
    int top = BLANK;
    for (int i = 0; i < BLANK; i++) if (scores.get(base + i) > scores.get(base + top)) top = i;
    int prior = previousToken;
    previousToken = top;
    if (top == BLANK || top == prior) return;
    if (boundary[top]) {
      if (open && lastLetterTime > anchorTime) finishWord(time);
      startWord();
    }
    if (top == 0) {
      open = false;
      previousWord.clear();
    }
    if (!open) return;
    if (!letters[top].isEmpty()) lastLetterTime = time;
    int n = 0;
    float floor = Math.max(-3.5f, scores.get(base + top) - 2.3f);
    for (int i = 1; i < BLANK; i++)
      if (boundary[i] == boundary[top] && scores.get(base + i) >= floor) alternatives[n++] = i;

    boolean longer = false;
    for (int j = 0; j < count; j++) {
      String target = book.words.get(first + j).text();
      long next = 0;
      for (long active = offsets[j]; active != 0; active &= active - 1) {
        int at = Long.numberOfTrailingZeros(active);
        for (int k = 0; k < n; k++) {
          String piece = letters[alternatives[k]];
          if (target.startsWith(piece, at)) next |= 1L << (at + piece.length());
        }
      }
      offsets[j] = next;
      longer |= (next & ~(1L << target.length())) != 0;
    }
    int expected = search.position() + 1;
    if (!committed && lastLetterTime > anchorTime && !longer) {
      if (complete(expected) && book.words.get(expected).text().length() >= 3)
        accept(expected, time);
      else {
        int recovered = uniqueContinuation();
        if (recovered >= 0) accept(recovered, time);
      }
    }
  }

  private void startWord() {
    lastLetterTime = -1;
    int line = book.lineAt(search.position());
    first = book.lines.get(Math.max(0, line - 1)).firstWord();
    int limit =
        line + 3 < book.lines.size() ? book.lines.get(line + 3).firstWord() : book.words.size();
    count = limit - first;
    if (offsets.length < count) offsets = new long[count];
    Arrays.fill(offsets, 0, count, 1L);
    open = true;
    committed = false;
  }

  private boolean complete(int index) {
    if (index < first || index >= first + count) return false;
    int length = book.words.get(index).text().length();
    return length > 0 && (offsets[index - first] & (1L << length)) != 0;
  }

  private void finishWord(long time) {
    int expected = search.position() + 1, recovery = uniqueContinuation();
    Set<Integer> ends = new HashSet<>();
    for (int j = first; j < first + count; j++) {
      if (!complete(j)) continue;
      ends.add(j);
    }
    if (!committed && time > anchorTime) {
      if (ends.contains(expected)) accept(expected, time);
      else if (recovery >= 0) accept(recovery, time);
    }
    previousWord.clear();
    if (time > anchorTime) previousWord.addAll(ends);
  }

  private int uniqueContinuation() {
    int found = -1;
    for (int word : previousWord) {
      if (!complete(word + 1)) continue;
      if (found >= 0) return -1;
      found = word + 1;
    }
    return found;
  }

  private void accept(int word, long time) {
    committed = true;
    confirmedTime = time;
    if (word == search.position()) return;
    if (android.util.Log.isLoggable("QuranAcoustic", android.util.Log.DEBUG))
      android.util.Log.d("QuranAcoustic", "Aligned word " + word + " at audio ms " + time);
    search.aligned(word, time);
    display.accept(word);
  }
}
