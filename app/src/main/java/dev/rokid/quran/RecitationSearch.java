package dev.rokid.quran;

import java.util.List;
import java.util.stream.Collectors;

/** Search state for one microphone session. Times refer to captured voice, before decoding. */
final class RecitationSearch {
  static final long PAUSE_MS = 20_000;
  private static final List<String> TAKBIR = Mushaf.queryWords("الله أكبر");
  private static final List<String> TASMI = Mushaf.queryWords("سمع الله لمن حمده");

  private final Mushaf book;
  private final int lastFatihaWord;
  private final List<String> fatihaEnding;
  private int openingPage;
  private int manualLine = -1;
  private int position = -1;
  private long lastRecitationMs;
  private long lastSpeechMs = -1;
  private boolean newPhrase = true;

  RecitationSearch(Mushaf book, int openingPage) {
    this.book = book;
    this.openingPage = openingPage;
    lastFatihaWord = book.firstWord[2] - 1;
    fatihaEnding =
        book.words.subList(lastFatihaWord - 2, lastFatihaWord + 1).stream()
            .map(Mushaf.Word::text)
            .collect(Collectors.toList());
  }

  int position() {
    return position;
  }

  boolean awaitsPassageAfterFatiha() {
    return position == lastFatihaWord;
  }

  // A swipe selects a search window, without confirming any of its words.
  void focus(int line) {
    manualLine = line;
    openingPage = 0;
    position = -1;
    newPhrase = true;
  }

  int expectedWord() {
    return manualLine >= 0 ? book.lines.get(manualLine).firstWord() : position + 1;
  }

  void aligned(int word, long time) {
    manualLine = -1;
    openingPage = 0;
    position = word;
    lastSpeechMs = lastRecitationMs = time;
    newPhrase = false;
  }

  int heard(String text, long voiceStartMs, long voiceEndMs) {
    List<String> words = Mushaf.queryWords(text);
    // Rolling windows can contain both a movement phrase and the next recitation.
    int movementEnd = lastMovementEnd(words);
    // Prayer speech alone never changes the scope or refreshes the recitation time.
    int prefix = 0;
    while (prefix < words.size()) {
      List<String> rest = words.subList(prefix, words.size());
      if (rest.size() >= TAKBIR.size() && rest.subList(0, TAKBIR.size()).equals(TAKBIR))
        prefix += TAKBIR.size();
      else if (rest.size() >= TASMI.size() && rest.subList(0, TASMI.size()).equals(TASMI))
        prefix += TASMI.size();
      else break;
    }
    if (prefix == words.size()) {
      if (prefix > 0) newPhrase = true;
      return -1;
    }

    // Missed matches during uninterrupted recitation alone must never trigger a book search.
    boolean resumed = newPhrase || prefix > 0 || voiceStartMs - lastSpeechMs >= 2000;
    int anchor = position;
    if (resumed && voiceStartMs - lastRecitationMs >= PAUSE_MS) anchor = -1;

    // A rolling window can finish Al-Fatiha and begin the next passage in one decode.
    // Confirm the ending in the current scope before searching the following words globally.
    int ending = lastPhraseEnd(words, fatihaEnding);
    boolean afterFatiha =
        anchor == lastFatihaWord
            || (ending > 0
                && (book.locate(fatihaEnding, anchor, openingPage, manualLine) == lastFatihaWord
                    // The last printed line starts with the final two words.
                    || book.locate(
                            fatihaEnding.subList(1, fatihaEnding.size()),
                            anchor,
                            openingPage,
                            manualLine)
                        == lastFatihaWord));
    if (afterFatiha) {
      words = words.subList(ending, words.size());
      movementEnd = lastMovementEnd(words);
    }

    int searchAnchor = afterFatiha ? -1 : anchor;
    int searchPage = afterFatiha ? 0 : openingPage;
    int searchLine = afterFatiha ? -1 : manualLine;
    int found = book.locate(words, searchAnchor, searchPage, searchLine);
    if (movementEnd > 0 && !exactPassage(words, found)) {
      // The same words can occur within a verse (e.g. 9:72). Keep a complete Quran match.
      // Otherwise discard the movement phrase and old words before it in the rolling window.
      newPhrase = true;
      if (movementEnd == words.size() && !afterFatiha) return -1;
      if (voiceStartMs - lastRecitationMs >= PAUSE_MS) searchAnchor = -1;
      found =
          book.locate(
              words.subList(movementEnd, words.size()), searchAnchor, searchPage, searchLine);
    }
    if (afterFatiha) {
      // Keep the confirmed ending until a different passage has enough evidence.
      if (found <= lastFatihaWord) found = awaitsPassageAfterFatiha() ? -1 : lastFatihaWord;
    } else position = searchAnchor;
    lastSpeechMs = voiceEndMs;
    newPhrase = false;
    if (found >= 0) aligned(found, voiceEndMs);
    return found;
  }

  private static int lastMovementEnd(List<String> words) {
    return Math.max(lastPhraseEnd(words, TAKBIR), lastPhraseEnd(words, TASMI));
  }

  private boolean exactPassage(List<String> words, int end) {
    int first = end + 1 - words.size();
    if (first < 0) return false;
    for (String word : words) {
      if (!book.words.get(first++).text().equals(word)) return false;
    }
    return true;
  }

  private static int lastPhraseEnd(List<String> words, List<String> phrase) {
    int start = java.util.Collections.lastIndexOfSubList(words, phrase);
    return start < 0 ? 0 : start + phrase.size();
  }
}
