package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Entry application (docs/ARCHITECTURE.md §30.4, §33.15 step 9a1), pure: what
 * a new movement at one (product, location) takes from the entries still open
 * there. Quantities only; costing is Costing's.
 *
 * <ul>
 * <li>Outbound: takes from the open inbound entries, oldest first (posting
 * date, then id); what none covers stays open on the new entry, below zero.</li>
 * <li>Inbound: fills the open outbound entries below zero, oldest first; the
 * rest stays open on the new entry.</li>
 * </ul>
 *
 * So the open entries at a (product, location) are all of one sign, and their
 * remaining quantities sum to what is on hand there.
 */
public final class EntryApplication {

  private EntryApplication() {
  }

  /** The order entries are taken in: oldest first. */
  public static final Comparator<Open> OLDEST_FIRST =
      Comparator.comparing(Open::postingDate).thenComparingLong(Open::entryId);

  /** An open entry: {@code remaining} signed, never zero. */
  public record Open(long entryId, LocalDate postingDate, BigDecimal remaining) {

    public Open {
      Objects.requireNonNull(postingDate, "postingDate");
      if (remaining.signum() == 0) {
        throw new IllegalArgumentException("an open entry has something open");
      }
    }
  }

  /** What the new entry took from (or gave to) one open entry: {@code quantity} above zero. */
  public record Applied(long entryId, BigDecimal quantity) {
  }

  /**
   * @param applied   the open entries it applied to, in order
   * @param remaining what stays open of the new entry, signed (0: closed)
   * @param changed   the open entries it touched, with what each has left (0:
   *                  now closed), in order
   */
  public record Result(List<Applied> applied, BigDecimal remaining, List<Changed> changed) {

    public Result {
      applied = List.copyOf(applied);
      changed = List.copyOf(changed);
    }
  }

  /** @param remaining signed, 0 when the entry closed */
  public record Changed(long entryId, BigDecimal remaining) {
  }

  /**
   * Applies a movement of {@code quantity} (signed, not zero) to the open
   * entries, which are taken oldest first whatever their order in the list.
   */
  public static Result apply(List<Open> open, BigDecimal quantity) {
    if (quantity.signum() == 0) {
      throw new IllegalArgumentException("a movement moves something");
    }
    List<Open> sorted = new ArrayList<>(open);
    sorted.sort(OLDEST_FIRST);
    BigDecimal left = quantity.abs();
    List<Applied> applied = new ArrayList<>();
    List<Changed> changed = new ArrayList<>();
    for (Open o : sorted) {
      if (left.signum() == 0) {
        break;
      }
      // only entries of the other sign: an inbound movement fills what is below zero, an outbound one takes stock
      if (o.remaining().signum() == quantity.signum()) {
        continue;
      }
      BigDecimal take = left.min(o.remaining().abs());
      applied.add(new Applied(o.entryId(), take));
      BigDecimal after = o.remaining().signum() > 0 ? o.remaining().subtract(take) : o.remaining().add(take);
      changed.add(new Changed(o.entryId(), after));
      left = left.subtract(take);
    }
    return new Result(applied, quantity.signum() > 0 ? left : left.negate(), changed);
  }

  /**
   * The open entries after {@code result}: those it closed gone, those it took
   * from at what they have left, and the new entry when something of it stays
   * open.
   */
  public static List<Open> after(List<Open> open, Result result, long newEntryId, LocalDate postingDate) {
    List<Open> out = new ArrayList<>();
    for (Open o : open) {
      BigDecimal remaining = o.remaining();
      for (Changed c : result.changed()) {
        if (c.entryId() == o.entryId()) {
          remaining = c.remaining();
        }
      }
      if (remaining.signum() != 0) {
        out.add(new Open(o.entryId(), o.postingDate(), remaining));
      }
    }
    if (result.remaining().signum() != 0) {
      out.add(new Open(newEntryId, postingDate, result.remaining()));
    }
    out.sort(OLDEST_FIRST);
    return out;
  }
}
