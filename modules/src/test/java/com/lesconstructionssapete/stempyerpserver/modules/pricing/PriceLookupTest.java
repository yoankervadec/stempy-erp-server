package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.PriceRow;

/** The price on a day and the lowest over a range (docs/ARCHITECTURE.md §32.2, §33.10). */
class PriceLookupTest {

  private static final LocalDate D = LocalDate.of(2026, 6, 1);

  private static PriceRow row(long id, String price, int startDay, Integer endDay) {
    return new PriceRow(id, 7, new BigDecimal(price), D.plusDays(startDay), endDay == null ? null
        : D.plusDays(endDay), PriceSource.PRICE_CHANGE, null);
  }

  private static String lowest(List<PriceRow> rows, int from, int to) {
    return PriceLookup.lowest(rows, D.plusDays(from), D.plusDays(to)).orElseThrow().unitPrice().toPlainString();
  }

  @Test
  void theLowestCountsThePriceOnTheFirstDayAndEachThatTookOverInTheRange() {
    List<PriceRow> rows = List.of(row(1, "18.00", 0, 29), row(2, "15.00", 30, 49), row(3, "20.00", 50, null));
    assertEquals("15.00", lowest(rows, 10, 60), "a price that came and went in the range");
    assertEquals("18.00", lowest(rows, 10, 29), "the first day's, nothing later");
    assertEquals("15.00", lowest(rows, 40, 60), "the one on the first day, started before it");
    assertEquals("20.00", lowest(rows, 55, 60));
    assertEquals("18.00", lowest(rows, -10, 5), "before every row: the first one");
  }

  @Test
  void onATieTheLaterWinsAndNoRowsGiveNothing() {
    List<PriceRow> rows = List.of(row(1, "10.00", 0, null), row(2, "12.00", 5, null), row(3, "10.00", 8, null));
    assertEquals(3, PriceLookup.lowest(rows, D, D.plusDays(10)).orElseThrow().id());
    assertTrue(PriceLookup.lowest(List.of(), D, D.plusDays(10)).isEmpty());
  }
}
