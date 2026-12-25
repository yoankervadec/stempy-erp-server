package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;
import com.lesconstructionssapete.stempyerpserver.platform.query.Update;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * Returns at the till (docs/ARCHITECTURE.md §33.10, §33.15 step 5a): the
 * completed receipts a return finds, the lines of their posted invoices it
 * brings back, the store's return window, and what the original receipts were
 * paid with. No rules.
 */
public class PosReturnRepository {

  /**
   * What a completed transaction sold, as a return names it: a line of its
   * posted invoice.
   *
   * @param unitQuantity its unit's conversion to the stock unit, as sold: unitQuantity = stockQuantity (§33.17)
   */
  public record OriginalLine(long id, long transactionId, long lineNo, long productId, String receiptNo,
      LocalDate businessDate, long storeId, long invoiceId, BigDecimal unitQuantity, BigDecimal stockQuantity,
      Long invoicedCustomerId) {
  }

  /**
   * A RETURN or PRICE_ADJUSTMENT line of a cart: what it brings back or
   * adjusts (returnOfLineId null: a return without a receipt, of productId),
   * how many, where to, and who approved it.
   */
  public record ReturnLine(long id, long lineNo, LineKind kind, Long returnOfLineId, long productId,
      long unitOfMeasureId, BigDecimal quantity, Long locationId, Long approvedByEmployeeId) {

    boolean noReceipt() {
      return returnOfLineId == null;
    }

    boolean isAdjustment() {
      return kind == LineKind.PRICE_ADJUSTMENT;
    }
  }

  /** A SALE line of a cart at a past price (§33.10, step 5c): its date and who approved it. */
  public record PastPriceLine(long id, long lineNo, LocalDate priceDate, Long approvedByEmployeeId) {
  }

  /**
   * A completed receipt as a post-void (§33.10) checks it.
   *
   * @param hasReturns     it credits something itself (a return, an exchange, a price adjustment)
   * @param returnedBefore a line of it is brought back by a cart that isn't voided (open, suspended or
   *                       completed); a price adjustment of it isn't a return
   * @param lines          its live sale lines, in order
   */
  public record PostVoidOriginal(long id, String receiptNo, long storeId, long registerId, long sessionId,
      Long customerId, boolean hasReturns, boolean returnedBefore, List<ReceiptLine> lines,
      boolean accountPayment, boolean customerOrder) {
  }

  /** What a post-void writes on its cart. */
  public record PostVoidMark(long companyId, long transactionId, long originalId, String receiptNo, String reasonCode,
      Long approvedByEmployeeId, Instant at, long userId) {
  }

  /** A completed transaction as a return lists it. */
  public record ReceiptRow(long id, String receiptNo, LocalDate businessDate, Instant completedAt, long storeId,
      String storeCode, long registerId, String registerCode, Long customerId, String customerNo,
      String customerName, BigDecimal total, Long invoiceId, int lines) {
  }

  /** What a completed transaction sold, a line of its posted invoice, as the return screen shows it. */
  public record ReceiptLine(long id, long lineNo, long productId, String productNo, String description,
      BigDecimal quantity, BigDecimal lineAmount, BigDecimal taxAmount) {
  }

  /** How a receipt search narrows: each null is no filter. */
  public record ReceiptSearch(String receiptNo, Long customerId, LocalDate date, BigDecimal total, int limit) {
  }

  private static final String ORIGINAL_COLUMNS = """
      l.id, t.id AS transaction_id, l.line_no, l.product_id, t.receipt_no, t.business_date, t.store_id,
      l.invoice_id, l.unit_quantity, l.stock_quantity, t.invoiced_customer_id""";

  /** Lines of the invoices of the company's completed transactions, by id: any other is left out. */
  public Map<Long, OriginalLine> originals(UnitOfWork uow, long companyId, Collection<Long> ids) {
    Map<Long, OriginalLine> out = new LinkedHashMap<>();
    if (ids.isEmpty()) {
      return out;
    }
    List<Object> params = new ArrayList<>();
    params.add(companyId);
    params.addAll(ids);
    Jdbc.queryList(uow, "SELECT " + ORIGINAL_COLUMNS + """
         FROM posted_sales_invoice_lines l
        JOIN pos_transactions t ON t.company_id = l.company_id AND t.invoice_id = l.invoice_id
        WHERE l.company_id = ? AND l.id IN (""" + marks(ids.size()) + ")",
        PosReturnRepository::original, params.toArray()).forEach(l -> out.put(l.id(), l));
    return out;
  }

