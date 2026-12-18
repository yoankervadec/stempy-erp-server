package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * The carts (pos_transactions and their lines; docs/ARCHITECTURE.md §33.4)
 * beyond what the document routes write: which one is open on a register,
 * the status changes (suspend, resume, void), the store's suspended ones,
 * and the store a cart is calculated for.
 */
public class PosCartRepository {

  /**
   * A cart's header as the till routes need it; lines: its live lines.
   *
   * @param postVoidOfId a post-void's: the receipt it undoes (§33.10); null otherwise
   */
  public record StoredCart(long id, long version, long storeId, long registerId, long sessionId,
      TransactionStatus status, long openedByEmployeeId, Long customerId, long currencyId, String note,
      BigDecimal total, Instant suspendedAt, Long suspendedByEmployeeId, int lines, Long postVoidOfId) {
  }

  /** A suspended cart in its store's list. */
  public record SuspendedCart(long id, long registerId, String registerCode, Long customerId, String customerNo,
      String customerName, String note, BigDecimal total, int lines, Instant suspendedAt,
      Long suspendedByEmployeeId, long openedByEmployeeId) {
  }

  /** A live line, as a scan merging into it needs it. */
  /** @param pastPrice a SALE line at a past price (§33.10): a scan doesn't add to it */
  public record CartLine(long id, LineKind kind, long productId, long unitOfMeasureId, BigDecimal quantity,
      BigDecimal unitQuantity, BigDecimal stockQuantity, Long salesStaffId, boolean pastPrice) {
  }

  /** The store a cart is calculated for; noReceiptPriceDays: the lowest price's window (§33.10). */
  public record CartStore(long id, long siteId, boolean isEnabled, int noReceiptPriceDays) {
  }

  private static final String CART_COLUMNS = """
      t.id, t.version, t.store_id, t.register_id, t.session_id, t.status, t.opened_by_employee_id, t.customer_id,
      t.currency_id, t.note, t.total, t.suspended_at, t.suspended_by_employee_id, t.post_void_of_id,
      (SELECT COUNT(*) FROM pos_transaction_lines l
       WHERE l.company_id = t.company_id AND l.transaction_id = t.id AND l.deleted_at IS NULL) AS line_count""";

  /** The register's OPEN cart; lock: FOR UPDATE. */
  public Optional<StoredCart> openCart(UnitOfWork uow, long companyId, long registerId, boolean lock) {
    return Jdbc.queryFirst(uow, "SELECT " + CART_COLUMNS + " FROM pos_transactions t"
        + " WHERE t.company_id = ? AND t.register_id = ? AND t.open_key = 1 AND t.deleted_at IS NULL"
        + (lock ? " FOR UPDATE" : ""), PosCartRepository::cart, companyId, registerId);
  }

  /** A live cart of the company; lock: FOR UPDATE. */
  public Optional<StoredCart> cart(UnitOfWork uow, long companyId, long id, boolean lock) {
    return Jdbc.queryFirst(uow, "SELECT " + CART_COLUMNS + " FROM pos_transactions t"
        + " WHERE t.company_id = ? AND t.id = ? AND t.deleted_at IS NULL" + (lock ? " FOR UPDATE" : ""),
        PosCartRepository::cart, companyId, id);
  }

  /** Marks a cart just created as its register's open one (the unique key refuses a second). */
  public void markOpen(UnitOfWork uow, long companyId, long id) {
    Jdbc.update(uow, "UPDATE pos_transactions SET open_key = 1 WHERE company_id = ? AND id = ?", companyId, id);
  }

  /** OPEN to SUSPENDED: no longer the register's open cart. */
  public void suspend(UnitOfWork uow, long companyId, long id, Instant at, long employeeId, String note,
      long userId) {
    Jdbc.update(uow, """
        UPDATE pos_transactions SET status = 'SUSPENDED', open_key = NULL, suspended_at = ?,
          suspended_by_employee_id = ?, note = ?, version = version + 1, updated_at = ?, updated_by = ?
        WHERE company_id = ? AND id = ? AND status = 'OPEN'""",
        at, employeeId, note, at, userId, companyId, id);
  }

