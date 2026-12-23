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
   * @param openEntryIds the entries open at its (product, location) (§30.4)
   */
  public record BalanceRow(long id, long productId, long locationId, BigDecimal onHand, BigDecimal value,
      BigDecimal averageCost, List<Long> openEntryIds) {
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
        INSERT INTO inventory_balances (company_id, product_id, location_id, on_hand, reserved, open_entry_ids, value,
          version, created_at, created_by, updated_at)
        VALUES (?, ?, ?, 0, 0, JSON_ARRAY(), 0, 0, ?, ?, ?)
        ON DUPLICATE KEY UPDATE id = id""", companyId, productId, locationId, now, userId, now);
    return findBalanceForUpdate(uow, productId, locationId).orElseThrow();
  }

  private Optional<BalanceRow> findBalanceForUpdate(UnitOfWork uow, long productId, long locationId) {
    return Jdbc.queryFirst(uow, """
        SELECT id, product_id, location_id, on_hand, value, average_cost, open_entry_ids FROM inventory_balances
        WHERE product_id = ? AND location_id = ? FOR UPDATE""",
        rs -> new BalanceRow(rs.getLong("id"), rs.getLong("product_id"), rs.getLong("location_id"),
            rs.getBigDecimal("on_hand"), rs.getBigDecimal("value"), rs.getBigDecimal("average_cost"),
            ids(rs.getString("open_entry_ids"))),
        productId, locationId);
  }

  /** @param remaining what stays open of it, signed (§30.4); 0: closed */
  public long insertEntry(UnitOfWork uow, long companyId, long productId, long locationId, EntryType entryType,
      BigDecimal quantity, BigDecimal remaining, LocalDate postingDate, String sourceType, Long sourceId,
      String sourceNo, Long sourceLineId, Long appliesToEntryId, boolean costedWhileNegative, Instant at,
      long userId) {
    return Jdbc.insert(uow, """
        INSERT INTO inventory_entries (company_id, product_id, location_id, entry_type, quantity, remaining_quantity,
          is_open, posting_date, source_type, source_id, source_no, source_line_id, applies_to_entry_id,
          costed_while_negative, created_at, created_by)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
        companyId, productId, locationId, entryType, quantity, remaining, remaining.signum() != 0, postingDate,
        sourceType, sourceId, sourceNo, sourceLineId, appliesToEntryId, costedWhileNegative, at, userId);
  }

  /**
   * The open entries among {@code ids} (a locked balance's), oldest first
   * (§30.4), locked by primary key. A locking read, since under REPEATABLE
   * READ a plain one comes from the transaction's snapshot, taken before the
   * balance's lock was granted, and would miss what the posting it waited for
   * wrote; by primary key, so it locks those rows and no gap.
   */
  public List<EntryApplication.Open> openEntries(UnitOfWork uow, Collection<Long> ids) {
    if (ids.isEmpty()) {
      return List.of();
    }
    // FORCE INDEX: on a small table the optimizer may scan it whole, and a locking read locks every row it scans
    return Jdbc.queryList(uow, "SELECT id, posting_date, remaining_quantity FROM inventory_entries FORCE INDEX (PRIMARY)"
        + " WHERE id IN (" + marks(ids.size()) + ") AND is_open = TRUE ORDER BY posting_date, id FOR UPDATE",
        rs -> new EntryApplication.Open(rs.getLong("id"), rs.getObject("posting_date", LocalDate.class),
            rs.getBigDecimal("remaining_quantity")),
        ids.toArray());
  }

  /** A JSON array of ids, as MySQL gives it back ("[1, 2]"). */
  static List<Long> ids(String json) {
    String inner = json == null ? "" : json.trim().replace("[", "").replace("]", "").trim();
    if (inner.isEmpty()) {
      return List.of();
    }
    List<Long> out = new ArrayList<>();
    for (String part : inner.split(",")) {
      out.add(Long.parseLong(part.trim()));
    }
    return out;
  }

  /** The ids as a JSON array. */
  static String json(Collection<Long> ids) {
    return ids.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(", ", "[", "]"));
  }

  /** What is left open of an entry a later one applied to; 0 closes it. */
  public void setRemaining(UnitOfWork uow, long entryId, BigDecimal remaining) {
    Jdbc.update(uow, "UPDATE inventory_entries SET remaining_quantity = ?, is_open = ? WHERE id = ?",
        remaining, remaining.signum() != 0, entryId);
  }

  public void insertApplication(UnitOfWork uow, long companyId, long productId, long locationId,
      long inboundEntryId, long outboundEntryId, BigDecimal quantity, Instant at, long userId) {
    Jdbc.update(uow, """
        INSERT INTO inventory_entry_applications (company_id, product_id, location_id, inbound_entry_id,
          outbound_entry_id, quantity, created_at, created_by)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
        companyId, productId, locationId, inboundEntryId, outboundEntryId, quantity, at, userId);
  }

  public void insertValueEntry(UnitOfWork uow, long companyId, long entryId, ValueEntryKind kind, BigDecimal costAmount,
      LocalDate postingDate, Instant at, long userId) {
    Jdbc.update(uow, """
        INSERT INTO inventory_value_entries (company_id, entry_id, kind, cost_amount, posting_date, created_at,
          created_by)
        VALUES (?, ?, ?, ?, ?, ?, ?)""", companyId, entryId, kind, costAmount, postingDate, at, userId);
  }

  /** @param openEntryIds the entries open there after the posting */
  public void updateBalance(UnitOfWork uow, long balanceId, BigDecimal onHand, BigDecimal value,
      BigDecimal averageCost, Collection<Long> openEntryIds, Instant at) {
    Jdbc.update(uow, """
        UPDATE inventory_balances SET on_hand = ?, value = ?, average_cost = ?, open_entry_ids = CAST(? AS JSON),
          version = version + 1, updated_at = ?
        WHERE id = ?""", onHand, value, averageCost, json(openEntryIds), at, balanceId);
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