  /** A cart's live RETURN and PRICE_ADJUSTMENT lines, in line order. */
  public List<ReturnLine> returnLines(UnitOfWork uow, long companyId, long transactionId) {
    return Select.from(PosCartLine.DEF)
        .where(PosCartLine.TRANSACTION_ID.eq(transactionId))
        .where(PosCartLine.LINE_KIND.in(List.of(LineKind.RETURN, LineKind.PRICE_ADJUSTMENT)))
        .orderBy(PosCartLine.LINE_NO).orderBy(PosCartLine.DEF.id())
        .list(uow, companyId).stream()
        .map(l -> new ReturnLine(l.id(), PosCartLine.LINE_NO.get(l), PosCartLine.LINE_KIND.get(l),
            PosCartLine.RETURN_OF_LINE_ID.get(l), PosCartLine.PRODUCT_ID.get(l),
            PosCartLine.UNIT_OF_MEASURE_ID.get(l), PosCartLine.QUANTITY.get(l),
            PosCartLine.LOCATION_ID.get(l),
            PosCartLine.APPROVED_BY_EMPLOYEE_ID.get(l)))
        .toList();
  }

  /** A cart's live SALE lines at a past price, in line order. */
  public List<PastPriceLine> pastPriceLines(UnitOfWork uow, long companyId, long transactionId) {
    return Select.from(PosCartLine.DEF)
        .where(PosCartLine.TRANSACTION_ID.eq(transactionId))
        .where(PosCartLine.LINE_KIND.eq(LineKind.SALE))
        .where(PosCartLine.PRICE_DATE.isNotNull())
        .orderBy(PosCartLine.LINE_NO).orderBy(PosCartLine.DEF.id())
        .list(uow, companyId).stream()
        .map(l -> new PastPriceLine(l.id(), PosCartLine.LINE_NO.get(l), PosCartLine.PRICE_DATE.get(l),
            PosCartLine.PRICE_DATE_APPROVED_BY_EMPLOYEE_ID.get(l)))
        .toList();
  }

  /** A store's return window in days (§33.2), deleted or not. */
  public Optional<Integer> returnDays(UnitOfWork uow, long companyId, long storeId) {
    return store(uow, companyId, storeId).map(s -> intOrZero(PosStore.RETURN_DAYS.get(s)));
  }

  /** A store's price adjustment window in days (§33.2, §33.10), deleted or not. */
  public Optional<Integer> priceAdjustmentDays(UnitOfWork uow, long companyId, long storeId) {
    return store(uow, companyId, storeId).map(s -> intOrZero(PosStore.PRICE_ADJUSTMENT_DAYS.get(s)));
  }

  private static Optional<PosStore> store(UnitOfWork uow, long companyId, long storeId) {
    return Select.from(PosStore.DEF).where(PosStore.DEF.id().eq(storeId)).includeDeleted().first(uow, companyId);
  }

  /** NULL read as 0, as the column did. */
  private static int intOrZero(Long v) {
    return v == null ? 0 : v.intValue();
  }

  /** The company's completed transactions, newest first, any store. */
  public List<ReceiptRow> receipts(UnitOfWork uow, long companyId, ReceiptSearch s) {
    StringBuilder sql = new StringBuilder("""
        SELECT t.id, t.receipt_no, t.business_date, t.completed_at, t.store_id, st.code AS store_code,
               t.register_id, r.code AS register_code, t.invoiced_customer_id AS customer_id, c.customer_no,
               c.name AS customer_name, t.total, t.invoice_id,
               t.line_count
        FROM pos_transactions t
        JOIN pos_stores st ON st.company_id = t.company_id AND st.id = t.store_id
        JOIN pos_registers r ON r.company_id = t.company_id AND r.id = t.register_id
        LEFT JOIN customers c ON c.company_id = t.company_id AND c.id = t.invoiced_customer_id
        WHERE t.company_id = ? AND t.status = 'COMPLETED'""");
    List<Object> params = new ArrayList<>();
    params.add(companyId);
    if (s.receiptNo() != null) {
      sql.append(" AND t.receipt_no = ?");
      params.add(s.receiptNo());
    }
    if (s.customerId() != null) {
      sql.append(" AND t.invoiced_customer_id = ?");
      params.add(s.customerId());
    }
    if (s.date() != null) {
      sql.append(" AND t.business_date = ?");
      params.add(s.date());
    }
    if (s.total() != null) {
      sql.append(" AND t.total = ?");
      params.add(s.total());
    }
    sql.append(" ORDER BY t.completed_at DESC, t.id DESC LIMIT ?");
    params.add(s.limit());
    return Jdbc.queryList(uow, sql.toString(), PosReturnRepository::receipt, params.toArray());
  }

