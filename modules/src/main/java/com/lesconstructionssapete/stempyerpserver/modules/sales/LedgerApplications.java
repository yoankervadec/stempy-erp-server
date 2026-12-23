package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;

/**
 * What applying a customer ledger entry settles (docs/ARCHITECTURE.md §33.15
 * step 7), worked out before anything is written. Pure. An entry settles
 * entries of the same customer open the other way (a payment, below zero,
 * settles invoices, above zero), each by at most what both still have open.
 */
public final class LedgerApplications {

  private LedgerApplications() {
  }

  /** An entry as applying sees it: {@code open} signed as its amount. */
  public record Open(long id, long customerId, LedgerEntryType type, LocalDate dueDate, BigDecimal open) {
  }

  /** One application asked for: the entry to settle and how much (above zero). Either may be missing. */
  public record Ask(Long entryId, BigDecimal amount) {
  }

  /** What one application settles of {@code target}, above zero. */
  public record Applied(long target, BigDecimal amount) {
  }

  /**
   * The default (§33.15 step 7): the oldest due date first (then the oldest
   * entry), each target settled as far as the source still has open; what is
   * left stays open on the source. {@code candidates} may hold anything: only
   * the customer's entries open the other way are taken.
   */
  public static List<Applied> oldestFirst(Open source, List<Open> candidates) {
    BigDecimal left = source.open().abs();
    List<Applied> out = new ArrayList<>();
    List<Open> sorted = candidates.stream().filter(c -> settles(source, c))
        .sorted(Comparator.comparing(Open::dueDate).thenComparingLong(Open::id)).toList();
    for (Open target : sorted) {
      if (left.signum() == 0) {
        break;
      }
      BigDecimal amount = left.min(target.open().abs());
      out.add(new Applied(target.id(), amount));
      left = left.subtract(amount);
    }
    return out;
  }

  /**
   * The applications the user listed, checked; problems are added to
   * {@code v} on {@code path[i].entryId} / {@code path[i].amount}, and the
   * total on {@code path} (at most one per field, as always). Nothing is
   * returned when anything is wrong.
   *
   * @param targets   the entries the asks name that exist in the company, by id
   * @param decimals  the base currency's
   */
  public static List<Applied> asked(Open source, List<Ask> asks, Map<Long, Open> targets, int decimals, String path,
      Validation v) {
    List<Applied> out = new ArrayList<>();
    Set<Long> seen = new HashSet<>();
    BigDecimal total = BigDecimal.ZERO;
    boolean ok = true;
    for (int i = 0; i < asks.size(); i++) {
      Ask ask = asks.get(i);
      String at = path + "[" + i + "].";
      Open target = ask.entryId() == null ? null : targets.get(ask.entryId());
      if (ask.entryId() == null) {
        ok = fail(v, at + "entryId", "REQUIRED", "is required", Map.of());
      } else if (target == null || target.customerId() != source.customerId()) {
        ok = fail(v, at + "entryId", target == null ? "INVALID_REFERENCE" : "ENTRY_OTHER_CUSTOMER",
            target == null ? "no such ledger entry" : "the entry is another customer's", Map.of());
      } else if (!seen.add(target.id())) {
        ok = fail(v, at + "entryId", "APPLIED_TWICE", "the entry is listed twice", Map.of());
      } else if (!settles(source, target)) {
        ok = fail(v, at + "entryId", "NOTHING_TO_SETTLE",
            "the entry has nothing open the other way to settle", Map.of());
      }
      BigDecimal amount = ask.amount();
      if (amount == null) {
        ok = fail(v, at + "amount", "REQUIRED", "is required", Map.of());
      } else if (amount.signum() <= 0) {
        BigDecimal min = BigDecimal.ONE.movePointLeft(decimals);
        ok = fail(v, at + "amount", "TOO_SMALL", "must be at least " + min.toPlainString(),
            Map.of("min", min.toPlainString()));
      } else if (amount.stripTrailingZeros().scale() > decimals) {
        ok = fail(v, at + "amount", "TOO_MANY_DECIMALS", "must have at most " + decimals + " decimals",
            Map.of("scale", decimals));
      } else if (target != null && settles(source, target) && amount.compareTo(target.open().abs()) > 0) {
        ok = fail(v, at + "amount", "OVER_OPEN_AMOUNT", "more than the entry has open",
            Validation.params("open", target.open().abs().toPlainString()));
      } else {
        total = total.add(amount);
        if (target != null) {
          out.add(new Applied(target.id(), amount));
        }
      }
    }
    if (ok && total.compareTo(source.open().abs()) > 0) {
      ok = fail(v, path, "OVER_AVAILABLE", "more than the entry applied has open",
          Validation.params("available", source.open().abs().toPlainString(), "total", total.toPlainString()));
    }
    return ok ? out : List.of();
  }

  /**
   * Whether {@code source} can settle some of {@code target}: the same
   * customer, open the other way, neither a deposit (held on its customer
   * order, applied only by its invoices, §33.15 step 9e).
   */
  public static boolean settles(Open source, Open target) {
    return source.type() != LedgerEntryType.DEPOSIT && target.type() != LedgerEntryType.DEPOSIT
        && source.id() != target.id() && source.customerId() == target.customerId()
        && source.open().signum() != 0 && target.open().signum() != 0
        && source.open().signum() != target.open().signum();
  }

  /** {@code open} once {@code amount} of it is settled: moved toward zero. */
  public static BigDecimal settled(BigDecimal open, BigDecimal amount) {
    return open.subtract(amount.multiply(BigDecimal.valueOf(open.signum())));
  }

  /** {@code open} once a settlement of {@code amount} is undone: moved away from zero, the way of {@code amount}. */
  public static BigDecimal unsettled(BigDecimal open, BigDecimal entryAmount, BigDecimal amount) {
    return open.add(amount.multiply(BigDecimal.valueOf(entryAmount.signum())));
  }

  private static boolean fail(Validation v, String field, String code, String message, Map<String, Object> params) {
    v.add(field, code, message, params);
    return false;
  }
}
