package dev.rokid.quran;

import android.content.res.AssetManager;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;

final class Mushaf {
  record Word(int surah, int ayah, int page, float y, String text) {}

  final ArrayList<Word> words = new ArrayList<>(80000);
  final HashMap<String, ArrayList<Integer>> occurrences = new HashMap<>();
  final String[] names = new String[115], arabic = new String[115];
  final int[] firstWord = new int[115], pageFirst = new int[605];
  final float[] top = new float[605], bottom = new float[605];
  static final float WINDOW = .27f;
  static final float PAGE_GAP = .032f;

  Mushaf(AssetManager assets) throws IOException {
    try (BufferedReader r = reader(assets, "chapters.tsv")) {
      for (String line; (line = r.readLine()) != null; ) {
        String[] f = line.split("\t");
        int id = Integer.parseInt(f[0]);
        names[id] = f[1];
        arabic[id] = f[2];
      }
    }
    try (BufferedReader r = reader(assets, "bounds.tsv")) {
      for (int p = 1; p <= 604; p++) {
        String[] f = r.readLine().split("\t");
        top[p] = Math.max(0, Integer.parseInt(f[0]) / 10000f - .01f);
        bottom[p] = Math.max(top[p], Math.min(1, Integer.parseInt(f[1]) / 10000f + .01f) - WINDOW);
      }
    }
    try (BufferedReader r = reader(assets, "words.tsv")) {
      for (String line; (line = r.readLine()) != null; ) {
        String[] f = line.split("\t", 6);
        int s = Integer.parseInt(f[0]), a = Integer.parseInt(f[1]), p = Integer.parseInt(f[3]);
        String key = normalize(f[5]);
        int i = words.size();
        if (i == 0 || words.get(i - 1).surah != s) firstWord[s] = i;
        if (i == 0 || words.get(i - 1).page != p) pageFirst[p] = i;
        words.add(new Word(s, a, p, Integer.parseInt(f[4]) / 10000f, key));
        if (!key.isEmpty()) occurrences.computeIfAbsent(key, k -> new ArrayList<>()).add(i);
      }
    }
  }

  private static BufferedReader reader(AssetManager a, String name) throws IOException {
    return new BufferedReader(new InputStreamReader(a.open(name), StandardCharsets.UTF_8));
  }

  static String normalize(String text) {
    StringBuilder b = new StringBuilder();
    String letters = Normalizer.normalize(text, Normalizer.Form.NFKC);
    for (int i = 0; i < letters.length(); i++) {
      char c = letters.charAt(i);
      if (c == 'أ' || c == 'إ' || c == 'آ' || c == 'ٱ') c = 'ا';
      if (c == 'ى' || c == 'ئ') c = 'ي';
      if (c == 'ؤ') c = 'و';
      if (c >= 'ء' && c <= 'ي' && c != 'ـ') b.append(c);
    }
    return b.toString();
  }

  float clamp(int page, float offset) {
    return Math.min(bottom[page], Math.max(top[page], offset));
  }

  // The next page's opening, or the last readable window at the end of the book.
  float scrollLimit(int page) {
    return page == 604 ? bottom[page] : bottom[page] + WINDOW + PAGE_GAP;
  }

  // Distance between the two bitmap origins after trimming empty margins.
  float pageStride(int page) {
    return scrollLimit(page) - top[page + 1];
  }

  boolean turnsPageAfter(int position) {
    Word word = words.get(position);
    return word.page < 604 && position + 1 == pageFirst[word.page + 1];
  }

