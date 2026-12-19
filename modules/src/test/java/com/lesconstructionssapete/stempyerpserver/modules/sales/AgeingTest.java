package com.lesconstructionssapete.stempyerpserver.modules.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.modules.sales.Ageing.Bucket;
import com.lesconstructionssapete.stempyerpserver.modules.sales.Ageing.Buckets;
import com.lesconstructionssapete.stempyerpserver.modules.sales.Ageing.Open;

/** The ageing's buckets (docs/ARCHITECTURE.md §33.15 step 7b2), without a database. */
class AgeingTest {

  private static final LocalDate AS_OF = LocalDate.of(2026, 3, 31);

  private static Bucket late(int days) {
    return Ageing.bucket(AS_OF.minusDays(days), AS_OF);
  }

  @Test
  void eachBucketEndsOnItsLastDay() {
    assertEquals(Bucket.CURRENT, late(-10)); // due later
    assertEquals(Bucket.CURRENT, late(0)); // due today: not yet past due
    assertEquals(Bucket.DAYS_1_30, late(1));
    assertEquals(Bucket.DAYS_1_30, late(30));
    assertEquals(Bucket.DAYS_31_60, late(31));
    assertEquals(Bucket.DAYS_31_60, late(60));
    assertEquals(Bucket.DAYS_61_90, late(61));
    assertEquals(Bucket.DAYS_61_90, late(90));
    assertEquals(Bucket.OVER_90, late(91));
    assertEquals(Bucket.OVER_90, late(4000));
  }

  @Test
  void daysCountAcrossMonthsAndALeapDay() {
    LocalDate asOf = LocalDate.of(2028, 3, 31); // 2028 is a leap year
    assertEquals(Bucket.DAYS_31_60, Ageing.bucket(LocalDate.of(2028, 2, 29), asOf)); // 31 days
    assertEquals(Bucket.DAYS_1_30, Ageing.bucket(LocalDate.of(2028, 3, 1), asOf)); // 30 days
  }

  @Test
  void amountsAddUpByBucketAndCreditsAgeByTheirOwnDate() {
    Buckets b = Ageing.of(List.of(
        new Open(AS_OF.plusDays(5), new BigDecimal("100.00")),
        new Open(AS_OF.minusDays(10), new BigDecimal("50.00")),
        new Open(AS_OF.minusDays(10), new BigDecimal("25.00")),
        new Open(AS_OF.minusDays(45), new BigDecimal("12.34")),
        new Open(AS_OF.minusDays(75), new BigDecimal("7.00")),
        new Open(AS_OF.minusDays(120), new BigDecimal("300.00")),
        // an unapplied payment of 40 days ago: a credit in its own bucket
        new Open(AS_OF.minusDays(40), new BigDecimal("-200.00"))), AS_OF);

    assertEquals(new BigDecimal("100.00"), b.current());
    assertEquals(new BigDecimal("75.00"), b.days1To30());
    assertEquals(new BigDecimal("-187.66"), b.days31To60());
    assertEquals(new BigDecimal("7.00"), b.days61To90());
    assertEquals(new BigDecimal("300.00"), b.over90());
    assertEquals(new BigDecimal("294.34"), b.total());
    assertEquals(new BigDecimal("194.34"), b.pastDue());
  }

  @Test
  void nothingOpenIsZeroEverywhere() {
    assertEquals(Buckets.ZERO, Ageing.of(List.of(), AS_OF));
  }

  @Test
  void theBucketsAlwaysAddUpToTheBalance() {
    Random random = new Random(7);
    for (int run = 0; run < 200; run++) {
      List<Open> open = new ArrayList<>();
      BigDecimal balance = BigDecimal.ZERO;
      Buckets customers = Buckets.ZERO;
      for (int i = random.nextInt(20); i >= 0; i--) {
        BigDecimal amount = BigDecimal.valueOf(random.nextInt(200_000) - 50_000, 2);
        open.add(new Open(AS_OF.minusDays(random.nextInt(200) - 30), amount));
        balance = balance.add(amount);
      }
      Buckets b = Ageing.of(open, AS_OF);
      BigDecimal sum = b.current().add(b.days1To30()).add(b.days31To60()).add(b.days61To90()).add(b.over90());
      assertEquals(0, balance.compareTo(b.total()));
      assertEquals(0, balance.compareTo(sum));
      customers = customers.plus(b).plus(b);
      assertEquals(0, balance.add(balance).compareTo(customers.total()));
    }
  }
}