  /** A completed transaction of the company, as receipts() lists it. */
  public Optional<ReceiptRow> receipt(UnitOfWork uow, long companyId, long id) {
    return Jdbc.queryFirst(uow, """
        SELECT t.id, t.receipt_no, t.business_date, t.completed_at, t.store_id, st.code AS store_code,
               t.register_id, r.code AS register_code, t.invoiced_customer_id AS customer_id, c.customer_no,
               c.name AS customer_name, t.total, t.invoice_id,
               t.line_count
        FROM pos_transactions t
        JOIN pos_stores st ON st.company_id = t.company_id AND st.id = t.store_id
        JOIN pos_registers r ON r.company_id = t.company_id AND r.id = t.register_id
        LEFT JOIN customers c ON c.company_id = t.company_id AND c.id = t.invoiced_customer_id
        WHERE t.company_id = ? AND t.id = ? AND t.status = 'COMPLETED'""",
        PosReturnRepository::receipt, companyId, id);
  }

  /** What a transaction sold, in line order: its posted invoice's lines. */
  public List<ReceiptLine> saleLines(UnitOfWork uow, long companyId, long transactionId) {
    return Jdbc.queryList(uow, """
        SELECT l.id, l.line_no, l.product_id, p.product_no, l.description, l.quantity, l.line_amount, l.tax_amount
        FROM pos_transactions t
        JOIN posted_sales_invoice_lines l ON l.company_id = t.company_id AND l.invoice_id = t.invoice_id
        JOIN products p ON p.company_id = l.company_id AND p.id = l.product_id
        WHERE t.company_id = ? AND t.id = ?
        ORDER BY l.line_no, l.id""",
        rs -> new ReceiptLine(rs.getLong("id"), rs.getLong("line_no"), rs.getLong("product_id"),
            rs.getString("product_no"), rs.getString("description"), rs.getBigDecimal("quantity"),
            rs.getBigDecimal("line_amount"), rs.getBigDecimal("tax_amount")),
        companyId, transactionId);
  }

  /**
   * What completed transactions kept per tender type: their approved
   * payments, cash less the change given.
   */
  public Map<Long, BigDecimal> keptByTender(UnitOfWork uow, long companyId, Collection<Long> transactionIds) {
    Map<Long, BigDecimal> out = new LinkedHashMap<>();
    if (transactionIds.isEmpty()) {
      return out;
    }
    List<Object> params = new ArrayList<>();
    params.add(companyId);
    params.addAll(transactionIds);
    Jdbc.queryList(uow, """
        SELECT p.tender_type_id, tt.kind, SUM(p.amount) AS amount, t.id AS transaction_id, t.change_given
        FROM pos_payments p
        JOIN pos_transactions t ON t.company_id = p.company_id AND t.id = p.transaction_id
        JOIN tender_types tt ON tt.company_id = p.company_id AND tt.id = p.tender_type_id
        WHERE p.company_id = ? AND p.status = 'APPROVED'
          AND t.status = 'COMPLETED' AND t.id IN ("""
        + marks(transactionIds.size()) + """
        )
        GROUP BY p.tender_type_id, tt.kind, t.id, t.change_given ORDER BY t.id, MIN(p.payment_no)""",
        rs -> {
          BigDecimal amount = rs.getBigDecimal("amount");
          if (TenderKind.CASH.name().equals(rs.getString("kind")) && rs.getBigDecimal("change_given") != null) {
            amount = amount.subtract(rs.getBigDecimal("change_given"));
          }
          return Map.entry(rs.getLong("tender_type_id"), amount);
        }, params.toArray()).forEach(e -> out.merge(e.getKey(), e.getValue(), BigDecimal::add));
    return out;
  }

  /**
   * What completed returns and price adjustments of those transactions'
   * lines refunded per tender type (below zero): approved refunds (payments
   * below zero) of completed transactions with a credit note of one of their
   * invoices (the sales register links it); an exchange's payments above zero aren't refunds.
   */
  public Map<Long, BigDecimal> refundedByTender(UnitOfWork uow, long companyId, Collection<Long> transactionIds) {
    Map<Long, BigDecimal> out = new LinkedHashMap<>();
    if (transactionIds.isEmpty()) {
      return out;
    }
    List<Object> params = new ArrayList<>();
    params.add(companyId);
    params.add(companyId);
    params.addAll(transactionIds);
    Jdbc.queryList(uow, """
        SELECT p.tender_type_id, SUM(p.amount) AS amount
        FROM pos_payments p
        JOIN pos_transactions t ON t.company_id = p.company_id AND t.id = p.transaction_id
        WHERE p.company_id = ? AND p.status = 'APPROVED'
          AND p.amount < 0 AND t.status = 'COMPLETED' AND EXISTS (
          SELECT 1 FROM sales_register_links k
          JOIN posted_sales_invoices c ON c.company_id = k.company_id AND c.id = k.target_id
          JOIN pos_transactions o ON o.company_id = c.company_id AND o.invoice_id = c.credited_invoice_id
          WHERE k.company_id = ? AND k.entry_id = t.register_entry_id AND k.kind = 'CREDIT_NOTE'
            AND o.id IN (""" + marks(transactionIds.size()) + """
        ))
        GROUP BY p.tender_type_id""",
        rs -> Map.entry(rs.getLong("tender_type_id"), rs.getBigDecimal("amount")), params.toArray())
        .forEach(e -> out.put(e.getKey(), e.getValue()));
    return out;
  }

