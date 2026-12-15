package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.RegisterSourceType;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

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
    return Jdbc.insert(uow, """
        INSERT INTO customer_ledger_entries (company_id, version, customer_id, entry_date, entry_type, amount,
          open_amount, source_type, source_id, source_no, customer_order_id, applied_to_entry_id, created_at,
          created_by, updated_at, updated_by)
        VALUES (?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
        e.companyId(), e.customerId(), e.entryDate(), e.type().name(), e.amount(), e.openAmount(),
        e.sourceType().name(), e.sourceId(), e.sourceNo(), e.customerOrderId(), e.appliedToEntryId(), e.at(),
        e.userId(), e.at(), e.userId());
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
    return Jdbc.queryFirst(uow, """
        SELECT id FROM customer_ledger_entries
        WHERE company_id = ? AND source_type = ? AND source_id = ? AND entry_type = ? ORDER BY id LIMIT 1""",
        rs -> rs.getLong(1), companyId, sourceType.name(), sourceId, type.name());
  }

  public void updateOpen(UnitOfWork uow, long id, BigDecimal openAmount, Instant at, long userId) {
    Jdbc.update(uow, """
        UPDATE customer_ledger_entries SET open_amount = ?, version = version + 1, updated_at = ?, updated_by = ?
        WHERE id = ?""", openAmount, at, userId, id);
  }
}
