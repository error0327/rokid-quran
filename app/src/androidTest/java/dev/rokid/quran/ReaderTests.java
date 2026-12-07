package dev.rokid.quran;

import android.content.Context;
import android.test.InstrumentationTestCase;

public final class ReaderTests extends InstrumentationTestCase {
  public void testSensitivityConditionsAudioForRecognition() {
    for (MicSensitivity level : MicSensitivity.values()) {
      try (MicSensitivity.Detector detector = new MicSensitivity.Detector(level)) {
        short[] frame = new short[320];
        frame[0] = -200;
        detector.detect(frame);
        assertEquals(level == MicSensitivity.SUPER_HIGH ? -6400 : -200, frame[0]);
        frame[0] = Short.MIN_VALUE;
        detector.detect(frame);
        assertEquals(Short.MIN_VALUE, frame[0]);
        frame[0] = 200;
        detector.detect(frame);
        assertEquals(level == MicSensitivity.SUPER_HIGH ? 224 : 200, frame[0]);
      }
    }
  }

  public void testRoomPickupMixesDistinctChannelsAndBalancesTheWearer() {
    RoomChannels mixer = new RoomChannels();
    short[] input = new short[RoomChannels.FRAME * RoomChannels.COUNT];
    short[] mono = new short[RoomChannels.FRAME];
    assertEquals(0, mixer.mix(input, mono));
    for (int i = 0; i < mono.length; i++) {
      int base = i * RoomChannels.COUNT;
      int room = (i % 2 == 0 ? 100 : -100);
      input[base] = (short) (room * 100);
      input[base + 1] = (short) room;
      input[base + 2] = (short) -room;
      input[base + 3] = (short) (i % 4 < 2 ? 100 : -100);
    }
    assertEquals(4, mixer.mix(input, mono));
    // The inverted channel reinforces the room voice. The louder wearer gets weight 0.01.
    for (int i = 0; i < mono.length; i++) {
      assertEquals(Math.round((3 * input[i * 4 + 1] + input[i * 4 + 3]) / 3.01), mono[i]);
    }
    for (int i = 0; i < mono.length; i++)
      java.util.Arrays.fill(input, i * 4, i * 4 + 4, (short) (i % 2 == 0 ? 240 : -240));
    assertEquals(1, mixer.mix(input, mono));
    for (int i = 0; i < mono.length; i++) assertEquals(input[i * 4], mono[i]);
  }

  public void testPackagedBookIconHasTransparentCutouts() {
    Context app = getInstrumentation().getTargetContext();
    android.graphics.drawable.Drawable icon = app.getDrawable(R.drawable.ic_quran);
    android.graphics.Bitmap bitmap =
        android.graphics.Bitmap.createBitmap(48, 48, android.graphics.Bitmap.Config.ARGB_8888);
    android.graphics.Canvas canvas = new android.graphics.Canvas(bitmap);
    canvas.drawColor(android.graphics.Color.MAGENTA);
    icon.setBounds(0, 0, 48, 48);
    icon.draw(canvas);
    assertEquals(android.graphics.Color.MAGENTA, bitmap.getPixel(1, 1));
    assertEquals(android.graphics.Color.MAGENTA, bitmap.getPixel(15, 26));
    assertFalse(android.graphics.Color.MAGENTA == bitmap.getPixel(24, 25));
  }

  public void testAmbiguousRefrainHoldsUntilMoreWords() throws Exception {
    Context app = getInstrumentation().getTargetContext();
    Mushaf corpus = new Mushaf(app.getAssets());
    assertEquals(604, app.getAssets().list("pages").length);
    assertEquals(-1, corpus.locate("فبأي آلاء ربكما تكذبان", -1));
    assertEquals(-1, corpus.locate("فبأي آلاء ربك", -1));
    int distinctEnding = corpus.locate("فبأي آلاء ربك تتمارى", -1);
    assertTrue(distinctEnding >= 0);
    assertEquals(53, corpus.words.get(distinctEnding).surah());
    assertEquals(-1, corpus.locate("أولئك الذين اشتروا الضلالة بالهدى", -1));
    int hit = corpus.locate("قل هو الله أحد", -1);
    assertTrue(hit >= 0);
    assertEquals(112, corpus.words.get(hit).surah());
    assertEquals(604, corpus.words.get(hit).page());
    assertEquals(hit, corpus.locate("وهو الله أحد", -1));
    assertEquals(-1, corpus.locate("وبأي آلاء ربكما تكذبان", -1));
    int longAyah = corpus.locate("ولا يضار كاتب ولا شهيد", -1);
    assertTrue(longAyah >= 0);
    assertEquals(282, corpus.words.get(longAyah).ayah());
    assertTrue(corpus.words.get(longAyah).y() > .5f);
  }

