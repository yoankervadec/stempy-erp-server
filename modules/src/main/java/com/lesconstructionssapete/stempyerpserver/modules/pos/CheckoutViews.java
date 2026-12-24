package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository.StoredPayment;

/**
 * The "checkout" of a cart's answers (docs/ARCHITECTURE.md §33.15 step 4d):
 * its payments and what they come to (Tendering). Pure. Amounts in the base
 * currency, 2 decimals.
 */
final class CheckoutViews {

  private CheckoutViews() {
  }

  record TenderRef(long id, String code, String name, TenderKind kind) {
  }

  record PaymentView(long id, int paymentNo, TenderRef tenderType, BigDecimal amount, String reference, String bank,
      String cardLast4, PaymentStatus status, String terminalMessage, long employeeId, Instant createdAt,
      Instant voidedAt) {
  }

  /**
   * @param paid    what the approved payments handed over
   * @param balance what is left to pay exactly
   * @param cashDue what is left to pay in cash, rounded to $0.05
   * @param change  the cash to hand back, once paid
   */
  record Checkout(BigDecimal total, BigDecimal paid, BigDecimal balance, BigDecimal cashDue, BigDecimal change,
      BigDecimal cashRounding, boolean settled, List<PaymentView> payments) {
  }

  static List<Tendering.Paid> approved(List<StoredPayment> payments) {
    return payments.stream().filter(p -> p.status() == PaymentStatus.APPROVED)
        .map(p -> new Tendering.Paid(p.kind() == TenderKind.CASH, p.amount())).toList();
  }

  static Checkout of(BigDecimal total, List<StoredPayment> payments) {
    Tendering.State s = Tendering.of(total, approved(payments));
    List<PaymentView> views = payments.stream().map(p -> new PaymentView(p.id(), p.paymentNo(),
        new TenderRef(p.tenderTypeId(), p.tenderCode(), p.tenderName(), p.kind()), DrawerViews.money(p.amount()),
        p.reference(), p.bank(), p.cardLast4(), p.status(), p.terminalMessage(), p.employeeId(),
        p.createdAt(), p.voidedAt())).toList();
    return new Checkout(s.total(), s.paid(), s.balance(), s.cashDue(), s.change(), s.cashRounding(), s.settled(),
        views);
  }
}
