package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.Allocation.Key;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * inventory_demands and inventory_reservations (docs/ARCHITECTURE.md §30.5).
 * Raw JDBC, no rules. A document writes its own demand rows; reservations
 * are written only by a holder of their balance's lock.
 */
public class ReservationRepository {

  /** A demand line as its document wrote it. */
  public record DemandRow(long id, long lineId, long productId, long locationId, BigDecimal quantity,
      String demandNo, Instant orderedAt, DemandStatus status) {
  }

  /** A demand line at a (product, location), locked by the job. */
  public record LockedDemand(long id, Key key, BigDecimal quantity, DemandStatus status) {
  }

  public record ReservationRow(long id, Key key, BigDecimal quantity) {
  }

  /** A (product, location) the job looks at. */
  public record StockKey(long companyId, long productId, long locationId) {
  }

  /** What a line wants and holds, for its document. */
  public record LineRow(long lineId, long productId, long locationId, BigDecimal quantity, BigDecimal reserved,
      DemandStatus status) {
  }

  private static Key key(ResultSet rs) throws SQLException {
    return new Key(rs.getString("demand_type"), rs.getLong("demand_id"), rs.getLong("demand_line_id"));
  }

  // ---- the documents' side ----

  /** The demand's rows, read without locks. */
  public List<DemandRow> demandRows(UnitOfWork uow, long companyId, String demandType, long demandId) {
    return Jdbc.queryList(uow, """
        SELECT id, demand_line_id, product_id, location_id, quantity, demand_no, ordered_at, status
        FROM inventory_demands WHERE company_id = ? AND demand_type = ? AND demand_id = ? ORDER BY demand_line_id""",
        rs -> new DemandRow(rs.getLong("id"), rs.getLong("demand_line_id"), rs.getLong("product_id"),
            rs.getLong("location_id"), rs.getBigDecimal("quantity"), rs.getString("demand_no"),
            Timestamps.read(rs, "ordered_at"),
            DemandStatus.valueOf(rs.getString("status"))),
        companyId, demandType, demandId);
  }