  public void testSelectedPageAndThreePrintedLines() throws Exception {
    Mushaf book = new Mushaf(getInstrumentation().getTargetContext().getAssets());
    RecitationSearch search = new RecitationSearch(book, 48); // The whole page is 2:282.
    assertEquals(-1, search.heard("قل هو الله أحد", 0, 1200));
    assertEquals(-1, search.heard("قل هو الله أحد", 32000, 33400));
    int page = book.pageFirst[48], line = book.lineAt(page);
    int first = search.heard("إذا تداينتم بدين إلى أجل", 34000, 35000);
    assertEquals(page + 7, first);
    assertEquals(page + 8, book.lines.get(line + 1).firstWord() - 1);
    int fourth = book.lines.get(line + 3).firstWord();
    assertEquals(-1, search.heard(phrase(book, fourth, 5), 36100, 37400));
    int third = book.lines.get(line + 2).firstWord();
    assertEquals(third + 5, search.heard(phrase(book, third + 2, 4), 38000, 39000));
    assertEquals(third + 2, search.heard(phrase(book, third, 3), 39100, 40000));
    int second = book.lines.get(line + 1).firstWord();
    assertEquals(-1, search.heard(phrase(book, second, 4), 41000, 42000));
    assertEquals(fourth + 4, search.heard(phrase(book, fourth, 5), 43000, 44500));
  }

  public void testManualSearchMovesOnePrintedLineInsideSingleAyah() throws Exception {
    Mushaf book = new Mushaf(getInstrumentation().getTargetContext().getAssets());
    RecitationSearch search = new RecitationSearch(book, 0);
    int first = book.lineAt(book.pageFirst[48]); // All these lines belong to 2:282.
    int fourth = book.lines.get(first + 3).firstWord();
    search.aligned(book.pageFirst[48], 500);
    assertEquals(-1, search.heard(phrase(book, fourth, 5), 600, 1200));
    search.focus(first + 1);
    assertEquals(-1, search.position());
    assertEquals(-1, search.heard(phrase(book, book.pageFirst[48], 5), 1300, 1800));
    assertEquals(
        -1, search.heard(phrase(book, book.lines.get(first + 4).firstWord(), 5), 1900, 2400));
    assertEquals(fourth + 4, search.heard(phrase(book, fourth, 5), 2500, 3000));
    search.focus(first);
    assertEquals(
        book.pageFirst[48] + 4, search.heard(phrase(book, book.pageFirst[48], 5), 3100, 3800));
  }

  public void testManualAcousticFocusIncludesFirstWord() throws Exception {
    var assets = getInstrumentation().getTargetContext().getAssets();
    Mushaf book = new Mushaf(assets);
    RecitationSearch search = new RecitationSearch(book, 3);
    java.util.ArrayList<Integer> displayed = new java.util.ArrayList<>();
    AcousticAlignment align = new AcousticAlignment(assets, book, search, displayed::add);
    int first = book.lines.get(47).firstWord();
    assertEquals("الله", book.words.get(first).text());
    search.focus(47);
    align.anchor(1000);
    java.nio.FloatBuffer scores = java.nio.FloatBuffer.allocate(1025);
    java.util.Arrays.fill(scores.array(), -20f);
    scores.put(59, 0f); // ▁الله
    align.frame(scores, 0, 920);
    assertEquals(-1, search.position());
    scores.put(59, -20f).put(1024, 0f);
    align.frame(scores, 0, 1000);
    scores.put(1024, -20f).put(59, 0f);
    align.frame(scores, 0, 1080);
    assertEquals(java.util.List.of(first), displayed);
    assertEquals(first + 1, search.expectedWord());
  }

  private static String phrase(Mushaf book, int start, int count) {
    java.util.StringJoiner words = new java.util.StringJoiner(" ");
    for (int i = start; i < start + count; i++) words.add(book.words.get(i).text());
    return words.toString();
  }

