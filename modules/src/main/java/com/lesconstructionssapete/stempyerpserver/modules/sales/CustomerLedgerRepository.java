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

  /** A new entry, as written. */
  public record NewEntry(long companyId, long customerId, LocalDate entryDate, LedgerEntryType type,
      BigDecimal amount, BigDecimal openAmount, RegisterSourceType sourceType, long sourceId, String sourceNo,
      Long customerOrderId, Long appliedToEntryId, Instant at, long userId) {
  }

  public long insert(UnitOfWork uow, NewEntry e) {
    return Insert.into(CustomerLedgerEntry.DEF)
        .set(CustomerLedgerEntry.CUSTOMER_ID, e.customerId())
        .set(CustomerLedgerEntry.ENTRY_DATE, e.entryDate())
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

  public void updateOpen(UnitOfWork uow, WriteContext ctx, long id, BigDecimal openAmount) {
    Update.of(CustomerLedgerEntry.DEF)
        .set(CustomerLedgerEntry.OPEN_AMOUNT, openAmount)
        .where(CustomerLedgerEntry.DEF.id().eq(id))
        .run(uow, ctx);
  }
}
