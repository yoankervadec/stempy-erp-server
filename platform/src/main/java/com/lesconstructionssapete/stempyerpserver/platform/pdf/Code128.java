package com.lesconstructionssapete.stempyerpserver.platform.pdf;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Code 128 barcodes (code set B: printable ASCII) drawn as SVG, for labels a
 * scanner reads (docs/ARCHITECTURE.md §32.4, shelf labels): start B, the
 * characters, the check symbol (modulo 103), stop, and a quiet zone of 10
 * modules on each side. No library: the symbol table is the standard's.
 */
public final class Code128 {

  /** The quiet zone on each side, in modules (the standard's minimum). */
  static final int QUIET = 10;

  private static final int START_B = 104;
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

  /** The symbols of {@code text}: start B, one per character, the check, stop; empty when it can't be encoded. */
  static Optional<List<Integer>> symbols(String text) {
    if (text == null || text.isEmpty() || text.length() > MAX_LENGTH) {
      return Optional.empty();
    }
    List<Integer> out = new ArrayList<>();
    out.add(START_B);
    int check = START_B;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c < 32 || c > 126) {
        return Optional.empty();
      }
      out.add(c - 32);
      check += (c - 32) * (i + 1);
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
