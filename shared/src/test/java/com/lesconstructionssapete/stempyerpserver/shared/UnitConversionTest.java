package com.lesconstructionssapete.stempyerpserver.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

class UnitConversionTest {

  /** A 2x4x8: 16 FBM = 3 PC. */
  private static final UnitConversion FBM_2X4X8 = conv("16", "3");
  /** A 2x6x12: 12 LF = 1 PC. */
  private static final UnitConversion LF_2X6X12 = conv("12", "1");
  /** A bundle of 2x6x12: 1 BDL = 208 PC. */
  private static final UnitConversion BUNDLE = conv("1", "208");

  private static UnitConversion conv(String unit, String stock) {
    return new UnitConversion(new BigDecimal(unit), new BigDecimal(stock));
  }

  private static BigDecimal d(String s) {
    return new BigDecimal(s);
  }

  @Test
  void bothQuantitiesAreAboveZero() {
    assertThrows(IllegalArgumentException.class, () -> conv("0", "1"));
    assertThrows(IllegalArgumentException.class, () -> conv("1", "-1"));
    assertThrows(NullPointerException.class, () -> new UnitConversion(null, BigDecimal.ONE));
  }

  @Test
  void ofNullIsTheStockUnit() {
    assertSame(UnitConversion.ONE, UnitConversion.of(null, BigDecimal.ONE));
    assertEquals(FBM_2X4X8, UnitConversion.of(d("16"), d("3")));
  }

  @Test
  void toStockRoundsOnceToFourDecimals() {
    assertEquals(d("0.5625"), FBM_2X4X8.toStock(d("3")));
    assertEquals(d("3.0000"), FBM_2X4X8.toStock(d("16")));
    assertEquals(d("416.0000"), BUNDLE.toStock(d("2")));
    assertEquals(d("0.3333"), LF_2X6X12.toStock(d("4")));
    assertEquals(d("7.25"), UnitConversion.ONE.toStock(d("7.25"))); // the stock unit: unrounded
  }

  @Test
  void fromStock() {
    assertEquals(d("16.00"), FBM_2X4X8.fromStock(d("3"), 2));
    assertEquals(d("0.50"), BUNDLE.fromStock(d("104"), 2));
    assertEquals(d("104"), UnitConversion.ONE.fromStock(d("104"), 0));
  }

  @Test
  void priceFromThePriceUnitIsRoundedToTheCentOnce() {
    // priced per FBM, sold by the piece: 0.85 x 16 / 3 = 4.5333
    assertEquals(d("4.53"), UnitConversion.ONE.priceFrom(d("0.85"), FBM_2X4X8));
    // priced per piece, sold by the FBM: 4.53 x 3 / 16 = 0.849375
    assertEquals(d("0.85"), FBM_2X4X8.priceFrom(d("4.53"), UnitConversion.ONE));
    // priced per LF, sold by the bundle: 1.10 x 12 x 208 = 2745.60
    assertEquals(d("2745.60"), BUNDLE.priceFrom(d("1.10"), LF_2X6X12));
    // the price unit itself: as it is, not rounded
    assertEquals(d("0.8550"), FBM_2X4X8.priceFrom(d("0.8550"), FBM_2X4X8));
  }

  @Test
  void sameSizeIsNotTheSameNumbers() {
    assertTrue(conv("2", "4").sameAs(conv("1", "2")));
    assertFalse(conv("2", "4").sameAs(UnitConversion.ONE));
    assertTrue(conv("3", "3").isOne());
    assertEquals(d("1.2345"), conv("2", "2").priceFrom(d("1.2345"), UnitConversion.ONE));
  }

  @Test
  void costFromStock() {
    // 2.40 a piece is 0.45 a board foot of a 2x4x8 (2.40 x 3 / 16)
    assertEquals(d("0.450000"), FBM_2X4X8.costFromStock(d("2.40"), 6));
    assertEquals(d("2.40"), UnitConversion.ONE.costFromStock(d("2.40"), 6));
  }

  @Test
  void fitsCountsDecimalsWithoutTrailingZeros() {
    assertTrue(UnitConversion.fits(d("3.50"), 1));
    assertTrue(UnitConversion.fits(d("12.000"), 0));
    assertTrue(UnitConversion.fits(d("1E+2"), 0));
    assertFalse(UnitConversion.fits(d("8.33"), 0));
    assertFalse(UnitConversion.fits(d("1.2345"), 3));
  }
}
