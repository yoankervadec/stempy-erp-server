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
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;
import com.lesconstructionssapete.stempyerpserver.platform.query.Update;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;
import com.lesconstructionssapete.stempyerpserver.shared.UnitConversion;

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

  /**
   * A journal's line as posting reads it, in line order: its quantity and
   * unit cost in its own unit, which {@code conversion} takes to the stock
   * unit (§33.17).
   */
  public record JournalLineRow(long id, long lineNo, JournalLineType lineType, long productId, long locationId,
      BigDecimal quantity, BigDecimal unitCost, UnitConversion conversion) {

    /** The quantity in the stock unit, 4 decimals. */
    public BigDecimal stockQuantity() {
      return conversion.toStock(quantity);
    }

    /** The unit cost per one of the stock unit, 6 decimals; null when the line gives none. */
    public BigDecimal stockUnitCost() {
      return unitCost == null ? null : conversion.costToStock(unitCost, COST_SCALE);
    }
  }

  /** A unit cost's decimals (inventory_journal_lines.unit_cost). */
  static final int COST_SCALE = 6;

  /** What posting writes on the header. */
  public record Posted(long id, long companyId, long version, String journalNo, BigDecimal totalValue,
      Instant postedAt, long postedBy, Long journalEntryId) {
  }

  /** The company's live setup, if it has one. */
  public Optional<Long> findSetupId(UnitOfWork uow, long companyId) {
    return Select.from(InventorySetup.DEF).first(uow, companyId, InventorySetup.DEF.id());
  }

  public Optional<PostingSetup> setup(UnitOfWork uow, long companyId) {
    return Select.from(InventorySetup.DEF).first(uow, companyId)
        .map(s -> new PostingSetup(InventorySetup.INVENTORY_ACCOUNT_ID.get(s), InventorySetup.COGS_ACCOUNT_ID.get(s),
            InventorySetup.ADJUSTMENT_ACCOUNT_ID.get(s), InventorySetup.OPENING_ACCOUNT_ID.get(s),
            categoryAccounts(uow, companyId, s.id())));
  }

  private static Map<Long, CategoryAccounts> categoryAccounts(UnitOfWork uow, long companyId, long setupId) {
    Map<Long, CategoryAccounts> out = new HashMap<>();
    for (InventoryCategoryAccount a : Select.from(InventoryCategoryAccount.DEF)
        .where(InventoryCategoryAccount.SETUP_ID.eq(setupId))
        .where(InventoryCategoryAccount.IS_ENABLED.eq(true))
        .list(uow, companyId)) {
      out.put(InventoryCategoryAccount.PRODUCT_CATEGORY_ID.get(a), new CategoryAccounts(
          InventoryCategoryAccount.INVENTORY_ACCOUNT_ID.get(a), InventoryCategoryAccount.COGS_ACCOUNT_ID.get(a),
          InventoryCategoryAccount.ADJUSTMENT_ACCOUNT_ID.get(a)));
    }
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

  public List<JournalLineRow> lines(UnitOfWork uow, long companyId, long journalId) {
    return Select.from(InventoryJournalLine.DEF)
        .where(InventoryJournalLine.JOURNAL_ID.eq(journalId))
        .orderBy(InventoryJournalLine.LINE_NO)
        .orderBy(InventoryJournalLine.DEF.id())
        .list(uow, companyId).stream()
        .map(l -> new JournalLineRow(l.id(), InventoryJournalLine.LINE_NO.get(l),
            InventoryJournalLine.LINE_TYPE.get(l), InventoryJournalLine.PRODUCT_ID.get(l),
            InventoryJournalLine.LOCATION_ID.get(l), InventoryJournalLine.QUANTITY.get(l),
            InventoryJournalLine.UNIT_COST.get(l), UnitConversion.of(InventoryJournalLine.UNIT_QUANTITY.get(l),
                InventoryJournalLine.STOCK_QUANTITY.get(l))))
        .toList();
  }

  /** The draft becomes posted; 0 when its version moved on or it is no longer a draft. */
  public int markPosted(UnitOfWork uow, Posted p) {
    return Update.of(InventoryJournal.DEF)
        .set(InventoryJournal.STATUS, JournalStatus.POSTED)
        .set(InventoryJournal.JOURNAL_NO, p.journalNo())
        .set(InventoryJournal.TOTAL_VALUE, p.totalValue())
        .set(InventoryJournal.POSTED_AT, p.postedAt())
        .set(InventoryJournal.POSTED_BY, p.postedBy())
        .set(InventoryJournal.JOURNAL_ENTRY_ID, p.journalEntryId())
        .where(InventoryJournal.DEF.id().eq(p.id()))
        .where(InventoryJournal.DEF.versionField().eq(p.version()))
        .where(InventoryJournal.STATUS.eq(JournalStatus.DRAFT))
        .run(uow, new WriteContext(p.companyId(), p.postedBy(), p.postedAt()));
  }

  public void markLinePosted(UnitOfWork uow, long lineId, BigDecimal amount, long entryId) {
    Jdbc.update(uow, "UPDATE inventory_journal_lines SET amount = ?, entry_id = ? WHERE id = ?", amount, entryId,
        lineId);
  }
}
