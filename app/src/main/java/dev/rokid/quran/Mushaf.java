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
  final WordInk wordInk;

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
    wordInk = new WordInk(assets, words.size());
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

  // Distance between the two bitmap origins after trimming empty margins.
  float pageStride(int page) {
    return bottom[page] + WINDOW + PAGE_GAP - top[page + 1];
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
    if (first == pageFirst[word.page] && word.y + lineHeight / 2 <= top[word.page] + WINDOW)
      return top[word.page];
    if (word.page < 604 && word.y >= bottom[word.page] + WINDOW * .45f)
      return Math.max(top[word.page], word.y - .055f);
    if ((last + 1 == words.size() || words.get(last + 1).page != word.page)
        && word.y - lineHeight / 2 >= bottom[word.page]) return bottom[word.page];
    float center = end - start + lineHeight <= WINDOW ? (start + end) / 2 : word.y;
    return clamp(word.page, center - WINDOW / 2);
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

  // After a confirmed phrase, align the newest words in a short audio window.
  // A clipped first word is common. Only the matching suffix can advance the highlight.
  int locateNearby(String transcript, int previous) {
    if (previous < 0 || previous >= words.size()) return -1;
    List<String> query = queryWords(transcript);
    if (query.isEmpty()) return -1;
    int best = -1, longest = 0;
    for (int end = previous; end < words.size() && end <= previous + 12; end++) {
      int n = 0;
      while (n < query.size()
          && n <= end
          && words.get(end - n).text.equals(query.get(query.size() - 1 - n))) n++;
      if (n > longest) {
        longest = n;
        best = end;
      } else if (n == longest) best = -1;
    }
    if (longest >= 2 && longest >= query.size() - 1) return best;
    // One clear word can advance a single step, never skip intervening words.
    if (query.size() == 1 && best == previous + 1 && query.get(0).length() >= 3) return best;
    return -1;
  }

  // Score contiguous phrases ending near exact word anchors. Only speech with a
  // distinctive lead may move the reader. Nearby repeats can use a previous lock.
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
    for (int j = 0; j < length; j++) {
      List<Integer> hits = occurrences.get(query.get(first + j));
      if (hits == null || hits.size() > 8000) continue;
      for (int hit : hits) for (int drift = -1; drift <= 1; drift++) starts.add(hit - j + drift);
    }
    int best = 0, second = 0, bestEnd = -1;
    HashMap<Integer, Integer> byEnd = new HashMap<>();
    for (int start : starts) {
      if (start < 0 || start >= words.size()) continue;
      int wi = start, matched = 0, score = 0, last = -1, letters = 0;
      for (int j = first; j < count && wi < words.size(); j++) {
        String q = query.get(j);
        if (!words.get(wi).text.equals(q)) {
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
        letters += q.length();
        score += 4;
        matched++;
        last = wi++;
      }
      if (matched < 2 || letters < 7 || matched * 3 < length * 2 || last < 0) continue;
      if (previous >= 0 && last >= previous - 5 && last <= previous + 24) score += 3;
      byEnd.merge(last, score, Math::max);
    }
    for (Map.Entry<Integer, Integer> e : byEnd.entrySet()) {
      if (e.getValue() > best) {
        best = e.getValue();
        bestEnd = e.getKey();
      }
    }
    if (bestEnd < 0) return -1;
    for (Map.Entry<Integer, Integer> e : byEnd.entrySet()) {
      // Adjacent words in the same ayah are a single passage.
      if (Math.abs(e.getKey() - bestEnd) <= 2
          && words.get(e.getKey()).surah == words.get(bestEnd).surah
          && words.get(e.getKey()).ayah == words.get(bestEnd).ayah) continue;
      second = Math.max(second, e.getValue());
    }
    return best >= 8 && best - second >= 3 ? bestEnd : -1;
  }
}