  float voiceOffset(int position) {
    Word word = words.get(position);
    int first = position, last = position;
    while (first > pageFirst[word.page] && sameAyah(words.get(first - 1), word)) first--;
    while (last + 1 < words.size()
        && words.get(last + 1).page == word.page
        && sameAyah(words.get(last + 1), word)) last++;
    float start = words.get(first).y, end = words.get(last).y;
    // Hold the opening at the top. Near the bottom, leave room to read onto the next page.
    float lineHeight = 1f / 15;
    if (first == pageFirst[word.page]) {
      float lastVisibleLine = top[word.page] + WINDOW - lineHeight / 2;
      // If the opening ayah continues below the window, reveal its next line
      // while the reciter can still see the current one.
      if (word.y <= lastVisibleLine
          && (end <= lastVisibleLine || word.y == start || word.y + lineHeight <= lastVisibleLine))
        return top[word.page];
    }
    if (word.page < 604 && word.y >= bottom[word.page] + WINDOW * .45f)
      return Math.max(top[word.page], word.y - .055f);
    if ((last + 1 == words.size() || words.get(last + 1).page != word.page)
        && word.y - lineHeight / 2 >= bottom[word.page]) return bottom[word.page];
    boolean fits = end - start + lineHeight <= WINDOW;
    float offset = (fits ? (start + end) / 2 : word.y) - WINDOW * .4f;
    return clamp(word.page, fits ? Math.min(offset, start - lineHeight / 2) : offset);
  }

  private static boolean sameAyah(Word a, Word b) {
    return a.surah == b.surah && a.ayah == b.ayah;
  }

  int surahAt(int page, float offset) {
    int s = words.get(pageFirst[page]).surah;
    for (int k = pageFirst[page]; k < words.size(); k++) {
      Word w = words.get(k);
      if (w.page != page || w.y > offset + .055f) break;
      s = w.surah;
    }
    return s;
  }

  private static List<String> queryWords(String transcript) {
    List<String> query = new ArrayList<>();
    for (String raw : transcript.split("\\s+")) {
      String s = normalize(raw);
      if (!s.isEmpty()) query.add(s);
    }
    return query;
  }

