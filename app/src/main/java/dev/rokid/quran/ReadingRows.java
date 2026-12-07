package dev.rokid.quran;

import android.content.res.AssetManager;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/** Printed artwork shown in the compact reader, including the openings between verse lines. */
final class ReadingRows {
  record Row(int page, int topPx, int bottomPx, int gapTopPx, int gapBottomPx) {
    int height() {
      return bottomPx - topPx - (gapBottomPx - gapTopPx);
    }
  }

  private final int[] verseRows;
  private final ArrayList<Row> rows;

  ReadingRows(Mushaf book, AssetManager assets) throws IOException {
    verseRows = new int[book.lines.size()];
    rows = new ArrayList<>(book.lines.size() + 114);
    try (BufferedReader openings =
        new BufferedReader(
            new InputStreamReader(assets.open("surah-openings.tsv"), StandardCharsets.US_ASCII))) {
      for (int i = 0; i < book.lines.size(); i++) {
        Mushaf.PrintedLine line = book.lines.get(i);
        int surah = book.words.get(line.firstWord()).surah();
        if (line.firstWord() == book.firstWord[surah]) {
          String[] crop = openings.readLine().split("\t");
          rows.add(
              new Row(
                  line.page(),
                  Integer.parseInt(crop[0]),
                  Integer.parseInt(crop[1]),
                  Integer.parseInt(crop[2]),
                  Integer.parseInt(crop[3])));
        }
        verseRows[i] = rows.size();
        rows.add(new Row(line.page(), line.topPx(), line.bottomPx(), 0, 0));
      }
    }
  }

  int rowAtLine(int line) {
    return verseRows[line];
  }

  int size() {
    return rows.size();
  }

  Row get(int index) {
    return rows.get(index);
  }
}
