package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

/**
 * GS1 item numbers (GTIN-8, UPC-A, EAN-13, GTIN-14) in product barcodes
 * (docs/ARCHITECTURE.md §32.8): which codes are GTINs, their check digit, and
 * the key a barcode is looked up by, the same as the column lookup_key (V32).
 */
public final class Gtin {

  private Gtin() {
  }

  /** 8, 12, 13 or 14 digits: a GTIN, whose last digit is a check digit. */
  public static boolean isGtin(String code) {
    return code != null && code.matches("[0-9]{8}|[0-9]{12,14}");
  }

  /** The GS1 check: from the right, the digits before the check weigh 3, 1, 3...; the total ends in 0. */
  public static boolean checkDigitValid(String gtin) {
    int sum = 0;
    for (int i = gtin.length() - 2, weight = 3; i >= 0; i--, weight = 4 - weight) {
      sum += (gtin.charAt(i) - '0') * weight;
    }
    return (10 - sum % 10) % 10 == gtin.charAt(gtin.length() - 1) - '0';
  }

  /** A GTIN padded to 14 digits, anything else as is: 012345678905 and 0012345678905 are one barcode. */
  public static String lookupKey(String code) {
    return isGtin(code) ? "0".repeat(14 - code.length()) + code : code;
  }
}
