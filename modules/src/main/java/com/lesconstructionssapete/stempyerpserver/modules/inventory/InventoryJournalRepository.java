package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * The inventory setup and journals beyond the document routes
 * (docs/ARCHITECTURE.md §30.8, §30.9): what posting reads and writes. Raw
 * JDBC, no rules.
 */
public class InventoryJournalRepository {

  /** A category's own accounts; null where it uses the setup's. */
  public record CategoryAccounts(Long inventoryAccountId, Long cogsAccountId, Long adjustmentAccountId) {
  }

  /** The accounts of the company's live setup (null where none is set), and the overrides by category. */
  public record PostingSetup(Long inventoryAccountId, Long cogsAccountId, Long adjustmentAccountId,
      Long openingAccountId, Map<Long, CategoryAccounts> byCategory) {
  }

  /** A journal's header as posting reads it. */
  public record JournalRow(long id, long version, JournalStatus status, LocalDate postingDate, String description) {
  }

  /** A journal's line as posting reads it, in line order. */
  public record JournalLineRow(long id, long lineNo, JournalLineType lineType, long productId, long locationId,
      BigDecimal quantity, BigDecimal unitCost) {
  }

  /** What posting writes on the header. */
  public record Posted(long id, long companyId, long version, String journalNo, BigDecimal totalValue,
      Instant postedAt, long postedBy, Long journalEntryId) {
  }

  /** The company's live setup, if it has one. */
  public Optional<Long> findSetupId(UnitOfWork uow, long companyId) {
    return Jdbc.queryFirst(uow, "SELECT id FROM inventory_setup WHERE company_id = ? AND deleted_at IS NULL",
        rs -> rs.getLong(1), companyId);
  }

  public Optional<PostingSetup> setup(UnitOfWork uow, long companyId) {
    record Row(long id, Long inventory, Long cogs, Long adjustment, Long opening) {
    }
    return Jdbc.queryFirst(uow, """
        SELECT id, inventory_account_id, cogs_account_id, adjustment_account_id, opening_account_id
        FROM inventory_setup WHERE company_id = ? AND deleted_at IS NULL""",
        rs -> new Row(rs.getLong("id"), rs.getObject("inventory_account_id", Long.class),
            rs.getObject("cogs_account_id", Long.class), rs.getObject("adjustment_account_id", Long.class),
            rs.getObject("opening_account_id", Long.class)),
        companyId).map(r -> new PostingSetup(r.inventory(), r.cogs(), r.adjustment(), r.opening(),
            categoryAccounts(uow, r.id())));
  }

  private static Map<Long, CategoryAccounts> categoryAccounts(UnitOfWork uow, long setupId) {
    Map<Long, CategoryAccounts> out = new HashMap<>();
    Jdbc.queryList(uow, """
        SELECT product_category_id, inventory_account_id, cogs_account_id, adjustment_account_id
        FROM inventory_category_accounts WHERE setup_id = ? AND deleted_at IS NULL AND is_enabled""",
        rs -> Map.entry(rs.getLong(1), new CategoryAccounts(rs.getObject(2, Long.class), rs.getObject(3, Long.class),
            rs.getObject(4, Long.class))),
        setupId).forEach(e -> out.put(e.getKey(), e.getValue()));
    return out;
  }

  /** The live journal, locked until the caller ends: two posts of one journal run one after the other. */
  public Optional<JournalRow> lockJournal(UnitOfWork uow, long companyId, long id) {
    return Jdbc.queryFirst(uow, """
        SELECT id, version, status, posting_date, description FROM inventory_journals
        WHERE id = ? AND company_id = ? AND deleted_at IS NULL FOR UPDATE""",
        rs -> new JournalRow(rs.getLong("id"), rs.getLong("version"), JournalStatus.valueOf(rs.getString("status")),
            rs.getObject("posting_date", LocalDate.class), rs.getString("description")),
        id, companyId);
  }

  public List<JournalLineRow> lines(UnitOfWork uow, long journalId) {
    return Jdbc.queryList(uow, """
        SELECT id, line_no, line_type, product_id, location_id, quantity, unit_cost FROM inventory_journal_lines
        WHERE journal_id = ? AND deleted_at IS NULL ORDER BY line_no, id""",
        rs -> new JournalLineRow(rs.getLong("id"), rs.getLong("line_no"),
            JournalLineType.valueOf(rs.getString("line_type")),
            rs.getLong("product_id"), rs.getLong("location_id"), rs.getBigDecimal("quantity"),
            rs.getBigDecimal("unit_cost")),
        journalId);
  }

  /** The draft becomes posted; 0 when its version moved on or it is no longer a draft. */
  public int markPosted(UnitOfWork uow, Posted p) {
    return Jdbc.update(uow, """
        UPDATE inventory_journals SET status = 'POSTED', journal_no = ?, total_value = ?, posted_at = ?,
          posted_by = ?, journal_entry_id = ?, updated_at = ?, updated_by = ?, version = version + 1
        WHERE id = ? AND company_id = ? AND version = ? AND status = 'DRAFT' AND deleted_at IS NULL""",
        p.journalNo(), p.totalValue(), p.postedAt(), p.postedBy(), p.journalEntryId(), p.postedAt(), p.postedBy(),
        p.id(), p.companyId(), p.version());
  }

  public void markLinePosted(UnitOfWork uow, long lineId, BigDecimal amount, long entryId) {
    Jdbc.update(uow, "UPDATE inventory_journal_lines SET amount = ?, entry_id = ? WHERE id = ?", amount, entryId,
        lineId);
  }
}
