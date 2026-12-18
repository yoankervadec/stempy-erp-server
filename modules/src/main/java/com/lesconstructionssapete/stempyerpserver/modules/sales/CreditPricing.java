package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxRateInfo;

/**
 * What a credit note's credited lines come to (docs/ARCHITECTURE.md §28.7,
 * §33.10), from the invoice lines they credit and what posted credit notes
 * already took from them. Pure: the caller loads the lines and their tax
 * snapshots (§19) under the credited invoice's lock when posting.
 *
 * <ul>
 * <li>What remains of a line: its units less those its RETURN credits took;
 * its amount less every credit's; each of its taxes, by rate, less every
 * credit's.</li>
 * <li>A RETURN of q units: q / the units remaining of the amount remaining,
 * rounded; the last units take exactly what remains, so a line returned in
 * full, in one go or several, nets to zero to the cent. Its unit price is
 * the amount remaining over the units remaining, to 4 decimals.</li>
 * <li>A PRICE credit: its amount as given, no units. Or, down to a unit
 * price (a POS price adjustment, §33.10): what remains less the units
 * remaining at that price, rounded, nothing when that isn't above zero; its
 * unit price is then what remained per unit.</li>
 * <li>The taxes of either: each rate's remaining base, tax and recoverable
 * part, in the proportion of the credit's amount to the amount remaining,
 * rounded; all of it when the credit takes all that remains.</li>
 * </ul>
 * Credits are taken in order, each from what the ones before it left, so
 * two lines of one credit note crediting the same line add up as one would.
 */
public final class CreditPricing {

  private CreditPricing() {
  }

  /** One rate on one line: its base, tax and recoverable part, signed as the line. */
  public record Share(TaxRateInfo rate, BigDecimal base, BigDecimal tax, BigDecimal recoverable) {
  }

  /**
   * An invoice line as a credit sees it.
   *
   * @param quantity       the units sold
   * @param lineAmount     what they came to, after every discount
   * @param taxes          its snapshot, one per rate
   * @param unitsCredited  the units its posted RETURN credits took
   * @param amountCredited the amount every posted credit of it took
   * @param taxesCredited  the taxes they took, by rate code
   */
  public record Original(long lineId, BigDecimal quantity, BigDecimal lineAmount, List<Share> taxes,
      BigDecimal unitsCredited, BigDecimal amountCredited, Map<String, Share> taxesCredited) {

    public Original {
      taxes = List.copyOf(taxes);
      taxesCredited = Map.copyOf(taxesCredited);
    }

    public BigDecimal remainingUnits() {
      return quantity.subtract(unitsCredited);
    }

    public BigDecimal remainingAmount() {
      return lineAmount.subtract(amountCredited);
    }
  }

  /**
   * A credit asked of a line: RETURN of {@code quantity} units, or PRICE of
   * {@code amount} (ignored for a RETURN), or PRICE down to
   * {@code toUnitPrice} (then {@code amount} is ignored).
   */
  public record Credit(long lineId, CreditKind kind, BigDecimal quantity, BigDecimal amount,
      BigDecimal toUnitPrice) {

    public Credit(long lineId, CreditKind kind, BigDecimal quantity, BigDecimal amount) {
      this(lineId, kind, quantity, amount, null);
    }

    /** What remains of the line brought down to {@code unitPrice} for each unit remaining. */
    public static Credit priceDownTo(long lineId, BigDecimal unitPrice) {
      return new Credit(lineId, CreditKind.PRICE, null, null, unitPrice);
    }
  }

  /** What a credit asks beyond what remains. */
  public enum Problem {
    /** A RETURN of more units than remain. */
    EXCEEDS_SOLD,
    /** A PRICE credit of more than the amount that remains. */
    EXCEEDS_LINE
  }