  public void insertDemand(UnitOfWork uow, long companyId, String demandType, long demandId, String demandNo,
      long lineId, long productId, long locationId, BigDecimal quantity, Instant orderedAt, Instant now,
      long userId) {
    Jdbc.update(uow, """
        INSERT INTO inventory_demands (company_id, version, demand_type, demand_id, demand_no, demand_line_id,
          product_id, location_id, quantity, ordered_at, status, created_at, created_by, updated_at, updated_by)
        VALUES (?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
        companyId, demandType, demandId, demandNo, lineId, productId, locationId, quantity, orderedAt,
        DemandStatus.PENDING, now, userId, now, userId);
  }

  /**
   * A line as the document has it now; {@code pending}: the job is to decide
   * for it again. Returns whether the row was there.
   */
  public boolean updateDemand(UnitOfWork uow, long id, String demandNo, long productId, long locationId,
      BigDecimal quantity, Instant orderedAt, boolean pending, Instant now, long userId) {
    return Jdbc.update(uow, """
        UPDATE inventory_demands SET demand_no = ?, product_id = ?, location_id = ?, quantity = ?, ordered_at = ?,
          status = IF(?, 'PENDING', status), version = version + 1, updated_at = ?, updated_by = ?
        WHERE id = ?""", demandNo, productId, locationId, quantity, orderedAt, pending, now, userId, id) > 0;
  }

  public void deleteDemand(UnitOfWork uow, long id) {
    Jdbc.update(uow, "DELETE FROM inventory_demands WHERE id = ?", id);
  }

  /** What each line of the demand wants and holds, read without locks. */
  public List<LineRow> lines(UnitOfWork uow, long companyId, String demandType, long demandId) {
    return Jdbc.queryList(uow, """
        SELECT d.demand_line_id, d.product_id, d.location_id, d.quantity, d.status,
          COALESCE((SELECT SUM(r.quantity) FROM inventory_reservations r WHERE r.company_id = d.company_id
            AND r.demand_type = d.demand_type AND r.demand_id = d.demand_id
            AND r.demand_line_id = d.demand_line_id), 0) AS reserved
        FROM inventory_demands d WHERE d.company_id = ? AND d.demand_type = ? AND d.demand_id = ?
        ORDER BY d.demand_line_id""",
        rs -> new LineRow(rs.getLong("demand_line_id"), rs.getLong("product_id"), rs.getLong("location_id"),
            rs.getBigDecimal("quantity"), rs.getBigDecimal("reserved"), DemandStatus.valueOf(rs.getString("status"))),
        companyId, demandType, demandId);
  }

  // ---- the job's side, under the balance's lock ----

  /** Every (product, location) with a demand line or a reservation, read without locks. */
  public List<StockKey> stockKeys(UnitOfWork uow) {
    return Jdbc.queryList(uow, """
        SELECT company_id, product_id, location_id FROM inventory_demands
        UNION
        SELECT company_id, product_id, location_id FROM inventory_reservations
        ORDER BY product_id, location_id""",
        rs -> new StockKey(rs.getLong(1), rs.getLong(2), rs.getLong(3)));
  }

  /**
   * The demand lines at a (product, location), oldest order first, locked;
   * a line another transaction holds (its document being saved) is skipped,
   * so the job never waits for a document.
   */
  public List<LockedDemand> lockDemands(UnitOfWork uow, long productId, long locationId) {
    return Jdbc.queryList(uow, """
        SELECT id, demand_type, demand_id, demand_line_id, quantity, status FROM inventory_demands
        WHERE product_id = ? AND location_id = ? ORDER BY ordered_at, id FOR UPDATE SKIP LOCKED""",
        rs -> new LockedDemand(rs.getLong("id"), key(rs), rs.getBigDecimal("quantity"),
            DemandStatus.valueOf(rs.getString("status"))),
        productId, locationId);
  }

  /** Every demand line at a (product, location), oldest order first, locked or not; read without locks. */
  public List<Key> demandKeys(UnitOfWork uow, long productId, long locationId) {
    return Jdbc.queryList(uow, """
        SELECT demand_type, demand_id, demand_line_id FROM inventory_demands
        WHERE product_id = ? AND location_id = ? ORDER BY ordered_at, id""",
        ReservationRepository::key, productId, locationId);
  }

  /** The reservations of stock on hand at a (product, location), locked. */
  public List<ReservationRow> onHandReservations(UnitOfWork uow, long productId, long locationId) {
    return Jdbc.queryList(uow, """
        SELECT id, demand_type, demand_id, demand_line_id, quantity FROM inventory_reservations
        WHERE product_id = ? AND location_id = ? AND supply_type = 'ON_HAND' ORDER BY id FOR UPDATE""",
        rs -> new ReservationRow(rs.getLong("id"), key(rs), rs.getBigDecimal("quantity")),
        productId, locationId);
  }

  public void setDemandStatus(UnitOfWork uow, long id, DemandStatus status, Instant now) {
    Jdbc.update(uow, "UPDATE inventory_demands SET status = ?, allocated_at = ?, version = version + 1 WHERE id = ?",
        status, now, id);
  }

  // ---- reservations ----

  /** The line's reservation of stock on hand at the location, locked; empty: it holds none there. */
  public Optional<ReservationRow> lockOnHandReservation(UnitOfWork uow, long companyId, Key k, long locationId) {
    return Jdbc.queryFirst(uow, """
        SELECT id, demand_type, demand_id, demand_line_id, quantity FROM inventory_reservations
        WHERE company_id = ? AND demand_type = ? AND demand_id = ? AND demand_line_id = ? AND supply_type = 'ON_HAND'
          AND supply_id = ? FOR UPDATE""",
        rs -> new ReservationRow(rs.getLong("id"), key(rs), rs.getBigDecimal("quantity")),
        companyId, k.demandType(), k.demandId(), k.lineId(), locationId);
  }

  public void insertOnHandReservation(UnitOfWork uow, long companyId, Key k, long productId, long locationId,
      BigDecimal quantity, Instant now, long userId) {
    Jdbc.update(uow, """
        INSERT INTO inventory_reservations (company_id, version, demand_type, demand_id, demand_line_id, product_id,
          location_id, supply_type, supply_id, quantity, created_at, created_by, updated_at, updated_by)
        VALUES (?, 0, ?, ?, ?, ?, ?, 'ON_HAND', ?, ?, ?, ?, ?, ?)""",
        companyId, k.demandType(), k.demandId(), k.lineId(), productId, locationId, locationId, quantity, now,
        userId, now, userId);
  }

  /** A reservation now holding {@code quantity}; 0 deletes it. */
  public void setReservation(UnitOfWork uow, long id, BigDecimal quantity, Instant now, long userId) {
    if (quantity.signum() == 0) {
      Jdbc.update(uow, "DELETE FROM inventory_reservations WHERE id = ?", id);
      return;
    }
    Jdbc.update(uow, """
        UPDATE inventory_reservations SET quantity = ?, version = version + 1, updated_at = ?, updated_by = ?
        WHERE id = ?""", quantity, now, userId, id);
  }
}
