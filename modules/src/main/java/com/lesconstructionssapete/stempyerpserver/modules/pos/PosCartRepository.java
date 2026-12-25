package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;
import com.lesconstructionssapete.stempyerpserver.platform.query.Update;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;
import com.lesconstructionssapete.stempyerpserver.shared.UnitConversion;

/**
 * The carts (pos_carts and their lines; docs/ARCHITECTURE.md §33.4)
 * beyond what the document routes write: which one is open on a register,
 * the status changes (suspend, resume, void, saving a quote), the store's
 * suspended ones, the company's quotes, and the store a cart is calculated
 * for.
 */
public class PosCartRepository {

  /**
   * A cart's header as the till routes need it; lines: its live lines.
   *
   * @param postVoidOfId a post-void's: the receipt it undoes (§33.10); null otherwise
   * @param accountPayment a payment on account's amount (§33.15 step 7d); null otherwise
   * @param isQuote the quote toggle (§33.15 step 9c)
   * @param quoteNo its quote's number, once saved as a quote; null otherwise
   */
  public record StoredCart(long id, long version, long storeId, long registerId, long sessionId,
      TransactionStatus status, long openedByEmployeeId, Long customerId, long currencyId, String note,
      BigDecimal total, Instant suspendedAt, Long suspendedByEmployeeId, int lines, Long postVoidOfId,
      BigDecimal accountPayment, boolean isQuote, String quoteNo, boolean isOrder, Long depositOrderId,
      BigDecimal orderPayment, Long pickupOrderId, BigDecimal pickupTotal, BigDecimal depositApplied,
      Long changeOrderId) {

    /** A change of a customer order (§33.15 steps 9f1, 9f2): lines cancelled, replaced or added, deposits. */
    public boolean isChange() {
      return changeOrderId != null;
    }

    /** A pickup of a customer order's ready lines (§33.15 step 9e): no lines of its own. */
    public boolean isPickup() {
      return pickupOrderId != null;
    }

    /** A cart paying on an existing customer order (§33.15 step 9d2): no lines, its total the deposit. */
    public boolean isOrderPayment() {
      return depositOrderId != null;
    }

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

  /** A saved quote in the company's list (§33.15 step 9c). */
  public record QuoteRow(long id, String quoteNo, long storeId, String storeCode, Long customerId,
      String customerNo, String customerName, String note, BigDecimal total, int lines, LocalDate quotedOn,
      Instant quotedAt, Long quotedByEmployeeId) {
  }

  /** What the quotes are searched by; null: any. */
  public record QuoteQuery(long companyId, String quoteNo, Long customerId, LocalDate from, LocalDate to,
      int limit) {
  }

  /**
   * A live line, as a scan merging into it needs it.
   *
   * @param pastPrice a SALE line at a past price (§33.10), or at a quoted
   *                  one (step 9c): a scan doesn't add to it
   */
  public record CartLine(long id, LineKind kind, long productId, long unitOfMeasureId, BigDecimal quantity,
      BigDecimal unitQuantity, BigDecimal stockQuantity, Long salesStaffId, boolean pastPrice,
      Long replacesOrderLineId) {
  }

  /** The store a cart is calculated for; noReceiptPriceDays: the lowest price's window (§33.10). */
  public record CartStore(long id, long siteId, boolean isEnabled, int noReceiptPriceDays, Long walkInCustomerId) {
  }

  private static final String COLUMNS = """
      t.id, t.version, t.store_id, t.register_id, t.session_id, t.status, t.opened_by_employee_id, t.customer_id,
      t.currency_id, t.note, t.total, t.suspended_at, t.suspended_by_employee_id, t.post_void_of_id,
      t.account_payment, t.is_quote, t.quote_no, t.is_order, t.deposit_order_id, t.order_payment,
      t.pickup_order_id, t.pickup_total, t.deposit_applied, t.change_order_id,""";

  private static final String CART_COLUMNS = COLUMNS + """
       (SELECT COUNT(*) FROM pos_cart_lines l
       WHERE l.company_id = t.company_id AND l.transaction_id = t.id AND l.line_kind <> 'PAYMENT'
         AND l.deleted_at IS NULL) AS line_count""";

  private static final String FINISHED_COLUMNS = COLUMNS + " t.line_count";


  /** The register's OPEN cart; lock: FOR UPDATE. */
  public Optional<StoredCart> openCart(UnitOfWork uow, long companyId, long registerId, boolean lock) {
    return Jdbc.queryFirst(uow, "SELECT " + CART_COLUMNS + " FROM pos_carts t"
        + " WHERE t.company_id = ? AND t.register_id = ? AND t.open_key = 1 AND t.deleted_at IS NULL"
        + (lock ? " FOR UPDATE" : ""), PosCartRepository::cart, companyId, registerId);
  }

  /**
   * A cart of the company, live, else the finished transaction it became
   * (COMPLETED, VOIDED), so a till asking for it learns its status; lock:
   * FOR UPDATE, the second read too: it sees a move committed since this
   * transaction began.
   */
  public Optional<StoredCart> cart(UnitOfWork uow, long companyId, long id, boolean lock) {
    Optional<StoredCart> live = Jdbc.queryFirst(uow, "SELECT " + CART_COLUMNS + " FROM pos_carts t"
        + " WHERE t.company_id = ? AND t.id = ? AND t.deleted_at IS NULL" + (lock ? " FOR UPDATE" : ""),
        PosCartRepository::cart, companyId, id);
    if (live.isPresent()) {
      return live;
    }
    return Jdbc.queryFirst(uow, "SELECT " + FINISHED_COLUMNS + " FROM pos_transactions t"
        + " WHERE t.company_id = ? AND t.id = ?" + (lock ? " FOR UPDATE" : ""), PosCartRepository::cart, companyId,
        id);
  }

  /**
   * The cart's payment lines numbered after its products (paymentNo's order),
   * as the cart's save numbered those 1 to n: the lines read in the order the
   * till shows them. Their versions stay: nothing about a payment changed.
   */
  public void numberPayments(UnitOfWork uow, long companyId, long id) {
    Jdbc.update(uow, """
        UPDATE pos_cart_lines p
        JOIN (SELECT COUNT(*) AS products FROM pos_cart_lines
              WHERE company_id = ? AND transaction_id = ? AND line_kind <> 'PAYMENT' AND deleted_at IS NULL) n
        SET p.line_no = n.products + p.payment_no
        WHERE p.company_id = ? AND p.transaction_id = ? AND p.line_kind = 'PAYMENT' AND p.deleted_at IS NULL""",
        companyId, id, companyId, id);
  }

  /** Marks a cart just created as its register's open one (the unique key refuses a second). */
  public void markOpen(UnitOfWork uow, long companyId, long id) {
    Jdbc.update(uow, "UPDATE pos_carts SET open_key = 1 WHERE company_id = ? AND id = ?", companyId, id);
  }

  /** OPEN to SUSPENDED: no longer the register's open cart. */
  public void suspend(UnitOfWork uow, WriteContext ctx, long id, long employeeId, String note) {
    Update.of(PosCart.DEF)
        .set(PosCart.STATUS, TransactionStatus.SUSPENDED)
        .set(PosCart.OPEN_KEY, null)
        .set(PosCart.SUSPENDED_AT, ctx.now())
        .set(PosCart.SUSPENDED_BY_EMPLOYEE_ID, employeeId)
        .set(PosCart.NOTE, note)
        .where(PosCart.DEF.id().eq(id))
        .where(PosCart.STATUS.eq(TransactionStatus.OPEN))
        .run(uow, ctx);
  }

  /**
   * SUSPENDED or QUOTE to OPEN on a register and its session. A quote
   * reopened at another store (§33.15 step 9c) moves to it: its location and
   * place of supply are cleared, for the next calculation to take the new
   * store's.
   */
  public void resume(UnitOfWork uow, WriteContext ctx, long id, long registerId, long sessionId, long storeId,
      boolean storeChanged) {
    Update<PosCart> update = Update.of(PosCart.DEF)
        .set(PosCart.STATUS, TransactionStatus.OPEN)
        .set(PosCart.OPEN_KEY, 1L)
        .set(PosCart.REGISTER_ID, registerId)
        .set(PosCart.SESSION_ID, sessionId);
    if (storeChanged) {
      update = update.set(PosCart.STORE_ID, storeId)
          .set(PosCart.LOCATION_ID, null)
          .set(PosCart.PLACE_OF_SUPPLY, null);
    }
    update.where(PosCart.DEF.id().eq(id))
        .where(PosCart.STATUS.in(List.of(TransactionStatus.SUSPENDED, TransactionStatus.QUOTE)))
        .run(uow, ctx);
  }

  /**
   * OPEN to QUOTE (§33.15 step 9c): no longer the register's open cart; its
   * number (kept when it has one), when, by whom and its business date. Its
   * SALE lines not quoted yet are quoted on that date: their price stays.
   */
  public void saveQuote(UnitOfWork uow, WriteContext ctx, long id, long employeeId, String quoteNo,
      LocalDate quotedOn, String note) {
    Update.of(PosCart.DEF)
        .set(PosCart.STATUS, TransactionStatus.QUOTE)
        .set(PosCart.OPEN_KEY, null)
        .set(PosCart.QUOTE_NO, quoteNo)
        .set(PosCart.QUOTED_AT, ctx.now())
        .set(PosCart.QUOTED_BY_EMPLOYEE_ID, employeeId)
        .set(PosCart.QUOTED_ON, quotedOn)
        .set(PosCart.NOTE, note)
        .where(PosCart.DEF.id().eq(id))
        .where(PosCart.STATUS.eq(TransactionStatus.OPEN))
        .run(uow, ctx);
    Jdbc.update(uow, """
        UPDATE pos_cart_lines SET quoted_on = ?
        WHERE company_id = ? AND transaction_id = ? AND line_kind = 'SALE' AND quoted_on IS NULL
          AND deleted_at IS NULL""", quotedOn, ctx.companyId(), id);
  }

  /** The company's saved quotes (status QUOTE), newest first; one more than the limit says there are more. */
  public List<QuoteRow> quotes(UnitOfWork uow, QuoteQuery q) {
    StringBuilder sql = new StringBuilder("""
        SELECT t.id, t.quote_no, t.store_id, s.code AS store_code, t.customer_id, c.customer_no,
               c.name AS customer_name, t.note, t.total, t.quoted_on, t.quoted_at, t.quoted_by_employee_id,
               (SELECT COUNT(*) FROM pos_cart_lines l
                WHERE l.company_id = t.company_id AND l.transaction_id = t.id AND l.line_kind <> 'PAYMENT'
         AND l.deleted_at IS NULL) AS line_count
        FROM pos_carts t
        JOIN pos_stores s ON s.company_id = t.company_id AND s.id = t.store_id
        LEFT JOIN customers c ON c.company_id = t.company_id AND c.id = t.customer_id
        WHERE t.company_id = ? AND t.status = 'QUOTE' AND t.deleted_at IS NULL""");
    List<Object> params = new java.util.ArrayList<>();
    params.add(q.companyId());
    if (q.quoteNo() != null) {
      sql.append(" AND t.quote_no = ?");
      params.add(q.quoteNo());
    }
    if (q.customerId() != null) {
      sql.append(" AND t.customer_id = ?");
      params.add(q.customerId());
    }
    if (q.from() != null) {
      sql.append(" AND t.quoted_on >= ?");
      params.add(q.from());
    }
    if (q.to() != null) {
      sql.append(" AND t.quoted_on <= ?");
      params.add(q.to());
    }
    sql.append(" ORDER BY t.quoted_at DESC, t.id DESC LIMIT ?");
    params.add(q.limit() + 1);
    return Jdbc.queryList(uow, sql.toString(),
        rs -> new QuoteRow(rs.getLong("id"), rs.getString("quote_no"), rs.getLong("store_id"),
            rs.getString("store_code"), rs.getObject("customer_id", Long.class), rs.getString("customer_no"),
            rs.getString("customer_name"), rs.getString("note"), rs.getBigDecimal("total"),
            rs.getInt("line_count"), rs.getObject("quoted_on", LocalDate.class), Timestamps.read(rs, "quoted_at"),
            rs.getObject("quoted_by_employee_id", Long.class)),
        params.toArray());
  }

  /**
   * OPEN, SUSPENDED or QUOTE to VOIDED, for good: moved to the finished
   * transactions (PosCartMoveRepository).
   *
   * @param approvedBy who approved the void when the cashier may not void; null otherwise
   */
  public void voidCart(UnitOfWork uow, WriteContext ctx, long id, long employeeId, String reasonCode,
      String note, Long approvedBy) {
    Map<Field<PosTransaction, ?>, Object> values = new LinkedHashMap<>();
    values.put(PosTransaction.VOIDED_AT, ctx.now());
    values.put(PosTransaction.VOIDED_BY_EMPLOYEE_ID, employeeId);
    values.put(PosTransaction.VOID_REASON_CODE, reasonCode);
    values.put(PosTransaction.VOID_NOTE, note);
    values.put(PosTransaction.VOID_APPROVED_BY_EMPLOYEE_ID, approvedBy);
    if (PosCartMoveRepository.finish(uow, ctx, id, List.of(TransactionStatus.OPEN, TransactionStatus.SUSPENDED,
        TransactionStatus.QUOTE), TransactionStatus.VOIDED, values) != 1) {
      throw new IllegalStateException("Cart " + id + " changed under its lock");
    }
  }

  /**
   * The cart and its live SALE lines as the limits read them (CartLimits), by
   * line number: a return asks no limit (its approvals are PosCartService's).
   */
  public Optional<CartLimits.CartState> limitState(UnitOfWork uow, long companyId, long id) {
    List<CartLimits.LineState> lines = Select.from(PosCartLine.DEF)
        .where(PosCartLine.TRANSACTION_ID.eq(id))
        .where(PosCartLine.LINE_KIND.eq(LineKind.SALE))
        .orderBy(PosCartLine.LINE_NO).orderBy(PosCartLine.DEF.id())
        .list(uow, companyId).stream()
        .map(l -> new CartLimits.LineState(l.id(), PosCartLine.PRODUCT_ID.get(l),
            PosCartLine.UNIT_OF_MEASURE_ID.get(l), UnitConversion.of(PosCartLine.UNIT_QUANTITY.get(l),
                PosCartLine.STOCK_QUANTITY.get(l)),
            PosCartLine.QUANTITY.get(l), PosCartLine.LIST_PRICE.get(l),
            PosCartLine.UNIT_PRICE.get(l), PosCartLine.DISCOUNT_PERCENT.get(l),
            PosCartLine.LINE_AMOUNT.get(l), PosCartLine.ORDER_DISCOUNT_AMOUNT.get(l),
            PosCartLine.APPROVED_BY_EMPLOYEE_ID.get(l), PosCartLine.PRICE_DATE.get(l) != null,
            PosCartLine.REPLACES_ORDER_LINE_ID.get(l) != null))
        .toList();
    return Jdbc.queryFirst(uow, """
        SELECT c.code, t.order_discount_total, t.discount_percent, t.discount_approved_by_employee_id
        FROM pos_carts t JOIN currencies c ON c.company_id = t.company_id AND c.id = t.currency_id
        WHERE t.company_id = ? AND t.id = ? AND t.deleted_at IS NULL""",
        rs -> new CartLimits.CartState(rs.getString("code"),
            rs.getBigDecimal("order_discount_total"), rs.getBigDecimal("discount_percent"),
            rs.getObject("discount_approved_by_employee_id", Long.class), lines),
        companyId, id);
  }

  /** A line's approver: who approved what it asks above the cashier's limits; null: nobody needed to. */
  public void setLineApprover(UnitOfWork uow, long companyId, long lineId, Long employeeId) {
    Jdbc.update(uow, "UPDATE pos_cart_lines SET approved_by_employee_id = ? WHERE company_id = ? AND id = ?",
        employeeId, companyId, lineId);
  }

  /** A sale line's past price's approver (§33.10); null: the cashier held pos.price.historical, or no past price. */
  public void setPastPriceApprover(UnitOfWork uow, long companyId, long lineId, Long employeeId) {
    Jdbc.update(uow, """
        UPDATE pos_cart_lines SET price_date_approved_by_employee_id = ? WHERE company_id = ? AND id = ?""",
        employeeId, companyId, lineId);
  }

  /** The cart's discount's approver. */
  public void setDiscountApprover(UnitOfWork uow, long companyId, long id, Long employeeId) {
    Jdbc.update(uow, "UPDATE pos_carts SET discount_approved_by_employee_id = ? WHERE company_id = ? AND id = ?",
        employeeId, companyId, id);
  }

  /** The store's SUSPENDED carts, oldest suspension first. */
  public List<SuspendedCart> suspended(UnitOfWork uow, long companyId, long storeId) {
    return Jdbc.queryList(uow, """
        SELECT t.id, t.register_id, r.code AS register_code, t.customer_id, c.customer_no, c.name AS customer_name,
               t.note, t.total, t.suspended_at, t.suspended_by_employee_id, t.opened_by_employee_id,
               (SELECT COUNT(*) FROM pos_cart_lines l
                WHERE l.company_id = t.company_id AND l.transaction_id = t.id AND l.line_kind <> 'PAYMENT'
         AND l.deleted_at IS NULL) AS line_count
        FROM pos_carts t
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

  /** A cart's live product lines, by line number: its payments aren't among them. */
  public List<CartLine> lines(UnitOfWork uow, long companyId, long transactionId) {
    return Select.from(PosCartLine.DEF)
        .where(PosCartLine.TRANSACTION_ID.eq(transactionId))
        .where(PosCartLine.LINE_KIND.ne(LineKind.PAYMENT))
        .orderBy(PosCartLine.LINE_NO).orderBy(PosCartLine.DEF.id())
        .list(uow, companyId).stream()
        .map(l -> new CartLine(l.id(), PosCartLine.LINE_KIND.get(l), PosCartLine.PRODUCT_ID.get(l),
            PosCartLine.UNIT_OF_MEASURE_ID.get(l), PosCartLine.QUANTITY.get(l),
            PosCartLine.UNIT_QUANTITY.get(l), PosCartLine.STOCK_QUANTITY.get(l),
            PosCartLine.SALES_STAFF_ID.get(l), PosCartLine.PRICE_DATE.get(l) != null
                || PosCartLine.QUOTED_ON.get(l) != null, PosCartLine.REPLACES_ORDER_LINE_ID.get(l)))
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
        rs.getObject("post_void_of_id", Long.class), rs.getBigDecimal("account_payment"),
        rs.getBoolean("is_quote"), rs.getString("quote_no"), rs.getBoolean("is_order"),
        rs.getObject("deposit_order_id", Long.class), rs.getBigDecimal("order_payment"),
        rs.getObject("pickup_order_id", Long.class), rs.getBigDecimal("pickup_total"),
        rs.getBigDecimal("deposit_applied"), rs.getObject("change_order_id", Long.class));
  }
}
