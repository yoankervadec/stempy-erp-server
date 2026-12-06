package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class GtinTest {

  @Test
  void theCheckDigitOfEachLength() {
    assertTrue(Gtin.checkDigitValid("036000291452")); // UPC-A
    assertTrue(Gtin.checkDigitValid("0036000291452")); // its EAN-13 form
    assertTrue(Gtin.checkDigitValid("4006381333931")); // EAN-13
    assertTrue(Gtin.checkDigitValid("96385074")); // EAN-8
    assertTrue(Gtin.checkDigitValid("10036000291459")); // GTIN-14, a case
    assertFalse(Gtin.checkDigitValid("036000291453"));
    assertFalse(Gtin.checkDigitValid("4006381333930"));
  }

  @Test
  void onlyGtinLengthsArePaddedForLookup() {
    assertEquals("00036000291452", Gtin.lookupKey("036000291452"));
    assertEquals("00036000291452", Gtin.lookupKey("0036000291452"));
    assertEquals("00000096385074", Gtin.lookupKey("96385074"));
    assertEquals("12345", Gtin.lookupKey("12345"));
    assertEquals("P-000123", Gtin.lookupKey("P-000123"));
    assertFalse(Gtin.isGtin("1234567890")); // 10 digits: a code of the company's own
  }
}
