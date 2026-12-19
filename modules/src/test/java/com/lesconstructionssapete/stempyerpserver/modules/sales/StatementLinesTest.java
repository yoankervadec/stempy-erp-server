package com.lesconstructionssapete.stempyerpserver.modules.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.modules.sales.StatementLines.Entry;
import com.lesconstructionssapete.stempyerpserver.modules.sales.StatementLines.Line;

/** An activity statement's lines and running balance (docs/ARCHITECTURE.md §33.15 step 7b2), without a database. */
class StatementLinesTest {

  private static final LocalDate D1 = LocalDate.of(2026, 11, 3);
  private static final LocalDate D2 = LocalDate.of(2026, 11, 10);
  private static final LocalDate DUE = LocalDate.of(2026, 12, 3);

  private static Entry entry(long id, LocalDate date, LedgerEntryType type, String no, String amount) {
    return new Entry(id, date, type == LedgerEntryType.INVOICE ? DUE : date, type, no, new BigDecimal(amount));
  }

  @Test
  void eachLineCarriesTheBalanceAfterIt() {
    List<Line> lines = StatementLines.of(new BigDecimal("50.00"), List.of(
        entry(1, D1, LedgerEntryType.INVOICE, "INV-000001", "229.95"),
        entry(2, D1, LedgerEntryType.CREDIT_NOTE, "CN-000001", "-29.95"),
        entry(3, D2, LedgerEntryType.PAYMENT, "PAY-000001", "-400.00")));

    assertEquals(3, lines.size());
    Line invoice = lines.get(0);
    assertEquals(new BigDecimal("229.95"), invoice.charge());
    assertNull(invoice.credit());
    assertEquals(new BigDecimal("279.95"), invoice.balance());
    assertEquals(DUE, invoice.dueDate());
    Line credit = lines.get(1);
    assertNull(credit.charge());
    assertEquals(new BigDecimal("29.95"), credit.credit()); // a credit shows above zero
    assertEquals(new BigDecimal("250.00"), credit.balance());
    assertNull(credit.dueDate()); // only an invoice shows its due date
    assertEquals(new BigDecimal("-150.00"), lines.get(2).balance()); // overpaid: a credit on the account
    assertEquals(new BigDecimal("-150.00"), StatementLines.closing(new BigDecimal("50.00"), lines));
  }

  @Test
  void aReversedPaymentAndItsReversalAreBothShownAndCancelOut() {
    List<Line> lines = StatementLines.of(new BigDecimal("114.98"), List.of(
        entry(4, D1, LedgerEntryType.PAYMENT, "PAY-000002", "-114.98"),
        entry(5, D2, LedgerEntryType.PAYMENT_REVERSAL, "PAY-000002", "114.98")));

    assertEquals(2, lines.size());
    assertEquals(new BigDecimal("0.00"), lines.get(0).balance());
    assertEquals(new BigDecimal("114.98"), lines.get(1).charge());
    assertEquals("PAY-000002", lines.get(1).sourceNo());
    assertEquals(new BigDecimal("114.98"), lines.get(1).balance());
  }

  @Test
  void noActivityClosesAtTheOpeningBalance() {
    BigDecimal opening = new BigDecimal("12.34");
    List<Line> lines = StatementLines.of(opening, List.of());
    assertEquals(List.of(), lines);
    assertEquals(opening, StatementLines.closing(opening, lines));
  }

  @Test
  void aZeroAmountIsAChargeOfZero() {
    Line l = StatementLines.of(BigDecimal.ZERO, List.of(entry(6, D1, LedgerEntryType.REFUND, "R-1", "0.00")))
        .get(0);
    assertEquals(new BigDecimal("0.00"), l.charge());
    assertNull(l.credit());
  }
}
