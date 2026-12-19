package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Insert;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;
import com.lesconstructionssapete.stempyerpserver.platform.query.Update;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/** What back-office payments write (docs/ARCHITECTURE.md §33.15 step 7): payments and their methods. No rules. */
public class PaymentRepository {

  /** A live payment method. */
  public record MethodRow(long id, String code, long glAccountId, boolean isEnabled) {
  }

  /** A payment as posting wrote it. */
  public record NewPayment(String paymentNo, long customerId, LocalDate paymentDate, long paymentMethodId,
      BigDecimal amount, String reference, String notes) {
  }

  /** A payment as reversing it needs it. */
  public record PaymentRow(long id, long version, String paymentNo, SalesPaymentStatus status, long customerId,
      LocalDate paymentDate, BigDecimal amount, long journalEntryId, long ledgerEntryId) {
  }

  public Optional<MethodRow> method(UnitOfWork uow, long companyId, long id) {
    return Select.from(PaymentMethod.DEF).where(PaymentMethod.DEF.id().eq(id)).first(uow, companyId)
        .map(m -> new MethodRow(id, PaymentMethod.CODE.get(m), PaymentMethod.GL_ACCOUNT_ID.get(m),
            Boolean.TRUE.equals(PaymentMethod.IS_ENABLED.get(m))));
  }

  public long insert(UnitOfWork uow, WriteContext ctx, NewPayment p) {
    return Insert.into(SalesPayment.DEF)
        .set(SalesPayment.PAYMENT_NO, p.paymentNo())
        .set(SalesPayment.STATUS, SalesPaymentStatus.POSTED)
        .set(SalesPayment.CUSTOMER_ID, p.customerId())
        .set(SalesPayment.PAYMENT_DATE, p.paymentDate())
        .set(SalesPayment.PAYMENT_METHOD_ID, p.paymentMethodId())
        .set(SalesPayment.AMOUNT, p.amount())
        .set(SalesPayment.REFERENCE, p.reference())
        .set(SalesPayment.NOTES, p.notes())
        .run(uow, ctx);
  }

  /**
   * The entries a payment posted, written in the transaction that inserted
   * it (they name it as their source, so they come after it). Not a change
   * of the payment: its version stays.
   */
  public void setPosting(UnitOfWork uow, long companyId, long id, long journalEntryId, long ledgerEntryId) {
    Jdbc.update(uow, "UPDATE sales_payments SET journal_entry_id = ?, ledger_entry_id = ?"
        + " WHERE company_id = ? AND id = ?", journalEntryId, ledgerEntryId, companyId, id);
  }

  /** A payment of the company, locked until the caller ends. */
  public Optional<PaymentRow> lock(UnitOfWork uow, long companyId, long id) {
    return Jdbc.queryFirst(uow, """
        SELECT id, version, payment_no, status, customer_id, payment_date, amount, journal_entry_id, ledger_entry_id
        FROM sales_payments WHERE company_id = ? AND id = ? FOR UPDATE""",
        rs -> new PaymentRow(rs.getLong("id"), rs.getLong("version"), rs.getString("payment_no"),
            SalesPaymentStatus.valueOf(rs.getString("status")), rs.getLong("customer_id"),
            rs.getObject("payment_date", LocalDate.class), rs.getBigDecimal("amount"), rs.getLong("journal_entry_id"),
            rs.getLong("ledger_entry_id")),
        companyId, id);
  }

  public void markReversed(UnitOfWork uow, WriteContext ctx, long id, LocalDate date, String reason,
      long reversalJournalEntryId) {
    Update.of(SalesPayment.DEF)
        .set(SalesPayment.STATUS, SalesPaymentStatus.REVERSED)
        .set(SalesPayment.REVERSAL_DATE, date)
        .set(SalesPayment.REVERSAL_REASON, reason)
        .set(SalesPayment.REVERSAL_JOURNAL_ENTRY_ID, reversalJournalEntryId)
        .set(SalesPayment.REVERSED_AT, ctx.now())
        .set(SalesPayment.REVERSED_BY, ctx.userId())
        .where(SalesPayment.DEF.id().eq(id))
        .run(uow, ctx);
  }
}
