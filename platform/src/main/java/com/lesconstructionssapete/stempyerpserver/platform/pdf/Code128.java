package com.lesconstructionssapete.stempyerpserver.platform.pdf;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Code 128 barcodes drawn as SVG, for labels a scanner reads
 * (docs/ARCHITECTURE.md §32.4, shelf labels): code set B for printable ASCII,
 * set C for digits; the check symbol (modulo 103), stop, and a quiet zone of
 * 10 modules on each side. No library: the symbol table is the standard's.
 */
public final class Code128 {

  /** The quiet zone on each side, in modules (the standard's minimum). */
  static final int QUIET = 10;

  private static final int START_B = 104;
  private static final int START_C = 105;
  /** In set C: the next symbol is in set B. */
  private static final int CODE_B = 100;
  private static final int STOP = 106;
  private static final int MAX_LENGTH = 48;

  /** Bar and space widths (in modules) of symbols 0 to 106; each is 11 modules, the stop 13. */
  static final String[] PATTERNS = {
      "212222", "222122", "222221", "121223", "121322", "131222", "122213", "122312", "132212", "221213",
      "221312", "231212", "112232", "122132", "122231", "113222", "123122", "123221", "223211", "221132",
      "221231", "213212", "223112", "312131", "311222", "321122", "321221", "312212", "322112", "322211",
      "212123", "212321", "232121", "111323", "131123", "131321", "112313", "132113", "132311", "211313",
      "231113", "231311", "112133", "112331", "132131", "113123", "113321", "133121", "313121", "211331",
      "231131", "213113", "213311", "213131", "311123", "311321", "331121", "312113", "312311", "332111",
      "314111", "221411", "431111", "111224", "111422", "121124", "121421", "141122", "141221", "112214",
      "112412", "122114", "122411", "142112", "142211", "241211", "221114", "413111", "241112", "134111",
      "111242", "121142", "121241", "114212", "124112", "124211", "411212", "421112", "421211", "212141",
      "214121", "412121", "111143", "111341", "131141", "114113", "114311", "411113", "411311", "113141",
      "114131", "311141", "411131", "211412", "211214", "211232", "2331112" };

  private Code128() {
  }

  /**
   * The symbols of {@code text}: a start, the data, the check, stop; empty when
   * it can't be encoded. Digits only (4 or more) use code set C, two digits a
   * symbol (an odd one out ends in set B), which halves a GTIN's width;
   * anything else set B, a character a symbol.
   */
  static Optional<List<Integer>> symbols(String text) {
    if (text == null || text.isEmpty() || text.length() > MAX_LENGTH) {
      return Optional.empty();
    }
    List<Integer> data = new ArrayList<>();
    int start;
    if (text.length() >= 4 && text.chars().allMatch(c -> c >= '0' && c <= '9')) {
      start = START_C;
      int pairs = text.length() / 2 * 2;
      for (int i = 0; i < pairs; i += 2) {
        data.add(Integer.parseInt(text.substring(i, i + 2)));
      }
      if (pairs < text.length()) {
        data.add(CODE_B);
        data.add(text.charAt(pairs) - 32);
      }
    } else {
      start = START_B;
      for (int i = 0; i < text.length(); i++) {
        char c = text.charAt(i);
        if (c < 32 || c > 126) {
          return Optional.empty();
        }
        data.add(c - 32);
      }
    }
    List<Integer> out = new ArrayList<>();
    out.add(start);
    int check = start;
    for (int i = 0; i < data.size(); i++) {
      out.add(data.get(i));
      check += data.get(i) * (i + 1);
    }
    out.add(check % 103);
    out.add(STOP);
    return Optional.of(out);
  }

  /**
   * The barcode as an SVG element scaled to its box (CSS sets its size), black
   * bars on nothing, the quiet zones included; empty when the text has a
   * character outside printable ASCII, or is empty or longer than 48.
   */
  public static Optional<String> svg(String text) {
    return symbols(text).map(symbols -> {
      StringBuilder bars = new StringBuilder();
      int x = QUIET;
      for (int symbol : symbols) {
        String widths = PATTERNS[symbol];
        for (int i = 0; i < widths.length(); i++) {
          int w = widths.charAt(i) - '0';
          if (i % 2 == 0) {
            bars.append("<rect x=\"").append(x).append("\" y=\"0\" width=\"").append(w).append("\" height=\"1\"/>");
          }
          x += w;
        }
      }
      int width = x + QUIET;
      return "<svg xmlns=\"http://www.w3.org/2000/svg\" class=\"barcode\" viewBox=\"0 0 " + width
          + " 1\" preserveAspectRatio=\"none\" shape-rendering=\"crispEdges\">" + bars + "</svg>";
    });
  }
}
