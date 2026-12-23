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
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;
import com.lesconstructionssapete.stempyerpserver.platform.query.Update;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;
import com.lesconstructionssapete.stempyerpserver.shared.UnitConversion;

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
   * @param accountPayment a payment on account's amount (§33.15 step 7d); null otherwise
   */
  public record StoredCart(long id, long version, long storeId, long registerId, long sessionId,
      TransactionStatus status, long openedByEmployeeId, Long customerId, long currencyId, String note,
      BigDecimal total, Instant suspendedAt, Long suspendedByEmployeeId, int lines, Long postVoidOfId,
      BigDecimal accountPayment) {

    /** A payment on account: a cart without lines that is still something to pay. */
    public boolean isAccountPayment() {
      return accountPayment != null;
    }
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
  public record CartStore(long id, long siteId, boolean isEnabled, int noReceiptPriceDays, Long walkInCustomerId) {
  }

  private static final String CART_COLUMNS = """
      t.id, t.version, t.store_id, t.register_id, t.session_id, t.status, t.opened_by_employee_id, t.customer_id,
      t.currency_id, t.note, t.total, t.suspended_at, t.suspended_by_employee_id, t.post_void_of_id,
      t.account_payment, (SELECT COUNT(*) FROM pos_transaction_lines l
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
  public void suspend(UnitOfWork uow, WriteContext ctx, long id, long employeeId, String note) {
    Update.of(PosTransaction.DEF)
        .set(PosTransaction.STATUS, TransactionStatus.SUSPENDED)
        .set(PosTransaction.OPEN_KEY, null)
        .set(PosTransaction.SUSPENDED_AT, ctx.now())
        .set(PosTransaction.SUSPENDED_BY_EMPLOYEE_ID, employeeId)
        .set(PosTransaction.NOTE, note)
        .where(PosTransaction.DEF.id().eq(id))
        .where(PosTransaction.STATUS.eq(TransactionStatus.OPEN))
        .run(uow, ctx);
  }

  /** SUSPENDED to OPEN on a register and its session. */
  public void resume(UnitOfWork uow, WriteContext ctx, long id, long registerId, long sessionId) {
    Update.of(PosTransaction.DEF)
        .set(PosTransaction.STATUS, TransactionStatus.OPEN)
        .set(PosTransaction.OPEN_KEY, 1L)
        .set(PosTransaction.REGISTER_ID, registerId)
        .set(PosTransaction.SESSION_ID, sessionId)
        .where(PosTransaction.DEF.id().eq(id))
        .where(PosTransaction.STATUS.eq(TransactionStatus.SUSPENDED))
        .run(uow, ctx);
  }

  /** OPEN or SUSPENDED to VOIDED, for good. */
  /** @param approvedBy who approved the void when the cashier may not void; null otherwise */
  public void voidCart(UnitOfWork uow, WriteContext ctx, long id, long employeeId, String reasonCode,
      String note, Long approvedBy) {
    Update.of(PosTransaction.DEF)
        .set(PosTransaction.STATUS, TransactionStatus.VOIDED)
        .set(PosTransaction.OPEN_KEY, null)
        .set(PosTransaction.VOIDED_AT, ctx.now())
        .set(PosTransaction.VOIDED_BY_EMPLOYEE_ID, employeeId)
        .set(PosTransaction.VOID_REASON_CODE, reasonCode)
        .set(PosTransaction.VOID_NOTE, note)
        .set(PosTransaction.VOID_APPROVED_BY_EMPLOYEE_ID, approvedBy)
        .where(PosTransaction.DEF.id().eq(id))
        .where(PosTransaction.STATUS.in(List.of(TransactionStatus.OPEN, TransactionStatus.SUSPENDED)))
        .run(uow, ctx);
  }

  /**
   * The cart and its live SALE lines as the limits read them (CartLimits), by
   * line number: a return asks no limit (its approvals are PosCartService's).
   */
  public Optional<CartLimits.CartState> limitState(UnitOfWork uow, long companyId, long id) {
    List<CartLimits.LineState> lines = Select.from(PosTransactionLine.DEF)
        .where(PosTransactionLine.TRANSACTION_ID.eq(id))
        .where(PosTransactionLine.LINE_KIND.eq(LineKind.SALE))
        .orderBy(PosTransactionLine.LINE_NO).orderBy(PosTransactionLine.DEF.id())
        .list(uow, companyId).stream()
        .map(l -> new CartLimits.LineState(l.id(), PosTransactionLine.PRODUCT_ID.get(l),
            PosTransactionLine.UNIT_OF_MEASURE_ID.get(l), UnitConversion.of(PosTransactionLine.UNIT_QUANTITY.get(l),
                PosTransactionLine.STOCK_QUANTITY.get(l)),
            PosTransactionLine.QUANTITY.get(l), PosTransactionLine.LIST_PRICE.get(l),
            PosTransactionLine.UNIT_PRICE.get(l), PosTransactionLine.DISCOUNT_PERCENT.get(l),
            PosTransactionLine.LINE_AMOUNT.get(l), PosTransactionLine.ORDER_DISCOUNT_AMOUNT.get(l),
            PosTransactionLine.APPROVED_BY_EMPLOYEE_ID.get(l), PosTransactionLine.PRICE_DATE.get(l) != null))
        .toList();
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
    return Select.from(PosTransactionLine.DEF)
        .where(PosTransactionLine.TRANSACTION_ID.eq(transactionId))
        .orderBy(PosTransactionLine.LINE_NO).orderBy(PosTransactionLine.DEF.id())
        .list(uow, companyId).stream()
        .map(l -> new CartLine(l.id(), PosTransactionLine.LINE_KIND.get(l), PosTransactionLine.PRODUCT_ID.get(l),
            PosTransactionLine.UNIT_OF_MEASURE_ID.get(l), PosTransactionLine.QUANTITY.get(l),
            PosTransactionLine.UNIT_QUANTITY.get(l), PosTransactionLine.STOCK_QUANTITY.get(l),
            PosTransactionLine.SALES_STAFF_ID.get(l), PosTransactionLine.PRICE_DATE.get(l) != null))
        .toList();
  }

  /** A store of the company, deleted or not (a cart keeps its store). */
  public Optional<CartStore> store(UnitOfWork uow, long companyId, long storeId) {
    return Select.from(PosStore.DEF).where(PosStore.DEF.id().eq(storeId)).includeDeleted()
        .first(uow, companyId)
        .map(s -> new CartStore(s.id(), PosStore.SITE_ID.get(s), Boolean.TRUE.equals(PosStore.IS_ENABLED.get(s)),
            intOrZero(PosStore.NO_RECEIPT_PRICE_DAYS.get(s)), PosStore.WALK_IN_CUSTOMER_ID.get(s)));
  }

  private static int intOrZero(Long v) {
    return v == null ? 0 : v.intValue();
  }

  private static StoredCart cart(ResultSet rs) throws SQLException {
    return new StoredCart(rs.getLong("id"), rs.getLong("version"), rs.getLong("store_id"),
        rs.getLong("register_id"), rs.getLong("session_id"), TransactionStatus.valueOf(rs.getString("status")),
        rs.getLong("opened_by_employee_id"), rs.getObject("customer_id", Long.class), rs.getLong("currency_id"),
        rs.getString("note"),
        rs.getBigDecimal("total"), Timestamps.read(rs, "suspended_at"),
        rs.getObject("suspended_by_employee_id", Long.class), rs.getInt("line_count"),
        rs.getObject("post_void_of_id", Long.class), rs.getBigDecimal("account_payment"));
  }
}