  // Search the whole book only for the first match in a microphone session.
  int locate(String transcript, int previous) {
    List<String> query = queryWords(transcript);
    int count = query.size();
    // A separately recited final word is sufficient only after its immediate predecessor.
    if (count == 1
        && previous >= 0
        && previous + 1 < words.size()
        && turnsPageAfter(previous + 1)
        && words.get(previous + 1).text.equals(query.get(0))) return previous + 1;
    if (count < 2) return -1;
    int length = Math.min(count, 12), first = count - length;
    HashSet<Integer> starts = new HashSet<>();
    int limit = previous < 0 ? words.size() - 1 : Math.min(words.size() - 1, previous + 24);
    if (previous >= 0) {
      // Include the preceding words as acoustic context, but only advance along this passage.
      for (int i = Math.max(0, previous - length - 1); i <= limit; i++) starts.add(i);
    } else {
      for (int j = 0; j < length; j++) {
        List<Integer> hits = occurrences.get(query.get(first + j));
        if (hits == null || hits.size() > 8000) continue;
        for (int hit : hits) for (int drift = -1; drift <= 1; drift++) starts.add(hit - j + drift);
      }
    }
    int best = 0, second = 0, bestEnd = -1;
    int clippedAlternative = 0;
    HashMap<Integer, Integer> byEnd = new HashMap<>();
    for (int start : starts) {
      if (start < 0 || start >= words.size()) continue;
      int wi = start, matched = 0, score = 0, last = -1, letters = 0;
      int contiguous = 0, lastRun = 0, lastQuery = -1, exact = 0;
      for (int j = first; j < count && wi < words.size(); j++) {
        String q = query.get(j);
        String printed = words.get(wi).text;
        // At cold start the apparent final word may only be the beginning of a
        // longer word in a different passage. It can veto a jump, never cause one.
        int remaining = count - j - 1;
        if (previous < 0
            && remaining <= 1
            && exact > 0
            && (matched + 1) * 3 >= length * 2
            && q.length() >= 2
            && printed.length() > q.length()
            && printed.startsWith(q)) {
          clippedAlternative = Math.max(clippedAlternative, score + 4 - 2 * remaining);
        }
        // Whisper sometimes attaches a conjunction to the first word of a clipped phrase.
        boolean addedWaw =
            q.length() >= 3
                && q.charAt(0) == 'و'
                && q.length() == printed.length() + 1
                && q.endsWith(printed);
        if (!addedWaw && !printed.equals(q)) {
          contiguous = 0;
          if (wi + 1 < words.size() && words.get(wi + 1).text.equals(q)) {
            wi++;
            score--;
          } else if (j + 1 < count && words.get(wi).text.equals(query.get(j + 1))) {
            score--;
            continue;
          } else {
            score -= 2;
            wi++;
            continue;
          }
        }
        contiguous++;
        lastRun = contiguous;
        lastQuery = j;
        letters += q.length();
        score += addedWaw ? 3 : 4;
        if (!addedWaw) exact++;
        matched++;
        last = wi++;
      }
      if (exact < 2 || letters < 7 || matched * 3 < length * 2 || last < 0) continue;
      if (previous >= 0) {
        if (last < previous || last > limit) continue;
        int trailing = count - 1 - lastQuery;
        if (trailing > 0) {
          // Credit the last complete word. A rolling window often ends mid-word or in a repeat.
          boolean clipped =
              trailing == 1
                  && last + 1 < words.size()
                  && words.get(last + 1).text.startsWith(query.get(count - 1));
          if (trailing > 2 || (!clipped && lastRun < 3)) continue;
        }
        // Skipping missed words requires more evidence than continuing the next words in order.
        if (last - lastRun + 1 > previous + 1 && lastRun < 3) continue;
        int surah = words.get(previous).surah;
        if (words.get(last).surah != surah) {
          if (words.get(last).surah != surah + 1) continue;
          int runStart = last - lastRun + 1;
          if (runStart > previous + 1
              && !(words.get(last).page == words.get(previous).page + 1
                  && runStart <= firstWord[surah + 1] + 2
                  && lastRun >= 3)) continue;
        }
      }
      byEnd.merge(last, score, Math::max);
    }
    for (Map.Entry<Integer, Integer> e : byEnd.entrySet()) {
      if (e.getValue() > best) {
        best = e.getValue();
        bestEnd = e.getKey();
      }
    }
    if (bestEnd < 0) return continueFromAnchor(query, previous);
    for (Map.Entry<Integer, Integer> e : byEnd.entrySet()) {
      // Adjacent words in the same ayah are a single passage.
      if (Math.abs(e.getKey() - bestEnd) <= 2
          && words.get(e.getKey()).surah == words.get(bestEnd).surah
          && words.get(e.getKey()).ayah == words.get(bestEnd).ayah) continue;
      second = Math.max(second, e.getValue());
    }
    int accepted = best >= 8 && best - Math.max(second, clippedAlternative) >= 3 ? bestEnd : -1;
    if (accepted > previous) return accepted;
    return Math.max(accepted, continueFromAnchor(query, previous));
  }

  // A decoder loop or clipped word can spoil the end of an otherwise correct window.
  // Only credit an exact run that connects directly to the last accepted word.
  private int continueFromAnchor(List<String> query, int previous) {
    if (previous < 0) return -1;
    int best = -1;
    for (int anchor = previous; anchor <= previous + 1 && anchor < words.size(); anchor++) {
      for (int j = 0; j < query.size(); j++) {
        if (!words.get(anchor).text.equals(query.get(j))) continue;
        int left = 0, right = 1;
        while (left < j
            && left < anchor
            && words.get(anchor - left - 1).text.equals(query.get(j - left - 1))) left++;
        while (j + right < query.size()
            && anchor + right < words.size()
            && words.get(anchor + right).text.equals(query.get(j + right))) right++;
        int end = anchor + right - 1;
        if (left + right >= 3 && end > previous) best = Math.max(best, end);
      }
    }
    return best;
  }
}
