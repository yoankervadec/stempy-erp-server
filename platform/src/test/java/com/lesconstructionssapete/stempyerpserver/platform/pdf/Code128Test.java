package com.lesconstructionssapete.stempyerpserver.platform.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.oned.Code128Reader;

class Code128Test {

  @Test
  void everySymbolIsThreeBarsOfElevenModulesAndNoneRepeats() {
    assertEquals(107, Code128.PATTERNS.length);
    Set<String> seen = new HashSet<>();
    for (int i = 0; i < 106; i++) {
      String p = Code128.PATTERNS[i];
      assertEquals(6, p.length(), "symbol " + i);
      assertEquals(11, p.chars().map(c -> c - '0').sum(), "symbol " + i);
      assertTrue(seen.add(p), "symbol " + i + " repeats");
    }
    assertEquals(13, Code128.PATTERNS[106].chars().map(c -> c - '0').sum(), "stop");
  }

  @Test
  void theCheckSymbolIsTheWeightedSumModulo103() {
    // start B (104) + 'A' (33) x 1 = 137, 137 mod 103 = 34
    assertEquals(List.of(104, 33, 34, 106), Code128.symbols("A").orElseThrow());
  }

  @Test
  void aScannerReadsWhatWasEncoded() throws Exception {
    for (String text : List.of("P-000123", "1001", "Abc xyz ~!", "PRODUCT_NO-42/7", "0012345678905",
        "012345678905", "96385074", "123")) {
      assertEquals(text, decode(Code128.svg(text).orElseThrow()), text);
    }
  }

  @Test
  void digitsArePackedTwoASymbol() {
    // start C (105), 12, 34, check (105 + 12 + 34 x 2) mod 103 = 82, stop
    assertEquals(List.of(105, 12, 34, 82, 106), Code128.symbols("1234").orElseThrow());
    // an odd digit out: CODE B (100), then '5' in set B (21)
    assertEquals(List.of(105, 12, 34, 100, 21, (105 + 12 + 68 + 300 + 84) % 103, 106),
        Code128.symbols("12345").orElseThrow());
  }

  @Test
  void textOutsidePrintableAsciiHasNoBarcode() {
    assertTrue(Code128.svg("É-1").isEmpty());
    assertTrue(Code128.svg("").isEmpty());
    assertTrue(Code128.svg(null).isEmpty());
    assertTrue(Code128.svg("x".repeat(49)).isEmpty());
  }

  /** Draws the SVG's bars 3 pixels a module, 40 high, and reads them with ZXing. */
  private static String decode(String svg) throws Exception {
    Matcher box = Pattern.compile("viewBox=\"0 0 (\\d+) 1\"").matcher(svg);
    assertTrue(box.find());
    int modules = Integer.parseInt(box.group(1));
    int scale = 3;
    int width = modules * scale;
    int height = 40;
    int[] pixels = new int[width * height];
    java.util.Arrays.fill(pixels, 0xFFFFFFFF);
    Matcher rect = Pattern.compile("<rect x=\"(\\d+)\" y=\"0\" width=\"(\\d+)\"").matcher(svg);
    while (rect.find()) {
      int x = Integer.parseInt(rect.group(1)) * scale;
      int w = Integer.parseInt(rect.group(2)) * scale;
      for (int y = 0; y < height; y++) {
        for (int i = x; i < x + w; i++) {
          pixels[y * width + i] = 0xFF000000;
        }
      }
    }
    LuminanceSource source = new RGBLuminanceSource(width, height, pixels);
    return new Code128Reader().decode(new BinaryBitmap(new HybridBinarizer(source)),
        Map.of(DecodeHintType.POSSIBLE_FORMATS, List.of(BarcodeFormat.CODE_128))).getText();
  }
}
