package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * An activity statement's lines (docs/ARCHITECTURE.md §33.15 step 7b2), pure:
 * from the opening balance, each entry of the period in the order given, its
 * amount as a charge (owed more) or a credit (owed less), and the balance
 * after it. Every entry is shown, a reversed payment and its reversal both:
 * settling entries (applications) doesn't change a balance, so it isn't a
 * line.
 */
public final class StatementLines {

  private StatementLines() {
  }

  /** An entry as the statement needs it: the ledger's signed amount, owed above zero. */
  public record Entry(long entryId, LocalDate entryDate, LocalDate dueDate, LedgerEntryType entryType,
      String sourceNo, BigDecimal amount) {
  }

  /**
   * One line.
   *
   * @param dueDate an invoice's only; null for the others (their due date is their date)
   * @param charge  what the entry adds to the balance; null when it takes away
   * @param credit  what it takes away, above zero; null when it adds
   * @param balance the balance after it
   */
  public record Line(long entryId, LocalDate entryDate, LocalDate dueDate, LedgerEntryType entryType,
      String sourceNo, BigDecimal amount, BigDecimal charge, BigDecimal credit, BigDecimal balance) {
  }

  /** The lines, each with the balance after it; the last balance is the closing one. */
  public static List<Line> of(BigDecimal opening, List<Entry> entries) {
    List<Line> out = new ArrayList<>(entries.size());
    BigDecimal balance = opening;
    for (Entry e : entries) {
      balance = balance.add(e.amount());
      boolean charge = e.amount().signum() >= 0;
      out.add(new Line(e.entryId(), e.entryDate(), e.entryType() == LedgerEntryType.INVOICE ? e.dueDate() : null,
          e.entryType(), e.sourceNo(), e.amount(), charge ? e.amount() : null, charge ? null : e.amount().negate(),
          balance));
    }
    return out;
  }

  /** The balance after the lines: the closing one. */
  public static BigDecimal closing(BigDecimal opening, List<Line> lines) {
    return lines.isEmpty() ? opening : lines.get(lines.size() - 1).balance();
  }
}
