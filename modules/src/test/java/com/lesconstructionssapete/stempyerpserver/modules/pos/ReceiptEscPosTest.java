package com.lesconstructionssapete.stempyerpserver.modules.pos;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.Base64;

import org.junit.jupiter.api.Test;

/** A receipt's layout as the printer's bytes (docs/ARCHITECTURE.md §33.14). */
class ReceiptEscPosTest {

  private static final Charset CP1252 = Charset.forName("windows-1252");
  private static final ReceiptLayout.Labels LABELS = (key, params) -> key;
  private static final byte[] START = { 0x1B, '@', 0x1B, 't', 16 };
  private static final byte[] KICK = { 0x1B, 'p', 0, 25, (byte) 250 };
  private static final byte[] CUT = { 0x1D, 'V', 66, 0 };

  @Test
  void theJobPrintsEveryElementInOrderThenCuts() {
    ReceiptLayout.Layout layout = ReceiptLayout.of(ReceiptLayoutTest.sale(ReceiptKind.RECEIPT, false), LABELS, 42);
    byte[] job = Base64.getDecoder().decode(ReceiptEscPos.of(layout, false));
    assertArrayEquals(START, Arrays.copyOf(job, START.length));
    assertArrayEquals(CUT, Arrays.copyOfRange(job, job.length - CUT.length, job.length));
    // the text, in Windows-1252, in the layout's order
    String text = new String(job, CP1252);
    int at = 0;
    for (ReceiptLayout.Element e : layout.elements()) {
      int found = text.indexOf(e.text(), at);
      assertTrue(found >= at, "missing or out of order: " + e.text());
      at = found + e.text().length();
    }
    // the receipt number as CODE128, 2 dots a module on 504 dots
    assertTrue(text.contains("\u001Dw\u0002\u001DkI\r{B0007-000001"), text);
    assertEquals(-1, indexOf(job, KICK));
  }

  @Test
  void theDrawerKickComesFirst() {
    ReceiptLayout.Layout layout = ReceiptLayout.of(ReceiptLayoutTest.sale(ReceiptKind.RECEIPT, false), LABELS, 42);
    byte[] job = Base64.getDecoder().decode(ReceiptEscPos.of(layout, true));
    assertEquals(START.length, indexOf(job, KICK));
  }

  private static int indexOf(byte[] haystack, byte[] needle) {
    outer: for (int i = 0; i + needle.length <= haystack.length; i++) {
      for (int j = 0; j < needle.length; j++) {
        if (haystack[i + j] != needle[j]) {
          continue outer;
        }
      }
      return i;
    }
    return -1;
  }
}