  public void testAcousticEvidenceAfterWhisperLock() throws Exception {
    var assets = getInstrumentation().getTargetContext().getAssets();
    Mushaf book = new Mushaf(assets);
    RecitationSearch search = new RecitationSearch(book, 604);
    int lock = search.heard("قل هو الله أحد", 0, 1000);
    assertTrue(lock >= 0);
    java.util.ArrayList<Integer> displayed = new java.util.ArrayList<>();
    AcousticAlignment align = new AcousticAlignment(assets, book, search, displayed::add);
    align.anchor(1000);
    // Token IDs in the pinned vocabulary. A replayed pre-lock word, silence and
    // an isolated word from further ahead must all leave the reading row alone.
    java.nio.FloatBuffer scores = java.nio.FloatBuffer.allocate(1025);
    java.util.Arrays.fill(scores.array(), -20f);
    scores.put(59, 0f); // ▁الله
    align.frame(scores, 0, 900);
    scores.put(59, -20f).put(1024, 0f);
    align.frame(scores, 0, 1100);
    scores.put(1024, -20f).put(245, 0f); // ▁رب
    align.frame(scores, 0, 1200);
    assertTrue(displayed.isEmpty());
    scores.put(245, -20f).put(59, 0f);
    align.frame(scores, 0, 1400);
    assertEquals(java.util.List.of(lock + 1), displayed);
    align.frame(scores, 0, 1480);
    assertEquals(1, displayed.size());
  }

  public void testQuietWordNeedsItsBoundaryAndAConfirmedNeighbourForASkip() throws Exception {
    var assets = getInstrumentation().getTargetContext().getAssets();
    Mushaf book = new Mushaf(assets);
    int trade = book.pageFirst[4] - 4; // 2:16, eighth word, تجارتهم
    for (int anchor : new int[] {trade - 1, trade - 3}) {
      RecitationSearch search = new RecitationSearch(book, 3);
      search.aligned(anchor, 1000);
      AcousticAlignment align = new AcousticAlignment(assets, book, search, word -> {});
      align.anchor(1000);
      java.nio.FloatBuffer scores = java.nio.FloatBuffer.allocate(1025);
      int time = 1000;
      // The room model can emit تجرتهم, omitting the sustained alif.
      for (int symbol : new int[] {11, 38, 17, 5, 640, 169}) {
        assertEquals(anchor, search.position());
        java.util.Arrays.fill(scores.array(), -20f);
        scores.put(symbol, 0f);
        align.frame(scores, 0, time += 80);
      }
      assertEquals(anchor == trade - 1 ? trade : anchor, search.position());
    }
  }

  public void testPrayerPauseUsesCapturedRecitationTime() throws Exception {
    Mushaf book = new Mushaf(getInstrumentation().getTargetContext().getAssets());
    RecitationSearch search = new RecitationSearch(book, 604);
    int place = search.heard("قل هو الله أحد", 0, 1000);
    assertEquals(112, book.words.get(place).surah());
    assertEquals(-1, search.heard("اللَّهُ أَكْبَرُ", 12000, 13000));
    assertEquals(-1, search.heard("سَمِعَ اللَّهُ لِمَنْ حَمِدَهُ", 18000, 19100));
    assertEquals(-1, search.heard("إياك نعبد وإياك نستعين", 20999, 21900));
    assertEquals(place, search.position());
    assertEquals(-1, search.heard("الله أكبر الله أكبر", 22000, 23000));
    int resumed = search.heard("الله أكبر إياك نعبد وإياك نستعين", 23500, 24800);
    assertTrue("A new passage can match after a pause of 20 seconds or more", resumed >= 0);
    assertEquals(1, book.words.get(resumed).surah());
    assertEquals(-1, search.heard("قل هو الله أحد", 24900, 26000));
    // Exactly 20 seconds after the last recitation, with an intervening movement phrase.
    assertEquals(-1, search.heard("سمع الله لمن حمده", 42500, 44000));
    assertEquals(place, search.heard("قل هو الله أحد", 44800, 45500));
    for (int ms = 45600; ms < 75000; ms += 500)
      assertEquals(-1, search.heard("إياك نعبد وإياك نستعين", ms, ms + 480));
    assertEquals(place, search.position());

    RecitationSearch verse = new RecitationSearch(book, 0);
    int inside = verse.heard("ورضوان من الله أكبر", 0, 2000);
    assertEquals(9, book.words.get(inside).surah());
    assertEquals(72, book.words.get(inside).ayah());
  }

