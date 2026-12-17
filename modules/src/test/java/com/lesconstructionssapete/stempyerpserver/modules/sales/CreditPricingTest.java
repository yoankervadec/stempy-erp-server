package com.lesconstructionssapete.stempyerpserver.modules.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxKind;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxRateInfo;

/** CreditPricing (docs/ARCHITECTURE.md §28.7): credits of a line add up to it, to the cent, in any pieces. */
class CreditPricingTest {

  private static final TaxRateInfo GST = new TaxRateInfo("GST", "GST", TaxKind.GST, new BigDecimal("5"), false,
      new BigDecimal("100"));
  private static final TaxRateInfo QST = new TaxRateInfo("QST", "QST", TaxKind.QST, new BigDecimal("9.975"), false,
      new BigDecimal("100"));

  private static CreditPricing.Original line(String quantity, String amount, String gst, String qst) {
    return new CreditPricing.Original(1, new BigDecimal(quantity), new BigDecimal(amount), List.of(
        new CreditPricing.Share(GST, new BigDecimal(amount), new BigDecimal(gst), new BigDecimal(gst)),
        new CreditPricing.Share(QST, new BigDecimal(amount), new BigDecimal(qst), new BigDecimal(qst))),
        BigDecimal.ZERO, BigDecimal.ZERO, Map.of());
  }

  private static CreditPricing.Credit back(String quantity) {
    return new CreditPricing.Credit(1, CreditKind.RETURN, new BigDecimal(quantity), null);
  }

  @Test
  void aReturnTakesItsShareOfWhatRemainsAndTheLastTakesTheRest() {
    List<CreditPricing.Priced> p = CreditPricing.price(Map.of(1L, line("3", "9.99", "0.50", "1.00")),
        List.of(back("1"), back("1"), back("1")), 2);
    assertEquals(List.of("3.33 0.17 0.33", "3.33 0.17 0.34", "3.33 0.16 0.33"), p.stream()
        .map(x -> x.amount() + " " + x.taxes().get(0).tax() + " " + x.taxes().get(1).tax()).toList());
    assertEquals(new BigDecimal("3.3300"), p.get(0).unitPrice());
    assertNull(p.get(2).problem());
  }

  @Test
  void moreThanRemainsIsAProblem() {
    List<CreditPricing.Priced> p = CreditPricing.price(Map.of(1L, line("2", "10.00", "0.50", "1.00")),
        List.of(back("1.5"), back("1")), 2);
    assertNull(p.get(0).problem());
    assertEquals(CreditPricing.Problem.EXCEEDS_SOLD, p.get(1).problem());
    assertEquals(0, new BigDecimal("0.5").compareTo(p.get(1).remainingUnits()));
    List<CreditPricing.Priced> price = CreditPricing.price(Map.of(1L, line("2", "10.00", "0.50", "1.00")),
        List.of(new CreditPricing.Credit(1, CreditKind.PRICE, BigDecimal.ONE, new BigDecimal("10.01"))), 2);
    assertEquals(CreditPricing.Problem.EXCEEDS_LINE, price.get(0).problem());
  }

  @Test
  void aPriceCreditTakesMoneyButNoUnits() {
    List<CreditPricing.Priced> p = CreditPricing.price(Map.of(1L, line("3", "300.00", "15.00", "29.93")),
        List.of(new CreditPricing.Credit(1, CreditKind.PRICE, new BigDecimal("3"), new BigDecimal("30.00")),
            back("3")), 2);
    assertEquals(new BigDecimal("1.50"), p.get(0).taxes().get(0).tax());
    assertEquals(new BigDecimal("270.00"), p.get(1).amount(), "the return gives back what was paid, less the credit");
    assertEquals(new BigDecimal("13.50"), p.get(1).taxes().get(0).tax());
    assertEquals(new BigDecimal("26.94"), p.get(1).taxes().get(1).tax());
  }

  @Test
  void anyPiecesAddUpToTheLine() {
    Random random = new Random(42);
    for (int run = 0; run < 2000; run++) {
      int units = 1 + random.nextInt(20);
      BigDecimal amount = BigDecimal.valueOf(random.nextInt(100_000), 2);
      BigDecimal gst = amount.multiply(new BigDecimal("0.05")).setScale(2, RoundingMode.HALF_UP);
      BigDecimal qst = amount.multiply(new BigDecimal("0.09975")).setScale(2, RoundingMode.HALF_UP);
      Map<Long, CreditPricing.Original> originals = new HashMap<>();
      originals.put(1L, line(String.valueOf(units), amount.toPlainString(), gst.toPlainString(), qst.toPlainString()));
      // credit notes one after the other, each of a few pieces, what they took carried as posted
      BigDecimal unitsTaken = BigDecimal.ZERO, amountTaken = BigDecimal.ZERO, gstTaken = BigDecimal.ZERO,
          qstTaken = BigDecimal.ZERO;
      int left = units;
      while (left > 0) {
        List<CreditPricing.Credit> pieces = new ArrayList<>();
        int inNote = 1 + random.nextInt(left);
        for (int k = 0; k < inNote && left > 0; k++) {
          int q = 1 + random.nextInt(left);
          pieces.add(back(String.valueOf(q)));
          left -= q;
        }
        CreditPricing.Original o = originals.get(1L);
        for (CreditPricing.Priced p : CreditPricing.price(originals, pieces, 2)) {
          assertNull(p.problem());
          amountTaken = amountTaken.add(p.amount());
          gstTaken = gstTaken.add(p.taxes().get(0).tax());
          qstTaken = qstTaken.add(p.taxes().get(1).tax());
        }
        for (CreditPricing.Credit c : pieces) {
          unitsTaken = unitsTaken.add(c.quantity());
        }
        originals.put(1L, new CreditPricing.Original(1, o.quantity(), o.lineAmount(), o.taxes(), unitsTaken,
            amountTaken, Map.of("GST", new CreditPricing.Share(GST, BigDecimal.ZERO, gstTaken, gstTaken), "QST",
                new CreditPricing.Share(QST, BigDecimal.ZERO, qstTaken, qstTaken))));
      }
      assertEquals(0, amount.compareTo(amountTaken), "run " + run);
      assertEquals(0, gst.compareTo(gstTaken), "run " + run);
      assertEquals(0, qst.compareTo(qstTaken), "run " + run);
    }
  }
}