  /** SUSPENDED to OPEN on a register and its session. */
  public void resume(UnitOfWork uow, long companyId, long id, long registerId, long sessionId, Instant at,
      long userId) {
    Jdbc.update(uow, """
        UPDATE pos_transactions SET status = 'OPEN', open_key = 1, register_id = ?, session_id = ?,
          version = version + 1, updated_at = ?, updated_by = ?
        WHERE company_id = ? AND id = ? AND status = 'SUSPENDED'""",
        registerId, sessionId, at, userId, companyId, id);
  }

  /** OPEN or SUSPENDED to VOIDED, for good. */
  /** @param approvedBy who approved the void when the cashier may not void; null otherwise */
  public void voidCart(UnitOfWork uow, long companyId, long id, Instant at, long employeeId, String reasonCode,
      String note, Long approvedBy, long userId) {
    Jdbc.update(uow, """
        UPDATE pos_transactions SET status = 'VOIDED', open_key = NULL, voided_at = ?, voided_by_employee_id = ?,
          void_reason_code = ?, void_note = ?, void_approved_by_employee_id = ?, version = version + 1,
          updated_at = ?, updated_by = ?
        WHERE company_id = ? AND id = ? AND status IN ('OPEN', 'SUSPENDED')""",
        at, employeeId, reasonCode, note, approvedBy, at, userId, companyId, id);
  }

  /**
   * The cart and its live SALE lines as the limits read them (CartLimits), by
   * line number: a return asks no limit (its approvals are PosCartService's).
   */
  public Optional<CartLimits.CartState> limitState(UnitOfWork uow, long companyId, long id) {
    List<CartLimits.LineState> lines = Jdbc.queryList(uow, """
        SELECT id, product_id, quantity, list_price, unit_price, discount_percent, line_amount,
               order_discount_amount, approved_by_employee_id, price_date
        FROM pos_transaction_lines
        WHERE company_id = ? AND transaction_id = ? AND line_kind = 'SALE' AND deleted_at IS NULL
        ORDER BY line_no, id""",
        rs -> new CartLimits.LineState(rs.getLong("id"), rs.getLong("product_id"), rs.getBigDecimal("quantity"),
            rs.getBigDecimal("list_price"), rs.getBigDecimal("unit_price"), rs.getBigDecimal("discount_percent"),
            rs.getBigDecimal("line_amount"), rs.getBigDecimal("order_discount_amount"),
            rs.getObject("approved_by_employee_id", Long.class), rs.getObject("price_date") != null),
        companyId, id);
    return Jdbc.queryFirst(uow, """
        SELECT c.code, t.subtotal, t.order_discount_total, t.discount_percent, t.discount_approved_by_employee_id
        FROM pos_transactions t JOIN currencies c ON c.company_id = t.company_id AND c.id = t.currency_id
        WHERE t.company_id = ? AND t.id = ? AND t.deleted_at IS NULL""",
        rs -> new CartLimits.CartState(rs.getString("code"), rs.getBigDecimal("subtotal"),
            rs.getBigDecimal("order_discount_total"), rs.getBigDecimal("discount_percent"),
            rs.getObject("discount_approved_by_employee_id", Long.class), lines),
        companyId, id);
  }

  /** A line's approver: who approved what it asks above the cashier's limits; null: nobody needed to. */
  public void setLineApprover(UnitOfWork uow, long companyId, long lineId, Long employeeId) {
    Jdbc.update(uow, "UPDATE pos_transaction_lines SET approved_by_employee_id = ? WHERE company_id = ? AND id = ?",
        employeeId, companyId, lineId);
  }

  /** A sale line's past price's approver (§33.10); null: the cashier held pos.price.historical, or no past price. */
  public void setPastPriceApprover(UnitOfWork uow, long companyId, long lineId, Long employeeId) {
    Jdbc.update(uow, """
        UPDATE pos_transaction_lines SET price_date_approved_by_employee_id = ? WHERE company_id = ? AND id = ?""",
        employeeId, companyId, lineId);
  }

