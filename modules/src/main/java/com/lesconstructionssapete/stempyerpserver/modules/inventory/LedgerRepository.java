package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.EntryType;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;

/**
 * The ledger and the balances (docs/ARCHITECTURE.md §30.4): inventory_entries,
 * inventory_value_entries, inventory_balances. Raw JDBC, no rules.
 */
public class LedgerRepository {

  /**
   * A balance row, locked by the caller's transaction.
   *
   * @param reserved what the reservations at its (product, location) hold (§30.5)
   */
  public record BalanceRow(long id, long productId, long locationId, BigDecimal onHand, BigDecimal value,
      BigDecimal averageCost, BigDecimal reserved) {
  }

  /** What a posting needs of a location. */
  public record LocationRow(long id, boolean isEnabled, NegativeStockPolicy negativePolicy) {
  }

  /** An entry a return applies to: its product, quantity and the sum of its value entries. */
  public record EntryCost(long id, long productId, BigDecimal quantity, BigDecimal cost) {
  }

  /** The live locations of the company among {@code ids}, by id. */
  public Map<Long, LocationRow> locations(UnitOfWork uow, long companyId, Collection<Long> ids) {
    Map<Long, LocationRow> out = new HashMap<>();
    if (ids.isEmpty()) {
      return out;
    }
    for (Location l : Select.from(Location.DEF).where(Location.DEF.id().in(ids)).list(uow, companyId)) {
      out.put(l.id(), new LocationRow(l.id(), l.isEnabled(), l.negativePolicy()));
    }
    return out;
  }

  /** An entry of the company and what it cost. */
  public Optional<EntryCost> entryCost(UnitOfWork uow, long companyId, long entryId) {
    return Jdbc.queryFirst(uow, """
        SELECT e.id, e.product_id, e.quantity, COALESCE(SUM(v.cost_amount), 0) AS cost
        FROM inventory_entries e LEFT JOIN inventory_value_entries v ON v.entry_id = e.id
        WHERE e.id = ? AND e.company_id = ?
        GROUP BY e.id, e.product_id, e.quantity""",
        rs -> new EntryCost(rs.getLong("id"), rs.getLong("product_id"), rs.getBigDecimal("quantity"),
            rs.getBigDecimal("cost")),
        entryId, companyId);
  }

  /**
   * Locks the balance row until the transaction ends, creating it first if it
   * is missing. Call it in (product, location) order.
   *
   * An existing row is locked by a plain locking read on its unique key, a
   * record lock: an INSERT ... ON DUPLICATE KEY UPDATE on it would take
   * next-key locks, gap included, and two postings doing that on the same rows
   * can deadlock. Only a missing row goes through the insert.
   */
  public BalanceRow lockBalance(UnitOfWork uow, long companyId, long productId, long locationId, long userId,
      Instant now) {
    Optional<BalanceRow> found = findBalanceForUpdate(uow, productId, locationId);
    if (found.isPresent()) {
      return found.get();
    }
    Jdbc.update(uow, """
        INSERT INTO inventory_balances (company_id, product_id, location_id, on_hand, reserved, value, version,
          created_at, created_by, updated_at)
        VALUES (?, ?, ?, 0, 0, 0, 0, ?, ?, ?)
        ON DUPLICATE KEY UPDATE id = id""", companyId, productId, locationId, now, userId, now);
    return findBalanceForUpdate(uow, productId, locationId).orElseThrow();
  }

  private Optional<BalanceRow> findBalanceForUpdate(UnitOfWork uow, long productId, long locationId) {
    return Jdbc.queryFirst(uow, """
        SELECT id, product_id, location_id, on_hand, value, average_cost, reserved FROM inventory_balances
        WHERE product_id = ? AND location_id = ? FOR UPDATE""",
        rs -> new BalanceRow(rs.getLong("id"), rs.getLong("product_id"), rs.getLong("location_id"),
            rs.getBigDecimal("on_hand"), rs.getBigDecimal("value"), rs.getBigDecimal("average_cost"),
            rs.getBigDecimal("reserved")),
        productId, locationId);
  }

  /** The balance's reserved, set; the caller holds its lock. */
  public void setReserved(UnitOfWork uow, long balanceId, BigDecimal reserved, Instant at) {
    Jdbc.update(uow, """
        UPDATE inventory_balances SET reserved = ?, version = version + 1, updated_at = ?
        WHERE id = ?""", reserved, at, balanceId);
  }

  /** Moves the balance's reserved by {@code delta}; the caller holds its lock. */
  public void addReserved(UnitOfWork uow, long balanceId, BigDecimal delta, Instant at) {
    Jdbc.update(uow, """
        UPDATE inventory_balances SET reserved = reserved + ?, version = version + 1, updated_at = ?
        WHERE id = ?""", delta, at, balanceId);
  }

