package com.lesconstructionssapete.stempyerpserver.platform.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;

class PdfFormatsTest {

  @Test
  void aUnitPriceKeepsDecimalsBeyondTheCurrencys() {
    PdfFormats fr = new PdfFormats(Language.FR);
    assertEquals("0,045 $", fr.price(new BigDecimal("0.0450"), "CAD"));
    assertEquals("12,50 $", fr.price(new BigDecimal("12.5000"), "CAD"));
    assertEquals("0,05 $", fr.money(new BigDecimal("0.0450"), "CAD"), "an amount stays at the currency's");
    assertEquals("$0.045", new PdfFormats(Language.EN).price(new BigDecimal("0.045"), "CAD"));
  }
}
