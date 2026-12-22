package com.lesconstructionssapete.stempyerpserver.modules.devices;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.Charset;
import java.util.Base64;
import java.util.Map;
import java.util.function.BiFunction;

import org.junit.jupiter.api.Test;

/** The receipt printer's test page (docs/ARCHITECTURE.md §36.2). */
class WorkstationTestPageTest {

  /** "key k=v,..." so the test sees which text was asked, with which params. */
  private static final BiFunction<String, Map<String, ?>, String> LABELS = (key, params) -> params.isEmpty() ? key
      : key + " " + new java.util.TreeMap<>(params);
  private static final String KICK = "\u001Bp\u0000\u0019\u00FA";

  @Test
  void aTmT88vOnItsQueueWithoutADrawer() {
    var page = WorkstationTestPage.of("C1", ReceiptPrinterWidth.MM_80_512.columns(),
        DevicesApi.ReceiptPrinter.of("EPSON_TM_T88V", null), false, LABELS);
    assertEquals("EPSON_TM_T88V", page.printer().queue());
    assertNull(page.printer().address());
    assertEquals(42, page.columns());
    String[] lines = page.plain().split("\n");
    assertEquals(" ".repeat(16) + "t i t l e", lines[0]); // 8 large spaces: 16 columns
    assertEquals("workstation {code=C1}", lines[1]);
    assertEquals("queue {queue=EPSON_TM_T88V}", lines[2]);
    assertEquals("width {columns=42, dots=504}", lines[3]);
    assertEquals("123456789012345678901234567890123456789012", lines[6]);
    assertTrue(page.plain().endsWith("\n" + " ".repeat(12) + "*TEST-0123456789*"), page.plain());
    for (String line : lines) {
      assertTrue(line.length() <= 42, line);
    }
    String job = new String(Base64.getDecoder().decode(page.escpos()), Charset.forName("windows-1252"));
    assertTrue(job.startsWith("\u001B@\u001Bt\u0010"), job);
    assertTrue(job.contains(WorkstationTestPage.ACCENTS), "the accents in Windows-1252");
    assertTrue(job.contains("noDrawer"));
    assertFalse(job.contains(KICK));
    assertTrue(job.endsWith("\u001DV\u0042\u0000"));
  }

  @Test
  void aNetworkPrinterGetsItsPortAndTheDrawerIsKicked() {
    var page = WorkstationTestPage.of("C2", null, DevicesApi.ReceiptPrinter.of(null, "printer-1.local"), true,
        LABELS);
    assertEquals("printer-1.local:9100", page.printer().address());
    assertEquals(WorkstationTestPage.DEFAULT_COLUMNS, page.columns());
    assertTrue(page.plain().contains("\nnoWidth {columns=48}\n"), page.plain());
    String job = new String(Base64.getDecoder().decode(page.escpos()), Charset.forName("windows-1252"));
    assertTrue(job.startsWith("\u001B@\u001Bt\u0010" + KICK), job);
    assertEquals("printer-1.local:1234", DevicesApi.ReceiptPrinter.of(null, "printer-1.local:1234").address());
    assertNull(DevicesApi.ReceiptPrinter.of(null, null));
  }

  @Test
  void theRulerIsExactlyAsWideAsThePaper() {
    assertEquals("12345678901234567890123456789012", WorkstationTestPage.ruler(32));
    assertEquals(48, WorkstationTestPage.ruler(48).length());
  }
}
