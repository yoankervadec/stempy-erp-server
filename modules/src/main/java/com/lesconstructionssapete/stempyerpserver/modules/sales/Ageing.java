package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * The ageing of open ledger amounts (docs/ARCHITECTURE.md §33.15 step 7b2),
 * pure: by due date, as of a date, in fixed buckets of days past due. A
 * credit left open (an unapplied payment) ages by its own due date, its date,
 * like any entry, so the buckets add up to the balance.
 */
public final class Ageing {

  private Ageing() {
  }

  /** Days past due: not yet due (due on the as-of date or later), 1 to 30, 31 to 60, 61 to 90, over 90. */
  public enum Bucket {
    CURRENT, DAYS_1_30, DAYS_31_60, DAYS_61_90, OVER_90
  }

  /** The bucket of an amount due on {@code dueDate}, seen on {@code asOf}. */
  public static Bucket bucket(LocalDate dueDate, LocalDate asOf) {
    long late = ChronoUnit.DAYS.between(Objects.requireNonNull(dueDate, "dueDate"),
        Objects.requireNonNull(asOf, "asOf"));
    if (late <= 0) {
      return Bucket.CURRENT;
    }
    if (late <= 30) {
      return Bucket.DAYS_1_30;
    }
    if (late <= 60) {
      return Bucket.DAYS_31_60;
    }
    return late <= 90 ? Bucket.DAYS_61_90 : Bucket.OVER_90;
  }

  /** The open amounts by bucket, and their total (the balance). Owed above zero. */
  public record Buckets(BigDecimal current, BigDecimal days1To30, BigDecimal days31To60, BigDecimal days61To90,
      BigDecimal over90, BigDecimal total) {

    public static final Buckets ZERO = new Buckets(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
        BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

    /** These with {@code amount} added to {@code bucket}. */
    public Buckets plus(Bucket bucket, BigDecimal amount) {
      return new Buckets(
          bucket == Bucket.CURRENT ? current.add(amount) : current,
          bucket == Bucket.DAYS_1_30 ? days1To30.add(amount) : days1To30,
          bucket == Bucket.DAYS_31_60 ? days31To60.add(amount) : days31To60,
          bucket == Bucket.DAYS_61_90 ? days61To90.add(amount) : days61To90,
          bucket == Bucket.OVER_90 ? over90.add(amount) : over90,
          total.add(amount));
    }

    /** These and {@code other} added bucket by bucket (a total of customers). */
    public Buckets plus(Buckets other) {
      return new Buckets(current.add(other.current), days1To30.add(other.days1To30),
          days31To60.add(other.days31To60), days61To90.add(other.days61To90), over90.add(other.over90),
          total.add(other.total));
    }

    /** Past due: every bucket but the current one. */
    public BigDecimal pastDue() {
      return total.subtract(current);
    }
  }

  /** An amount open on a date, with its due date. */
  public record Open(LocalDate dueDate, BigDecimal amount) {
  }

  /** {@code open} by bucket as of {@code asOf}. */
  public static Buckets of(Iterable<Open> open, LocalDate asOf) {
    Buckets out = Buckets.ZERO;
    for (Open o : open) {
      out = out.plus(bucket(o.dueDate(), asOf), o.amount());
    }
    return out;
  }
}
