package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.PriceRow;

/**
 * Which dated price applies on a day (docs/ARCHITECTURE.md §32.2), pure. Among
 * the rows covering the day, the one starting last wins, then the newest (a
 * correction made the same day); a day before every row gets the first one.
 */
public final class PriceLookup {

  private static final Comparator<PriceRow> ORDER = Comparator.comparing(PriceRow::startsOn)
      .thenComparingLong(PriceRow::id);

  private PriceLookup() {
  }

  /** @param rows one product's rows of one type, in any order */
  public static Optional<PriceRow> on(List<PriceRow> rows, LocalDate date) {
    Optional<PriceRow> covering = rows.stream()
        .filter(r -> !r.startsOn().isAfter(date) && (r.endsOn() == null || !r.endsOn().isBefore(date)))
        .max(ORDER);
    return covering.isPresent() ? covering : rows.stream().min(ORDER);
  }

  /**
   * The lowest price in effect on any day from {@code from} to {@code to}
   * (§33.10, a return without a receipt): the one on {@code from}, and each
   * that took over on a later day of the range; on a tie, the later one.
   * Empty without rows.
   *
   * @param rows one product's rows of one type, in any order
   */
  public static Optional<PriceRow> lowest(List<PriceRow> rows, LocalDate from, LocalDate to) {
    Optional<PriceRow> lowest = on(rows, from);
    for (PriceRow r : rows) {
      if (r.startsOn().isAfter(from) && !r.startsOn().isAfter(to)) {
        PriceRow then = on(rows, r.startsOn()).orElseThrow();
        if (lowest.isEmpty() || then.unitPrice().compareTo(lowest.get().unitPrice()) <= 0) {
          lowest = Optional.of(then);
        }
      }
    }
    return lowest;
  }
}
