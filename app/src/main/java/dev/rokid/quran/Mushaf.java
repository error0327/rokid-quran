package dev.rokid.quran;

import android.content.res.AssetManager;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;

final class Mushaf {
  record Word(int surah, int ayah, int page, float y, String text) {}

  record PrintedLine(int firstWord, int page, int topPx, int bottomPx) {}

  final ArrayList<PrintedLine> lines = new ArrayList<>(9000);
  private final int[] lineStarts;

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
    try (BufferedReader r = reader(assets, "lines.tsv")) {
      for (String row; (row = r.readLine()) != null; ) {
        String[] fields = row.split("\t");
        int first = Integer.parseInt(fields[0]);
        lines.add(
            new PrintedLine(
                first,
                words.get(first).page,
                Integer.parseInt(fields[1]),
                Integer.parseInt(fields[2])));
      }
    }
    lineStarts = lines.stream().mapToInt(PrintedLine::firstWord).toArray();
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

  int lineAt(int word) {
    int index = Arrays.binarySearch(lineStarts, word);
    return index >= 0 ? index : -index - 2;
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

  static List<String> queryWords(String transcript) {
    List<String> query = new ArrayList<>();
    for (String raw : transcript.split("\\s+")) {
      String s = normalize(raw);
      if (!s.isEmpty()) query.add(s);
    }
    return query;
  }

  int locate(String transcript, int previous) {
    return locate(queryWords(transcript), previous, 0);
  }

  int locate(List<String> query, int previous, int page) {
    int low = page > 0 ? pageFirst[page] : 0;
    int high = page > 0 && page < 604 ? pageFirst[page + 1] - 1 : words.size() - 1;
    if (previous >= 0) {
      int line = lineAt(previous);
      low = lineStarts[line];
      high = line + 3 < lineStarts.length ? lineStarts[line + 3] - 1 : words.size() - 1;
      int next = expectedContinuation(query, previous, high, lineStarts[Math.max(0, line - 1)]);
      if (next >= 0) return next;
    }
    int count = query.size();
    // A separately recited final word is sufficient only after its immediate predecessor.
    if (count == 1
        && previous >= 0
        && previous + 1 < words.size()
        && turnsPageAfter(previous + 1)
        && words.get(previous + 1).text.equals(query.get(0))) return previous + 1;
    if (count < 2) return -1;
    int length = Math.min(count, 12), first = count - length;
    int required = (2 * length + 2) / 3;
    // A bounded search visits consecutive word positions directly, without a posting-list lookup.
    Iterator<Integer> starts;
    if (previous < 0 && page == 0) {
      Set<Integer> candidates = new HashSet<>();
      for (int j = 0; j < length; j++) {
        List<Integer> hits = occurrences.get(query.get(first + j));
        if (hits == null || hits.size() > 8000) continue;
        for (int hit : hits)
          for (int drift = -1; drift <= 1; drift++) candidates.add(hit - j + drift);
      }
      starts = candidates.iterator();
    } else {
      starts = java.util.stream.IntStream.rangeClosed(low, high).iterator();
    }
    int best = 0, second = 0, bestEnd = -1;
    int clippedAlternative = 0;
    HashMap<Integer, Integer> byEnd = new HashMap<>();
    while (starts.hasNext()) {
      int start = starts.next();
      if (start < low || start > high) continue;
      int wi = start, matched = 0, score = 0, last = -1, letters = 0;
      int contiguous = 0, lastRun = 0, lastQuery = -1, exact = 0;
      for (int j = first; j < count && wi <= high; j++) {
        // Stop scoring as soon as even matching all remaining words cannot qualify.
        if (matched + count - j < required) break;
        String q = query.get(j);
        String printed = words.get(wi).text;
        // At cold start the apparent final word may only be the beginning of a
        // longer word in a different passage. It can veto a jump, never cause one.
        int remaining = count - j - 1;
        if (previous < 0
            && remaining <= 1
            && exact > 0
            && matched + 1 >= required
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
          if (wi < high && words.get(wi + 1).text.equals(q)) {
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
      if (exact < 2 || letters < 7 || matched < required || last < 0) continue;
      if (previous >= 0) {
        int trailing = count - 1 - lastQuery;
        if (trailing > 0) {
          // Credit the last complete word. A rolling window often ends mid-word or in a repeat.
          boolean clipped =
              trailing == 1
                  && last < high
                  && words.get(last + 1).text.startsWith(query.get(count - 1));
          if (trailing > 2 || (!clipped && lastRun < 3)) continue;
        }
        // Skipping missed words requires more evidence than continuing the next words in order.
        if (last - lastRun + 1 > previous + 1
            && lastRun < 3
            && !(exact == length && !sameAyah(words.get(last), words.get(previous)))) continue;
        // Rolling windows may end on a clipped repeat. Require a complete ending to rewind.
        if (last < previous && (trailing > 0 || lastRun < 2)) continue;
      }
      byEnd.merge(last, score, Math::max);
    }
    for (Map.Entry<Integer, Integer> e : byEnd.entrySet()) {
      if (e.getValue() > best) {
        best = e.getValue();
        bestEnd = e.getKey();
      }
    }
    if (bestEnd < 0) return continueFromAnchor(query, previous, low, high);
    for (Map.Entry<Integer, Integer> e : byEnd.entrySet()) {
      // Adjacent words in the same ayah are a single passage.
      if (Math.abs(e.getKey() - bestEnd) <= 2
          && words.get(e.getKey()).surah == words.get(bestEnd).surah
          && words.get(e.getKey()).ayah == words.get(bestEnd).ayah) continue;
      second = Math.max(second, e.getValue());
    }
    int accepted = best >= 8 && best - Math.max(second, clippedAlternative) >= 3 ? bestEnd : -1;
    if (accepted >= 0 && accepted != previous) return accepted;
    return Math.max(accepted, continueFromAnchor(query, previous, low, high));
  }

  // Try the new end of Whisper's rolling transcript against the word(s) after the lock.
  // A distinctive prefix can arrive one decode before the whole word.
  private int expectedContinuation(List<String> query, int previous, int high, int nearbyStart) {
    if (query.isEmpty() || previous >= high) return -1;
    String tail = query.get(query.size() - 1);
    if (tail.length() < 3) return -1;
    int maxRun = Math.min(Math.min(query.size(), 12), high - previous);
    for (int run = maxRun; run >= 1; run--) {
      int end = previous + run;
      String expected = words.get(end).text;
      if (!expected.startsWith(tail) || tail.length() * 2 < expected.length()) continue;
      int first = query.size() - run;
      if (first > 0 && !query.get(first - 1).equals(words.get(previous).text)) continue;
      if (!expected.equals(tail) && (run != 1 || first == 0)) continue;
      int i = 0;
      while (i < run - 1 && query.get(first + i).equals(words.get(previous + 1 + i).text)) i++;
      if (i != run - 1) continue;
      // A repeat or skip can end in the same word. Let the normal passage scorer resolve it.
      for (int other = nearbyStart; other <= high; other++) {
        if (other != end && words.get(other).text.startsWith(tail)) return -1;
      }
      return end;
    }
    return -1;
  }

  // A decoder loop or clipped word can spoil the end of an otherwise correct window.
  // Only credit an exact run that connects directly to the last accepted word.
  private int continueFromAnchor(List<String> query, int previous, int low, int high) {
    if (previous < 0) return -1;
    int best = -1;
    for (int anchor = previous; anchor <= previous + 1 && anchor <= high; anchor++) {
      for (int j = 0; j < query.size(); j++) {
        if (!words.get(anchor).text.equals(query.get(j))) continue;
        int left = 0, right = 1;
        while (left < j
            && anchor - left > low
            && words.get(anchor - left - 1).text.equals(query.get(j - left - 1))) left++;
        while (j + right < query.size()
            && anchor + right <= high
            && words.get(anchor + right).text.equals(query.get(j + right))) right++;
        int end = anchor + right - 1;
        if (left + right >= 3 && end > previous) best = Math.max(best, end);
      }
    }
    return best;
  }
}
