package dev.rokid.quran;

import android.content.Context;
import android.test.InstrumentationTestCase;

public final class ReaderTests extends InstrumentationTestCase {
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
    assertEquals(-1, corpus.locate("أولئك الذين اشتروا الضلالة بالهدى", -1));
    int hit = corpus.locate("قل هو الله أحد", -1);
    assertTrue(hit >= 0);
    assertEquals(112, corpus.words.get(hit).surah());
    assertEquals(604, corpus.words.get(hit).page());
    int longAyah = corpus.locate("ولا يضار كاتب ولا شهيد", -1);
    assertTrue(longAyah >= 0);
    assertEquals(282, corpus.words.get(longAyah).ayah());
    assertTrue(corpus.words.get(longAyah).y() > .5f);
  }

  public void testVoiceCenterAndPrintedPageBoundaries() throws Exception {
    Mushaf book = new Mushaf(getInstrumentation().getTargetContext().getAssets());
    int last = book.pageFirst[4] - 1; // Al-Baqarah 2:16 occupies two lines on page 3.
    int first = last - 10;
    float middle = (book.words.get(first).y() + book.words.get(last).y()) / 2;
    for (int i = first; i < last; i++) {
      assertEquals(middle, book.voiceOffset(i) + Mushaf.WINDOW / 2, .0001f);
      assertFalse(book.turnsPageAfter(i));
    }
    assertTrue(book.turnsPageAfter(last));
    assertEquals(last - 1, book.locate("فما ربحت تجارتهم وما كانوا", -1));
    assertEquals(last, book.locate("مهتدين", last - 1));
    assertEquals(-1, book.locate("مهتدين", -1));
    assertEquals(-1, book.locate("مهتدين", last - 2));
    int longAyah = book.locate("ولا يضار كاتب ولا شهيد", -1);
    assertEquals(
        book.words.get(longAyah).y(), book.voiceOffset(longAyah) + Mushaf.WINDOW / 2, .0001f);
    assertFalse(book.turnsPageAfter(book.words.size() - 1));
  }
}
