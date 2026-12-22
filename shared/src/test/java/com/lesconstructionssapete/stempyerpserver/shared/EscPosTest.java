package com.lesconstructionssapete.stempyerpserver.shared;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayOutputStream;

import org.junit.jupiter.api.Test;

/** The bytes of an ESC/POS job (docs/ARCHITECTURE.md §33.14). */
class EscPosTest {

  private static final int ESC = 0x1B, GS = 0x1D, LF = 0x0A;
  private static final int[] START = { ESC, '@', ESC, 't', 16 };

  @Test
  void aJobResetsThePrinterAndPicksWindows1252() {
    assertArrayEquals(bytes(START, text("Reçu à l'été"), new int[] { LF }), EscPos.start()
        .line("Reçu à l'été", false, false).bytes());
    // 0xE7 is "ç" in Windows-1252
    assertArrayEquals(bytes(START, new int[] { 0xE7, LF }), EscPos.start().line("ç", false, false).bytes());
  }

  @Test
  void boldAndSizeSwitchOnlyWhenTheyChangeAndBackOffBeforeTheCut() {
    byte[] job = EscPos.start().line("A", true, false).line("B", true, true).line("C", false, true).cut().bytes();
    assertArrayEquals(bytes(START,
        new int[] { ESC, 'E', 1, 'A', LF },
        new int[] { GS, '!', 0x11, 'B', LF },
        new int[] { ESC, 'E', 0, 'C', LF },
        new int[] { GS, '!', 0, GS, 'V', 66, 0 }), job);
  }

  @Test
  void textCarriesNoCommand() {
    // an ESC in a product's name would open the drawer or cut the paper: it prints as a space
    assertArrayEquals(bytes(START, new int[] { 'a', ' ', 'p', ' ', 'b', LF }),
        EscPos.start().line("a\u001Bp\u0000b", false, false).bytes());
    // what Windows-1252 lacks prints as "?"
    assertArrayEquals(bytes(START, new int[] { '?', ' ', '?', LF }),
        EscPos.start().line("\u4E2D \uD83D\uDE00", false, false).bytes());
  }

  @Test
  void aBarcodeIsCode128CentredWithItsTextBelow() {
    // 11 characters: 35 + 121 + 20 = 176 modules; 504 dots (42 columns) give 2 dots a module
    byte[] job = EscPos.start().barcode128("0001-000001", 42 * EscPos.DOTS_PER_COLUMN).bytes();
    assertArrayEquals(bytes(START,
        new int[] { ESC, 'a', 1, GS, 'H', 2, GS, 'f', 0, GS, 'h', 80, GS, 'w', 2, GS, 'k', 73, 13, '{', 'B' },
        text("0001-000001"),
        new int[] { ESC, 'a', 0 }), job);
    // a short one on wide paper: 3 dots a module, never more
    byte[] wide = EscPos.start().barcode128("A{1", 576).bytes();
    assertArrayEquals(bytes(START,
        new int[] { ESC, 'a', 1, GS, 'H', 2, GS, 'f', 0, GS, 'h', 80, GS, 'w', 3, GS, 'k', 73, 6, '{', 'B' },
        text("A{{1"),
        new int[] { ESC, 'a', 0 }), wide);
    assertThrows(IllegalArgumentException.class, () -> EscPos.start().barcode128("é", 576));
    assertThrows(IllegalArgumentException.class, () -> EscPos.start().barcode128("", 576));
  }

  @Test
  void theDrawerKickIsAPulseOnPin2() {
    assertArrayEquals(bytes(START, new int[] { ESC, 'p', 0, 25, 250 }), EscPos.start().kickDrawer().bytes());
  }

  private static int[] text(String s) {
    return s.chars().map(c -> c == 'ç' ? 0xE7 : c == 'à' ? 0xE0 : c == 'é' ? 0xE9 : c).toArray();
  }

  private static byte[] bytes(int[]... parts) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    for (int[] part : parts) {
      for (int b : part) {
        out.write(b);
      }
    }
    return out.toByteArray();
  }
}