  public void testCompletedFatihaAllowsOneNewPassageBeforeThePauseThreshold() throws Exception {
    Mushaf book = new Mushaf(getInstrumentation().getTargetContext().getAssets());
    RecitationSearch search = new RecitationSearch(book, 1);
    String ending = "غير المغضوب عليهم ولا الضالين";
    String midSurah = "من ذا الذي يشفع عنده إلا بإذنه";
    int penultimate = book.firstWord[2] - 2;
    int lastFatihaWord = penultimate + 1;

    assertEquals(penultimate, search.heard("غير المغضوب عليهم ولا", 0, 2000));
    assertEquals(-1, search.heard(midSurah, 2200, 3800));
    assertEquals(lastFatihaWord, search.heard(ending, 4000, 5900));
    assertEquals(-1, search.heard(ending, 5800, 6500));
    assertEquals(-1, search.heard("فبأي آلاء ربكما تكذبان", 6800, 8200));
    assertEquals(lastFatihaWord, search.position());

    int nextPassage = search.heard(midSurah, 8300, 10000);
    assertTrue(nextPassage >= 0);
    assertEquals(2, book.words.get(nextPassage).surah());
    assertEquals(255, book.words.get(nextPassage).ayah());
    assertEquals(-1, search.heard("قل هو الله أحد", 10500, 12100));
    assertEquals(nextPassage, search.position());

    assertEquals(lastFatihaWord, search.heard(ending, 36000, 38000));
    int secondPassage = search.heard("قل هو الله أحد", 39000, 40300);
    assertTrue(secondPassage >= 0);
    assertEquals(112, book.words.get(secondPassage).surah());
  }

  public void testFatihaAndNextPassageCanShareATranscript() throws Exception {
    Mushaf book = new Mushaf(getInstrumentation().getTargetContext().getAssets());
    RecitationSearch search = new RecitationSearch(book, 1);
    int lastFatihaWord = book.firstWord[2] - 1;
    int nearEnd = search.heard("صراط الذين أنعمت عليهم", 0, 2000);
    assertEquals(lastFatihaWord - 5, nearEnd);

    int nextPassage =
        search.heard("غير المغضوب عليهم ولا الضالين آمين قل هو الله أحد", 2100, 5500);
    assertTrue(nextPassage >= 0);
    assertEquals(112, book.words.get(nextPassage).surah());
  }

  public void testPrintedLinesAndPageBoundaries() throws Exception {
    Mushaf book = new Mushaf(getInstrumentation().getTargetContext().getAssets());
    int last = book.pageFirst[4] - 1;
    assertTrue(book.turnsPageAfter(last));
    assertEquals(last - 1, book.locate("فما ربحت تجارتهم وما كانوا", -1));
    assertEquals(last, book.locate("مهتدين", last - 1));
    assertEquals(-1, book.locate("مهتدين", -1));
    assertEquals(-1, book.locate("مهتدين", last - 2));
    assertEquals(last + 3, book.locate("مثلهم كمثل الذي", last - 2));
    assertEquals(last + 3, book.locate("مثلهم كمثل الذي استوق", last + 1));
    assertEquals(
        last + 11,
        book.locate("فلما أضاءت ما حوله ذهب الله فلما أضاءت ما حوله ذهب الله فلما أ", last + 5));
    assertEquals(-1, book.locate("قل هو الله أحد", last - 2));
    assertEquals(15, book.lineAt(book.pageFirst[49]) - book.lineAt(book.pageFirst[48]));
    assertEquals(0, book.lineAt(0));
    assertEquals(book.lines.size() - 1, book.lineAt(book.words.size() - 1));
    for (int page = 1; page <= 604; page++) {
      int start = book.pageFirst[page], line = book.lineAt(start);
      assertEquals(start, book.lines.get(line).firstWord());
      int end = page < 604 ? book.pageFirst[page + 1] : book.words.size();
      assertEquals(page, book.lines.get(book.lineAt(end - 1)).page());
      int lastBottom = 0;
      while (line < book.lines.size() && book.lines.get(line).page() == page) {
        Mushaf.PrintedLine row = book.lines.get(line++);
        assertTrue(row.topPx() >= lastBottom && row.topPx() < row.bottomPx());
        lastBottom = row.bottomPx();
      }
    }
  }

  public void testRepeatedPhrasesAcrossTheMushafHoldOnColdStart() throws Exception {
    Mushaf book = new Mushaf(getInstrumentation().getTargetContext().getAssets());
    int checked = 0;
    for (int i = 0; i + 2 < book.words.size(); i += 43) {
      Mushaf.Word a = book.words.get(i), b = book.words.get(i + 1), c = book.words.get(i + 2);
      if (a.surah() != c.surah() || a.ayah() != c.ayah()) continue;
      for (int other : book.occurrences.get(a.text())) {
        if (other + 2 >= book.words.size()
            || (book.words.get(other).surah() == a.surah()
                && book.words.get(other).ayah() == a.ayah())) continue;
        if (book.words.get(other + 1).text().equals(b.text())
            && book.words.get(other + 2).text().equals(c.text())) {
          String phrase = a.text() + " " + b.text() + " " + c.text();
          assertEquals(phrase, -1, book.locate(phrase, -1));
          checked++;
          break;
        }
      }
    }
    assertTrue("Expected repeated phrases from throughout the printed book", checked >= 100);
  }
}
