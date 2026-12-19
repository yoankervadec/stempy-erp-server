package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.RegisterSourceType;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Insert;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;
import com.lesconstructionssapete.stempyerpserver.platform.query.Update;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/** What the customer ledger writes (docs/ARCHITECTURE.md §33.6): entries, and their open amounts. No rules. */
public class CustomerLedgerRepository {

  /** An entry as applying to it needs it. */
  public record OpenEntry(long id, long customerId, BigDecimal amount, BigDecimal openAmount) {
  }

  /** A new entry, as written. {@code dueDate} null: the entry date. */
  public record NewEntry(long companyId, long customerId, LocalDate entryDate, LocalDate dueDate, LedgerEntryType type,
      BigDecimal amount, BigDecimal openAmount, RegisterSourceType sourceType, long sourceId, String sourceNo,
      Long customerOrderId, Long appliedToEntryId, Instant at, long userId) {
  }

  public long insert(UnitOfWork uow, NewEntry e) {
    return Insert.into(CustomerLedgerEntry.DEF)
        .set(CustomerLedgerEntry.CUSTOMER_ID, e.customerId())
        .set(CustomerLedgerEntry.ENTRY_DATE, e.entryDate())
        .set(CustomerLedgerEntry.DUE_DATE, e.dueDate() != null ? e.dueDate() : e.entryDate())
        .set(CustomerLedgerEntry.ENTRY_TYPE, e.type())
        .set(CustomerLedgerEntry.AMOUNT, e.amount())
        .set(CustomerLedgerEntry.OPEN_AMOUNT, e.openAmount())
        .set(CustomerLedgerEntry.SOURCE_TYPE, e.sourceType())
        .set(CustomerLedgerEntry.SOURCE_ID, e.sourceId())
        .set(CustomerLedgerEntry.SOURCE_NO, e.sourceNo())
        .set(CustomerLedgerEntry.CUSTOMER_ORDER_ID, e.customerOrderId())
        .set(CustomerLedgerEntry.APPLIED_TO_ENTRY_ID, e.appliedToEntryId())
        .run(uow, new WriteContext(e.companyId(), e.userId(), e.at()));
  }

  /** An entry of the company, locked until the caller ends: two applications to it run one after the other. */
  public Optional<OpenEntry> lock(UnitOfWork uow, long companyId, long id) {
    return Jdbc.queryFirst(uow, """
        SELECT id, customer_id, amount, open_amount FROM customer_ledger_entries
        WHERE company_id = ? AND id = ? FOR UPDATE""",
        rs -> new OpenEntry(rs.getLong("id"), rs.getLong("customer_id"), rs.getBigDecimal("amount"),
            rs.getBigDecimal("open_amount")),
        companyId, id);
  }

  /** The entry a document wrote (an invoice's, a credit note's), if any. */
  public Optional<Long> findBySource(UnitOfWork uow, long companyId, RegisterSourceType sourceType, long sourceId,
      LedgerEntryType type) {
    return Select.from(CustomerLedgerEntry.DEF)
        .where(CustomerLedgerEntry.SOURCE_TYPE.eq(sourceType))
        .where(CustomerLedgerEntry.SOURCE_ID.eq(sourceId))
        .where(CustomerLedgerEntry.ENTRY_TYPE.eq(type))
        .orderBy(CustomerLedgerEntry.DEF.id())
        .first(uow, companyId, CustomerLedgerEntry.DEF.id());
  }

  /**
   * What is open on a customer's ledger (§33.15 step 7), owed above zero.
   *
   * @param overdue       what is open and owed past its due date ({@code asOf} after it; none counted without one)
   * @param oldestDueDate the oldest due date of what is owed; null when nothing is
   * @param openEntries   the entries not settled, credits included
   */
  public record Balance(BigDecimal balance, BigDecimal overdue, LocalDate oldestDueDate, long openEntries) {
  }

  /**
   * @param current a locking read (FOR SHARE): the latest committed rows, not
   *                the transaction's snapshot, as a credit check that waited
   *                for the customer's lock needs
   */
  public Balance balance(UnitOfWork uow, long companyId, long customerId, LocalDate asOf, boolean current) {
    return Jdbc.queryFirst(uow, """
        SELECT COALESCE(SUM(open_amount), 0),
               COALESCE(SUM(CASE WHEN open_amount > 0 AND due_date < ? THEN open_amount END), 0),
               MIN(CASE WHEN open_amount > 0 THEN due_date END), COUNT(*)
        FROM customer_ledger_entries
        WHERE company_id = ? AND customer_id = ? AND open_amount <> 0""" + (current ? " FOR SHARE" : ""),
        rs -> new Balance(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getObject(3, LocalDate.class), rs.getLong(4)),
        asOf, companyId, customerId).orElseThrow();
  }

  public void updateOpen(UnitOfWork uow, WriteContext ctx, long id, BigDecimal openAmount) {
    Update.of(CustomerLedgerEntry.DEF)
        .set(CustomerLedgerEntry.OPEN_AMOUNT, openAmount)
        .where(CustomerLedgerEntry.DEF.id().eq(id))
        .run(uow, ctx);
  }
}