  /** The cart's discount's approver. */
  public void setDiscountApprover(UnitOfWork uow, long companyId, long id, Long employeeId) {
    Jdbc.update(uow, "UPDATE pos_transactions SET discount_approved_by_employee_id = ? WHERE company_id = ? AND id = ?",
        employeeId, companyId, id);
  }

  /** The store's SUSPENDED carts, oldest suspension first. */
  public List<SuspendedCart> suspended(UnitOfWork uow, long companyId, long storeId) {
    return Jdbc.queryList(uow, """
        SELECT t.id, t.register_id, r.code AS register_code, t.customer_id, c.customer_no, c.name AS customer_name,
               t.note, t.total, t.suspended_at, t.suspended_by_employee_id, t.opened_by_employee_id,
               (SELECT COUNT(*) FROM pos_transaction_lines l
                WHERE l.company_id = t.company_id AND l.transaction_id = t.id AND l.deleted_at IS NULL) AS line_count
        FROM pos_transactions t
        JOIN pos_registers r ON r.company_id = t.company_id AND r.id = t.register_id
        LEFT JOIN customers c ON c.company_id = t.company_id AND c.id = t.customer_id
        WHERE t.company_id = ? AND t.store_id = ? AND t.status = 'SUSPENDED' AND t.deleted_at IS NULL
        ORDER BY t.suspended_at, t.id""",
        rs -> new SuspendedCart(rs.getLong("id"), rs.getLong("register_id"), rs.getString("register_code"),
            rs.getObject("customer_id", Long.class), rs.getString("customer_no"), rs.getString("customer_name"),
            rs.getString("note"), rs.getBigDecimal("total"), rs.getInt("line_count"),
            Timestamps.read(rs, "suspended_at"), rs.getObject("suspended_by_employee_id", Long.class),
            rs.getLong("opened_by_employee_id")),
        companyId, storeId);
  }

  /** A cart's live lines, by line number. */
  public List<CartLine> lines(UnitOfWork uow, long companyId, long transactionId) {
    return Jdbc.queryList(uow, """
        SELECT id, line_kind, product_id, unit_of_measure_id, quantity, unit_quantity, stock_quantity,
               sales_staff_id, price_date
        FROM pos_transaction_lines
        WHERE company_id = ? AND transaction_id = ? AND deleted_at IS NULL ORDER BY line_no, id""",
        rs -> new CartLine(rs.getLong("id"), LineKind.valueOf(rs.getString("line_kind")), rs.getLong("product_id"), rs.getLong("unit_of_measure_id"),
            rs.getBigDecimal("quantity"), rs.getBigDecimal("unit_quantity"), rs.getBigDecimal("stock_quantity"),
            rs.getObject("sales_staff_id", Long.class), rs.getObject("price_date") != null),
        companyId, transactionId);
  }

  /** A store of the company, deleted or not (a cart keeps its store). */
  public Optional<CartStore> store(UnitOfWork uow, long companyId, long storeId) {
    return Jdbc.queryFirst(uow, """
        SELECT id, site_id, is_enabled, no_receipt_price_days FROM pos_stores WHERE company_id = ? AND id = ?""",
        rs -> new CartStore(rs.getLong("id"), rs.getLong("site_id"), rs.getBoolean("is_enabled"),
            rs.getInt("no_receipt_price_days")),
        companyId, storeId);
  }

  private static StoredCart cart(ResultSet rs) throws SQLException {
    return new StoredCart(rs.getLong("id"), rs.getLong("version"), rs.getLong("store_id"),
        rs.getLong("register_id"), rs.getLong("session_id"), TransactionStatus.valueOf(rs.getString("status")),
        rs.getLong("opened_by_employee_id"), rs.getObject("customer_id", Long.class), rs.getLong("currency_id"),
        rs.getString("note"),
        rs.getBigDecimal("total"), Timestamps.read(rs, "suspended_at"),
        rs.getObject("suspended_by_employee_id", Long.class), rs.getInt("line_count"),
        rs.getObject("post_void_of_id", Long.class));
  }
}
