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

  public void testVoiceCenterAndPrintedPageBoundaries() throws Exception {
    Mushaf book = new Mushaf(getInstrumentation().getTargetContext().getAssets());
    int last = book.pageFirst[4] - 1; // Al-Baqarah 2:16 occupies two lines on page 3.
    int first = last - 10;
    for (int i = first; i < last; i++) {
      assertTrue(book.voiceOffset(i) > book.bottom[3] + Mushaf.PAGE_GAP);
      assertFalse(book.turnsPageAfter(i));
    }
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
    int longAyah = book.pageFirst[48] + 64; // A middle line of the page-long ayah 2:282.
    int fourthLine = book.pageFirst[48] + 27;
    assertTrue(book.voiceOffset(fourthLine) > book.top[48]);
    assertTrue(
        book.words.get(book.pageFirst[48] + 34).y() < book.voiceOffset(fourthLine) + Mushaf.WINDOW);
    assertEquals(
        book.words.get(longAyah).y(), book.voiceOffset(longAyah) + Mushaf.WINDOW * .4f, .0001f);
    assertFalse(book.turnsPageAfter(book.words.size() - 1));
    for (int p = 1; p <= 604; p++) {
      int end = p == 604 ? book.words.size() : book.pageFirst[p + 1];
      assertEquals(
          "Opening of page " + p, book.top[p], book.voiceOffset(book.pageFirst[p]), .0001f);
      if (p == 604) assertEquals(book.bottom[p], book.voiceOffset(end - 1), .0001f);
      else
        assertTrue(
            "Next page visible from page " + p,
            book.voiceOffset(end - 1) > book.bottom[p] + Mushaf.PAGE_GAP);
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