  public long insertEntry(UnitOfWork uow, long companyId, long productId, long locationId, EntryType entryType,
      BigDecimal quantity, LocalDate postingDate, String sourceType, Long sourceId, String sourceNo,
      Long sourceLineId, Long appliesToEntryId, boolean costedWhileNegative, Instant at, long userId) {
    return Jdbc.insert(uow, """
        INSERT INTO inventory_entries (company_id, product_id, location_id, entry_type, quantity, posting_date,
          source_type, source_id, source_no, source_line_id, applies_to_entry_id, costed_while_negative,
          created_at, created_by)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
        companyId, productId, locationId, entryType, quantity, postingDate, sourceType, sourceId, sourceNo,
        sourceLineId, appliesToEntryId, costedWhileNegative, at, userId);
  }

  public void insertValueEntry(UnitOfWork uow, long companyId, long entryId, ValueEntryKind kind, BigDecimal costAmount,
      LocalDate postingDate, Instant at, long userId) {
    Jdbc.update(uow, """
        INSERT INTO inventory_value_entries (company_id, entry_id, kind, cost_amount, posting_date, created_at,
          created_by)
        VALUES (?, ?, ?, ?, ?, ?, ?)""", companyId, entryId, kind, costAmount, postingDate, at, userId);
  }

  public void updateBalance(UnitOfWork uow, long balanceId, BigDecimal onHand, BigDecimal value,
      BigDecimal averageCost, Instant at) {
    Jdbc.update(uow, """
        UPDATE inventory_balances SET on_hand = ?, value = ?, average_cost = ?, version = version + 1,
          updated_at = ?
        WHERE id = ?""", onHand, value, averageCost, at, balanceId);
  }

  /** Whether the product has ever moved: its type can't change any more. */
  public boolean productHasEntries(UnitOfWork uow, long companyId, long productId) {
    return Jdbc.queryFirst(uow, "SELECT 1 FROM inventory_entries WHERE company_id = ? AND product_id = ? LIMIT 1",
        rs -> true, companyId, productId).isPresent();
  }

  /** Whether inventory points at the product: an entry, or a live product site. */
  public boolean productInUse(UnitOfWork uow, long companyId, long productId) {
    return Jdbc.queryFirst(uow, """
        SELECT 1 FROM inventory_entries WHERE company_id = ? AND product_id = ?
        UNION ALL
        SELECT 1 FROM product_sites WHERE company_id = ? AND product_id = ? AND deleted_at IS NULL
        LIMIT 1""", rs -> true, companyId, productId, companyId, productId).isPresent();
  }

  /** Whether stock ever moved at the location. */
  public boolean locationHasEntries(UnitOfWork uow, long companyId, long locationId) {
    return Jdbc.queryFirst(uow, "SELECT 1 FROM inventory_entries WHERE company_id = ? AND location_id = ? LIMIT 1",
        rs -> true, companyId, locationId).isPresent();
  }

  /** The negative stock policy of the company's live inventory setup, if it has one. */
  public Optional<NegativeStockPolicy> companyPolicy(UnitOfWork uow, long companyId) {
    return Select.from(InventorySetup.DEF).first(uow, companyId, InventorySetup.NEGATIVE_POLICY);
  }

  /** A location's own policy; null: the company's. */
  /** What is on hand of each product at each location, read without locks; absent: none ever. */
  public Map<List<Long>, BigDecimal> onHand(UnitOfWork uow, long companyId, Collection<Long> productIds,
      Collection<Long> locationIds) {
    Map<List<Long>, BigDecimal> out = new HashMap<>();
    if (productIds.isEmpty() || locationIds.isEmpty()) {
      return out;
    }
    List<Object> params = new ArrayList<>();
    params.add(companyId);
    params.addAll(productIds);
    params.addAll(locationIds);
    Jdbc.queryList(uow, "SELECT product_id, location_id, on_hand FROM inventory_balances WHERE company_id = ?"
        + " AND product_id IN (" + marks(productIds.size()) + ") AND location_id IN (" + marks(locationIds.size())
        + ")", rs -> Map.entry(List.of(rs.getLong(1), rs.getLong(2)), rs.getBigDecimal(3)), params.toArray())
        .forEach(e -> out.put(e.getKey(), e.getValue()));
    return out;
  }

  /** The value entries of these entries are carried by this GL entry. */
  public void linkJournalEntry(UnitOfWork uow, long companyId, Collection<Long> entryIds, long journalEntryId) {
    if (entryIds.isEmpty()) {
      return;
    }
    List<Object> params = new ArrayList<>();
    params.add(journalEntryId);
    params.add(companyId);
    params.addAll(entryIds);
    Jdbc.update(uow, "UPDATE inventory_value_entries SET journal_entry_id = ? WHERE company_id = ? AND entry_id IN ("
        + marks(entryIds.size()) + ")", params.toArray());
  }

  private static String marks(int n) {
    return String.join(", ", Collections.nCopies(n, "?"));
  }
}