  /**
   * A completed transaction of the company, locked (FOR UPDATE) so two
   * post-voids of it run one after the other, with what a post-void checks.
   */
  public Optional<PostVoidOriginal> lockForPostVoid(UnitOfWork uow, long companyId, long id) {
    record Head(long id, String receiptNo, long storeId, long registerId, long sessionId, Long customerId,
        boolean accountPayment, boolean customerOrder, boolean hasReturns) {
    }
    Optional<Head> head = Jdbc.queryFirst(uow, """
        SELECT id, receipt_no, store_id, register_id, session_id, customer_id, account_payment, customer_order_id,
               returned_total IS NOT NULL OR adjusted_total IS NOT NULL AS has_returns
        FROM pos_transactions
        WHERE company_id = ? AND id = ? AND status = 'COMPLETED' FOR UPDATE""",
        rs -> new Head(rs.getLong("id"), rs.getString("receipt_no"), rs.getLong("store_id"),
            rs.getLong("register_id"), rs.getLong("session_id"), rs.getObject("customer_id", Long.class),
            rs.getBigDecimal("account_payment") != null, rs.getObject("customer_order_id") != null,
            rs.getBoolean("has_returns")),
        companyId, id);
    if (head.isEmpty()) {
      return Optional.empty();
    }
    Head h = head.get();
    // brought back in a live cart, or by a posted credit note (a price adjustment isn't a return)
    boolean returnedBefore = Jdbc.queryFirst(uow, """
        SELECT 1 FROM pos_transactions t
        JOIN posted_sales_invoice_lines o ON o.company_id = t.company_id AND o.invoice_id = t.invoice_id
        WHERE t.company_id = ? AND t.id = ? AND (
          EXISTS (SELECT 1 FROM pos_cart_lines r WHERE r.company_id = o.company_id AND r.return_of_line_id = o.id
                    AND r.line_kind = 'RETURN' AND r.deleted_at IS NULL)
          OR EXISTS (SELECT 1 FROM posted_sales_invoice_lines c WHERE c.company_id = o.company_id
                       AND c.credited_line_id = o.id AND (c.credit_kind IS NULL OR c.credit_kind <> 'PRICE')))
        LIMIT 1""", rs -> true, companyId, id).isPresent();
    return Optional.of(new PostVoidOriginal(h.id(), h.receiptNo(), h.storeId(), h.registerId(), h.sessionId(),
        h.customerId(), h.hasReturns(), returnedBefore, saleLines(uow, companyId, id), h.accountPayment(),
        h.customerOrder()));
  }

  /** A cart made a post-void of a receipt. */
  public void markPostVoid(UnitOfWork uow, PostVoidMark m) {
    Update.of(PosCart.DEF)
        .set(PosCart.POST_VOID_OF_ID, m.originalId())
        .set(PosCart.POST_VOID_REASON_CODE, m.reasonCode())
        .set(PosCart.POST_VOID_APPROVED_BY_EMPLOYEE_ID, m.approvedByEmployeeId())
        .where(PosCart.DEF.id().eq(m.transactionId()))
        .run(uow, new WriteContext(m.companyId(), m.userId(), m.at()));
  }

  private static OriginalLine original(ResultSet rs) throws SQLException {
    return new OriginalLine(rs.getLong("id"), rs.getLong("transaction_id"), rs.getLong("line_no"),
        rs.getLong("product_id"), rs.getString("receipt_no"), rs.getObject("business_date", LocalDate.class),
        rs.getLong("store_id"), rs.getLong("invoice_id"), rs.getBigDecimal("unit_quantity"),
        rs.getBigDecimal("stock_quantity"), rs.getObject("invoiced_customer_id", Long.class));
  }

  private static ReceiptRow receipt(ResultSet rs) throws SQLException {
    return new ReceiptRow(rs.getLong("id"), rs.getString("receipt_no"), rs.getObject("business_date",
        LocalDate.class), Timestamps.read(rs, "completed_at"), rs.getLong("store_id"), rs.getString("store_code"),
        rs.getLong("register_id"), rs.getString("register_code"), rs.getObject("customer_id", Long.class),
        rs.getString("customer_no"), rs.getString("customer_name"), rs.getBigDecimal("total"),
        rs.getObject("invoice_id", Long.class), rs.getInt("line_count"));
  }

  private static String marks(int n) {
    return String.join(", ", Collections.nCopies(n, "?"));
  }
}