  /**
   * A credit priced.
   *
   * @param unitPrice       a RETURN's, or a PRICE credit down to a unit price's: the amount remaining per unit
   *                        remaining; null for another PRICE credit
   * @param remainingUnits  before this credit
   * @param remainingAmount before this credit
   * @param problem         null when it fits in what remains
   */
  public record Priced(BigDecimal amount, BigDecimal unitPrice, List<Share> taxes, BigDecimal remainingUnits,
      BigDecimal remainingAmount, Problem problem) {

    public Priced {
      taxes = List.copyOf(taxes);
    }

    public BigDecimal taxTotal() {
      return taxes.stream().map(Share::tax).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
  }

  /**
   * Each credit priced, in order.
   *
   * @param scale the currency's decimals (2 for CAD)
   * @throws IllegalArgumentException a credit of a line not in {@code originals}
   */
  public static List<Priced> price(Map<Long, Original> originals, List<Credit> credits, int scale) {
    Map<Long, Running> running = new HashMap<>();
    List<Priced> out = new ArrayList<>();
    for (Credit c : credits) {
      Original o = originals.get(c.lineId());
      if (o == null) {
        throw new IllegalArgumentException("No original line " + c.lineId());
      }
      Running r = running.computeIfAbsent(c.lineId(), id -> new Running(o));
      BigDecimal units = r.units();
      BigDecimal remaining = r.amount;
      BigDecimal amount;
      BigDecimal unitPrice = null;
      Problem problem = null;
      if (c.kind() == CreditKind.RETURN) {
        if (units.signum() > 0) {
          unitPrice = remaining.divide(units, 4, RoundingMode.HALF_UP);
        }
        if (units.signum() <= 0) {
          amount = BigDecimal.ZERO.setScale(scale);
        } else if (c.quantity().compareTo(units) == 0) {
          amount = remaining;
        } else {
          amount = remaining.multiply(c.quantity()).divide(units, scale, RoundingMode.HALF_UP);
        }
        if (c.quantity().compareTo(units) > 0) {
          problem = Problem.EXCEEDS_SOLD;
        }
      } else if (c.toUnitPrice() != null) {
        if (units.signum() > 0) {
          unitPrice = remaining.divide(units, 4, RoundingMode.HALF_UP);
          amount = remaining.subtract(units.multiply(c.toUnitPrice())).setScale(scale, RoundingMode.HALF_UP)
              .max(BigDecimal.ZERO.setScale(scale)).min(remaining.max(BigDecimal.ZERO));
        } else {
          amount = BigDecimal.ZERO.setScale(scale);
        }
      } else {
        amount = c.amount();
        if (amount.compareTo(remaining) > 0) {
          problem = Problem.EXCEEDS_LINE;
        }
      }
      List<Share> taxes = new ArrayList<>();
      for (Map.Entry<String, Share> e : r.taxes.entrySet()) {
        Share left = e.getValue();
        boolean all = amount.compareTo(remaining) == 0;
        Share share = all ? left
            : new Share(left.rate(), part(left.base(), amount, remaining, scale),
                part(left.tax(), amount, remaining, scale), part(left.recoverable(), amount, remaining, scale));
        taxes.add(share);
        e.setValue(new Share(left.rate(), left.base().subtract(share.base()), left.tax().subtract(share.tax()),
            left.recoverable().subtract(share.recoverable())));
      }
      out.add(new Priced(amount, unitPrice, taxes, units, remaining, problem));
      if (c.kind() == CreditKind.RETURN) {
        r.unitsTaken = r.unitsTaken.add(c.quantity());
      }
      r.amount = remaining.subtract(amount);
    }
    return out;
  }

  /** {@code value} x amount / remaining, rounded; nothing when nothing remains. */
  private static BigDecimal part(BigDecimal value, BigDecimal amount, BigDecimal remaining, int scale) {
    if (remaining.signum() == 0) {
      return BigDecimal.ZERO.setScale(scale);
    }
    return value.multiply(amount).divide(remaining, scale, RoundingMode.HALF_UP);
  }

  /** What remains of a line while a credit note's credits are taken from it. */
  private static final class Running {
    private final Original original;
    private BigDecimal unitsTaken = BigDecimal.ZERO;
    private BigDecimal amount;
    private final Map<String, Share> taxes = new LinkedHashMap<>();

    Running(Original o) {
      this.original = o;
      this.amount = o.remainingAmount();
      for (Share s : o.taxes()) {
        Share done = o.taxesCredited().get(s.rate().code());
        taxes.put(s.rate().code(), done == null ? s
            : new Share(s.rate(), s.base().subtract(done.base()), s.tax().subtract(done.tax()),
                s.recoverable().subtract(done.recoverable())));
      }
    }

    BigDecimal units() {
      return original.remainingUnits().subtract(unitsTaken);
    }
  }
}
