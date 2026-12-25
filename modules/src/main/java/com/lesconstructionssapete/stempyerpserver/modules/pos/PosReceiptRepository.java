package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;
import com.lesconstructionssapete.stempyerpserver.platform.query.Insert;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;

/**
 * What receipts and the electronic journal read and write
 * (docs/ARCHITECTURE.md §33.14): a transaction as its receipt shows it, the
 * prints, and the journal's pages. No rules.
 */
public class PosReceiptRepository {

  /**
   * A transaction with what its receipt says about the store, the register,
   * the customer and the company. The customer is its invoiced one, else (a
   * quote, §33.15 step 9c) its own.
   *
   * @param quoteNo a quote's number, or the quote's a sale came from; null otherwise
   */
  public record ReceiptSource(long id, TransactionStatus status, long storeId, long registerId, String receiptNo,
      LocalDate businessDate, Instant completedAt, Long completedByEmployeeId, Long salesStaffId,
      Long invoicedCustomerId, BigDecimal discountPercent, BigDecimal orderDiscountTotal, BigDecimal subtotal,
      BigDecimal gstAmount, BigDecimal hstAmount,
      BigDecimal qstAmount, BigDecimal pstAmount, BigDecimal taxTotal, BigDecimal total, BigDecimal paidAmount,
      BigDecimal changeGiven, BigDecimal cashRounding, String storeCode, String storeName, long walkInCustomerId,
      int returnDays, String headerFr, String headerEn, String footerFr, String footerEn, List<String> storeAddress,
      String registerCode, int sessionNo, String customerNo, String customerName, String customerLanguage,
      String companyLanguage, String currencyCode, String postVoidOf, BigDecimal onAccountAmount,
      LocalDate accountDueDate, BigDecimal accountBalance, BigDecimal accountPayment, String taxExemptionName,
      String taxExemptionNumber, String taxExemptionHolder, Long customerId, String quoteNo, Instant quotedAt,
      Long quotedByEmployeeId, LocalDate quotedOn, String customerOrderNo, Fulfillment fulfillment,
      LocalDate requestedDate, List<String> deliveryAddress, BigDecimal orderPayment, BigDecimal depositAmount,
      BigDecimal orderTotal, BigDecimal depositsToDate, BigDecimal pickupTotal, BigDecimal depositApplied,
      boolean orderChange, BigDecimal cancelledTotal, BigDecimal depositRefund, String transferOrderNo,
      BigDecimal transferAmount) {
  }

  /**
   * The customer orders, open or posted (§33.15 step 9f1: a done order
   * moves to posted_customer_orders), with what a receipt prints of them.
   */
  private static final String ORDERS = """
      (SELECT company_id, id, order_no, fulfillment, requested_date, delivery_address_line1,
              delivery_address_line2, delivery_city, delivery_province_code, delivery_postal_code, total,
              transaction_id
       FROM pos_customer_orders
       UNION ALL
       SELECT company_id, id, order_no, fulfillment, requested_date, delivery_address_line1,
              delivery_address_line2, delivery_city, delivery_province_code, delivery_postal_code, total,
              transaction_id
       FROM posted_customer_orders)""";

  /** A live line of a transaction, with its product's number and its unit's code. */
  /**
   * A line as the receipt prints it: its amount after its own discount is
   * lineAmount + orderDiscountAmount (its share of the cart's discount).
   */
  public record ReceiptLine(int lineNo, String productNo, String description, BigDecimal quantity, String unitCode,
      BigDecimal unitPrice, BigDecimal discountPercent, BigDecimal orderDiscountAmount, BigDecimal lineAmount,
      BigDecimal taxAmount, Long salesStaffId, String returnOf, boolean isReturn, boolean isPriceAdjustment,
      java.time.LocalDate priceDate, boolean otherUnit) {
  }

  /** A print as written. */
  public record NewPrint(long companyId, long transactionId, int printNo, ReceiptKind kind, boolean isCopy,
      String language, long registerId, long employeeId, Long approvedByEmployeeId, Instant now, long userId) {
  }

  /** @param approvedByEmployeeId who approved a copy the cashier's role doesn't allow; null otherwise */
  public record StoredPrint(long id, long transactionId, int printNo, ReceiptKind kind, boolean isCopy,
      String language, long registerId, long employeeId, Long approvedByEmployeeId, Instant createdAt) {
  }

  /** What the journal searches by; null: any. */
  public record JournalQuery(long companyId, long storeId, Long registerId, Long sessionId, Long employeeId,
      TransactionStatus status, LocalDate from, LocalDate to, String receiptNo, Long beforeId, int limit) {
  }

  /** A completed or voided transaction in the journal. */
  public record JournalRow(long id, String receiptNo, TransactionStatus status, LocalDate businessDate,
      long registerId, String registerCode, long sessionId, int sessionNo, Instant completedAt, Instant voidedAt,
      Long completedByEmployeeId, Long voidedByEmployeeId, String voidReasonCode, Long voidApprovedByEmployeeId,
      Long customerId, String customerNo, String customerName, BigDecimal discountTotal, boolean discountsApproved,
      BigDecimal total, BigDecimal paidAmount, BigDecimal changeGiven, BigDecimal cashRounding, Long invoiceId,
      Long registerEntryId, int prints) {
  }

  /** An approved payment of a journal row. */
  public record JournalTender(long transactionId, String tenderCode, TenderKind kind, BigDecimal amount) {
  }

  /**
   * Locks the transaction, a saved quote's cart or a finished one, FOR
   * UPDATE; false when there is none. Which of the two is read first, without
   * a lock: locking an id its table doesn't have would lock the gap around it
   * (REPEATABLE READ), where new carts are inserted.
   */
  public boolean lock(UnitOfWork uow, long companyId, long transactionId) {
    boolean live = Select.from(PosCart.DEF).where(PosCart.DEF.id().eq(transactionId)).exists(uow, companyId);
    return live && Select.from(PosCart.DEF).where(PosCart.DEF.id().eq(transactionId)).forUpdate()
        .exists(uow, companyId)
        || Select.from(PosTransaction.DEF).where(PosTransaction.DEF.id().eq(transactionId)).forUpdate()
            .exists(uow, companyId);
  }

  private static final String FINISHED = "pos_transactions";
  /** The live carts read as transactions: nothing a completion writes yet. A saved quote prints. */
  private static final String LIVE = """
      (SELECT k.*, NULL AS receipt_no, NULL AS business_date, NULL AS completed_at,
              NULL AS completed_by_employee_id, NULL AS invoiced_customer_id, NULL AS paid_amount,
              NULL AS change_given, NULL AS cash_rounding, NULL AS on_account_amount, NULL AS account_due_date,
              NULL AS account_balance, NULL AS customer_order_id, NULL AS deposit_amount
       FROM pos_carts k WHERE k.deleted_at IS NULL)""";

  /** A finished transaction, else a live cart (a quote's receipt). */
  public Optional<ReceiptSource> source(UnitOfWork uow, long companyId, long transactionId) {
    return source(uow, FINISHED, companyId, transactionId)
        .or(() -> source(uow, LIVE, companyId, transactionId));
  }

  private static Optional<ReceiptSource> source(UnitOfWork uow, String transactions, long companyId,
      long transactionId) {
    return Jdbc.queryFirst(uow, """
        SELECT t.id, t.status, t.store_id, t.register_id, t.receipt_no, t.business_date, t.completed_at,
               t.completed_by_employee_id, t.sales_staff_id, t.invoiced_customer_id, t.discount_percent,
               t.order_discount_total, t.subtotal, t.gst_amount,
               t.hst_amount, t.qst_amount, t.pst_amount, t.tax_total, t.total, t.paid_amount, t.change_given,
               t.cash_rounding, t.on_account_amount, t.account_due_date, t.account_balance,
               t.account_payment, x.name AS tax_exemption_name, t.tax_exemption_number, t.tax_exemption_holder,
               s.code AS store_code, s.name AS store_name, s.walk_in_customer_id, s.return_days,
               s.receipt_header_fr, s.receipt_header_en, s.receipt_footer_fr, s.receipt_footer_en,
               si.address_line1, si.address_line2, si.city, si.province_code, si.postal_code,
               r.code AS register_code, ss.session_no, c.customer_no, c.name AS customer_name,
               c.language AS customer_language, co.default_language, cur.code AS currency_code,
               pv.receipt_no AS post_void_of, t.customer_id, t.quote_no, t.quoted_at, t.quoted_by_employee_id,
               t.quoted_on, cord.order_no AS customer_order_no, cord.fulfillment, cord.requested_date,
               cord.delivery_address_line1, cord.delivery_address_line2, cord.delivery_city,
               cord.delivery_province_code, cord.delivery_postal_code, t.order_payment, t.deposit_amount,
               cord.total AS order_total, t.pickup_total, t.deposit_applied,
               t.change_order_id IS NOT NULL AS order_change, t.cancelled_total, t.deposit_refund,
               tord.order_no AS transfer_order_no, t.transfer_amount,
               (SELECT SUM(d.deposit_amount) FROM pos_transactions d
                WHERE d.company_id = t.company_id AND d.customer_order_id = t.customer_order_id
                  AND d.status = 'COMPLETED' AND d.deposit_amount IS NOT NULL
                  AND (d.id = t.id OR (t.id <> cord.transaction_id
                       AND (d.completed_at < t.completed_at
                            OR (d.completed_at = t.completed_at AND d.id < t.id))))) AS deposits_to_date
        FROM {TRANSACTIONS} t
        LEFT JOIN {ORDERS} cord ON cord.company_id = t.company_id AND cord.id = t.customer_order_id
        LEFT JOIN {ORDERS} tord ON tord.company_id = t.company_id AND tord.id = t.transfer_order_id
        LEFT JOIN pos_transactions pv ON pv.company_id = t.company_id AND pv.id = t.post_void_of_id
        JOIN pos_stores s ON s.company_id = t.company_id AND s.id = t.store_id
        JOIN sites si ON si.company_id = s.company_id AND si.id = s.site_id
        JOIN pos_registers r ON r.company_id = t.company_id AND r.id = t.register_id
        JOIN pos_sessions ss ON ss.company_id = t.company_id AND ss.id = t.session_id
        JOIN companies co ON co.id = t.company_id
        JOIN currencies cur ON cur.company_id = t.company_id AND cur.id = t.currency_id
        LEFT JOIN customers c ON c.company_id = t.company_id
          AND c.id = COALESCE(t.invoiced_customer_id, t.customer_id)
        LEFT JOIN tax_exemption_types x ON x.company_id = t.company_id AND x.code = t.tax_exemption_code
        WHERE t.company_id = ? AND t.id = ?""".replace("{TRANSACTIONS}", transactions).replace("{ORDERS}", ORDERS),
        PosReceiptRepository::source, companyId, transactionId);
  }

  /**
   * Its product lines: a live cart's (a quote), else what the transaction
   * posted, its invoice's lines then its credit notes' (below zero); an
   * order's as it was taken, or those a change added; a pickup's, or a
   * change's without any, the order's (orderLines).
   */
  public List<ReceiptLine> lines(UnitOfWork uow, long companyId, long transactionId) {
    for (List<String> from : List.of(LIVE_LINES, POSTED_LINES, TAKEN_LINES)) {
      List<ReceiptLine> lines = lines(uow, from, companyId, transactionId);
      if (!lines.isEmpty()) {
        return lines;
      }
    }
    return orderLines(uow, companyId, transactionId);
  }

  /** Each part of these reads one transaction, its company and id given to each. */
  private static final List<String> LIVE_LINES = List.of("""
      SELECT 0 AS part, company_id, line_no, line_kind, NULL AS credited_line_id, product_id, description, quantity,
             unit_of_measure_id, unit_price, discount_percent, order_discount_amount, line_amount, tax_amount,
             sales_staff_id, price_date
      FROM pos_cart_lines
      WHERE company_id = ? AND transaction_id = ? AND line_kind <> 'PAYMENT' AND deleted_at IS NULL""");

  /** A credit note's amounts are above zero; a receipt shows what is given back below it. */
  private static final List<String> POSTED_LINES = List.of("""
      SELECT 0 AS part, l.company_id, l.line_no, 'SALE' AS line_kind, NULL AS credited_line_id, l.product_id,
             l.description, l.quantity, l.unit_of_measure_id, l.unit_price, l.discount_percent,
             l.order_discount_amount, l.line_amount, l.tax_amount, l.sales_staff_id, l.price_date
      FROM pos_transactions t
      JOIN posted_sales_invoice_lines l ON l.company_id = t.company_id AND l.invoice_id = t.invoice_id
      WHERE t.company_id = ? AND t.id = ?""", """
      SELECT k.line_no, l.company_id, l.line_no,
             CASE WHEN l.credit_kind = 'PRICE' THEN 'PRICE_ADJUSTMENT' ELSE 'RETURN' END, l.credited_line_id,
             l.product_id, l.description, l.quantity, l.unit_of_measure_id, l.unit_price, l.discount_percent,
             l.order_discount_amount, -l.line_amount, -l.tax_amount, l.sales_staff_id, NULL
      FROM pos_transactions t
      JOIN sales_register_links k ON k.company_id = t.company_id AND k.entry_id = t.register_entry_id
                                 AND k.kind = 'CREDIT_NOTE'
      JOIN posted_sales_invoice_lines l ON l.company_id = k.company_id AND l.invoice_id = k.target_id
      WHERE t.company_id = ? AND t.id = ?""");

  private static final String TAKEN = """
      SELECT 0 AS part, l.company_id, l.line_no, 'SALE' AS line_kind, NULL AS credited_line_id, l.product_id,
             l.description, l.quantity, l.unit_of_measure_id, l.unit_price, l.discount_percent,
             l.order_discount_amount, l.line_amount, l.tax_amount, l.sales_staff_id, NULL AS price_date
      """;

  /** An order's lines as it was taken, or those a change of it added (§33.15 steps 9d1, 9f2), open or done. */
  private static final List<String> TAKEN_LINES = List.of(TAKEN + """
      FROM pos_customer_orders o
      JOIN pos_customer_order_lines l ON l.company_id = o.company_id AND l.order_id = o.id
      WHERE o.company_id = ? AND o.transaction_id = ? AND l.added_transaction_id IS NULL AND l.deleted_at IS NULL""",
      TAKEN + """
      FROM pos_customer_order_lines l
      WHERE l.company_id = ? AND l.added_transaction_id = ? AND l.deleted_at IS NULL""", TAKEN + """
      FROM posted_customer_orders o
      JOIN posted_customer_order_lines l ON l.company_id = o.company_id AND l.order_id = o.id
      WHERE o.company_id = ? AND o.transaction_id = ? AND l.added_transaction_id IS NULL""", TAKEN + """
      FROM posted_customer_order_lines l
      WHERE l.company_id = ? AND l.added_transaction_id = ?""");

  private static List<ReceiptLine> lines(UnitOfWork uow, List<String> parts, long companyId, long transactionId) {
    List<Object> params = new ArrayList<>();
    parts.forEach(p -> params.addAll(List.of(companyId, transactionId)));
    return Jdbc.queryList(uow, """
        SELECT ROW_NUMBER() OVER (ORDER BY l.part, l.line_no) AS line_no, p.product_no, l.description, l.quantity,
               u.code AS unit_code, l.unit_price, l.discount_percent, l.order_discount_amount, l.line_amount,
               l.tax_amount, l.sales_staff_id, ot.receipt_no AS return_of, l.line_kind, l.price_date,
               l.unit_of_measure_id <> p.unit_of_measure_id AS other_unit
        FROM ({LINES}) l
        JOIN products p ON p.company_id = l.company_id AND p.id = l.product_id
        JOIN units_of_measure u ON u.company_id = l.company_id AND u.id = l.unit_of_measure_id
        LEFT JOIN posted_sales_invoice_lines o ON o.company_id = l.company_id AND o.id = l.credited_line_id
        LEFT JOIN pos_transactions ot ON ot.company_id = o.company_id AND ot.invoice_id = o.invoice_id
        ORDER BY l.part, l.line_no""".replace("{LINES}", String.join("\nUNION ALL\n", parts)),
        rs -> new ReceiptLine(rs.getInt("line_no"), rs.getString("product_no"), rs.getString("description"),
            rs.getBigDecimal("quantity"), rs.getString("unit_code"), rs.getBigDecimal("unit_price"),
            rs.getBigDecimal("discount_percent"), rs.getBigDecimal("order_discount_amount"),
            rs.getBigDecimal("line_amount"), rs.getBigDecimal("tax_amount"),
            rs.getObject("sales_staff_id", Long.class), rs.getString("return_of"),
            LineKind.RETURN.name().equals(rs.getString("line_kind")),
            LineKind.PRICE_ADJUSTMENT.name().equals(rs.getString("line_kind")),
            rs.getObject("price_date", java.time.LocalDate.class), rs.getBoolean("other_unit")),
        params.toArray());
  }

  /** Whether the finished transaction's cart had product lines of its own. */
  public boolean hasOwnLines(UnitOfWork uow, long companyId, long transactionId) {
    return Select.from(PosTransaction.DEF).where(PosTransaction.DEF.id().eq(transactionId)).first(uow, companyId)
        .map(t -> PosTransaction.LINE_COUNT.get(t) > 0).orElse(false);
  }

  /**
   * A pickup's (§33.15 step 9e) customer order lines, those it took, as the
   * order priced them; a change's (steps 9f1, 9f2), those it cancelled. The
   * order's lines, open or posted.
   */
  public List<ReceiptLine> orderLines(UnitOfWork uow, long companyId, long transactionId) {
    return Jdbc.queryList(uow, """
        SELECT l.line_no, p.product_no, l.description, l.quantity, u.code AS unit_code, l.unit_price,
               l.discount_percent, l.order_discount_amount, l.line_amount, l.tax_amount, l.sales_staff_id,
               l.unit_of_measure_id <> p.unit_of_measure_id AS other_unit
        FROM (SELECT company_id, line_no, product_id, description, quantity, unit_of_measure_id, unit_price,
                     discount_percent, order_discount_amount, line_amount, tax_amount, sales_staff_id,
                     pickup_transaction_id, change_transaction_id
              FROM pos_customer_order_lines WHERE company_id = ? AND deleted_at IS NULL
                AND (pickup_transaction_id = ? OR change_transaction_id = ?)
              UNION ALL
              SELECT company_id, line_no, product_id, description, quantity, unit_of_measure_id, unit_price,
                     discount_percent, order_discount_amount, line_amount, tax_amount, sales_staff_id,
                     pickup_transaction_id, change_transaction_id
              FROM posted_customer_order_lines WHERE company_id = ?
                AND (pickup_transaction_id = ? OR change_transaction_id = ?)) l
        JOIN products p ON p.company_id = l.company_id AND p.id = l.product_id
        JOIN units_of_measure u ON u.company_id = l.company_id AND u.id = l.unit_of_measure_id
        ORDER BY l.line_no""",
        rs -> new ReceiptLine(rs.getInt("line_no"), rs.getString("product_no"), rs.getString("description"),
            rs.getBigDecimal("quantity"), rs.getString("unit_code"), rs.getBigDecimal("unit_price"),
            rs.getBigDecimal("discount_percent"), rs.getBigDecimal("order_discount_amount"),
            rs.getBigDecimal("line_amount"), rs.getBigDecimal("tax_amount"),
            rs.getObject("sales_staff_id", Long.class), null, false, false, null, rs.getBoolean("other_unit")),
        companyId, transactionId, transactionId, companyId, transactionId, transactionId);
  }

  /** The transaction's prints, oldest first. */
  public List<StoredPrint> prints(UnitOfWork uow, long companyId, long transactionId) {
    return Select.from(PosReceiptPrint.DEF).where(PosReceiptPrint.TRANSACTION_ID.eq(transactionId))
        .orderBy(PosReceiptPrint.PRINT_NO).list(uow, companyId).stream().map(PosReceiptRepository::print).toList();
  }

  public Optional<StoredPrint> print(UnitOfWork uow, long companyId, long id) {
    return Select.from(PosReceiptPrint.DEF).where(PosReceiptPrint.DEF.id().eq(id)).first(uow, companyId)
        .map(PosReceiptRepository::print);
  }

  public long insertPrint(UnitOfWork uow, NewPrint p) {
    return Insert.into(PosReceiptPrint.DEF)
        .set(PosReceiptPrint.TRANSACTION_ID, p.transactionId())
        .set(PosReceiptPrint.PRINT_NO, (long) p.printNo())
        .set(PosReceiptPrint.KIND, p.kind())
        .set(PosReceiptPrint.IS_COPY, p.isCopy())
        .set(PosReceiptPrint.LANGUAGE, p.language())
        .set(PosReceiptPrint.REGISTER_ID, p.registerId())
        .set(PosReceiptPrint.EMPLOYEE_ID, p.employeeId())
        .set(PosReceiptPrint.APPROVED_BY_EMPLOYEE_ID, p.approvedByEmployeeId())
        .run(uow, new WriteContext(p.companyId(), p.userId(), p.now()));
  }

  /** One page of the store's completed and voided transactions, newest first; one row more than the limit. */
  public List<JournalRow> journal(UnitOfWork uow, JournalQuery q) {
    StringBuilder sql = new StringBuilder("""
        SELECT t.id, t.receipt_no, t.status, COALESCE(t.business_date, ss.business_date) AS business_date,
               t.register_id, r.code AS register_code, t.session_id, ss.session_no, t.completed_at, t.voided_at,
               t.completed_by_employee_id, t.voided_by_employee_id, t.void_reason_code,
               t.void_approved_by_employee_id, COALESCE(t.invoiced_customer_id, t.customer_id) AS customer_id,
               c.customer_no, c.name AS customer_name,
               t.line_discount_total + t.order_discount_total AS discount_total,
               (t.discount_approved_by_employee_id IS NOT NULL OR t.lines_approved) AS discounts_approved,
               t.total, t.paid_amount, t.change_given, t.cash_rounding, t.invoice_id,
               t.register_entry_id,
               (SELECT COUNT(*) FROM pos_receipt_prints p
                WHERE p.company_id = t.company_id AND p.transaction_id = t.id) AS prints
        FROM pos_transactions t
        JOIN pos_registers r ON r.company_id = t.company_id AND r.id = t.register_id
        JOIN pos_sessions ss ON ss.company_id = t.company_id AND ss.id = t.session_id
        LEFT JOIN customers c ON c.company_id = t.company_id
                             AND c.id = COALESCE(t.invoiced_customer_id, t.customer_id)
        WHERE t.company_id = ? AND t.store_id = ?""");
    List<Object> params = new ArrayList<>(List.of(q.companyId(), q.storeId()));
    if (q.status() != null) {
      sql.append(" AND t.status = ?");
      params.add(q.status().name());
    }
    if (q.registerId() != null) {
      sql.append(" AND t.register_id = ?");
      params.add(q.registerId());
    }
    if (q.sessionId() != null) {
      sql.append(" AND t.session_id = ?");
      params.add(q.sessionId());
    }
    if (q.employeeId() != null) {
      sql.append(" AND (t.completed_by_employee_id = ? OR t.voided_by_employee_id = ?)");
      params.add(q.employeeId());
      params.add(q.employeeId());
    }
    if (q.from() != null) {
      sql.append(" AND COALESCE(t.business_date, ss.business_date) >= ?");
      params.add(q.from());
    }
    if (q.to() != null) {
      sql.append(" AND COALESCE(t.business_date, ss.business_date) <= ?");
      params.add(q.to());
    }
    if (q.receiptNo() != null) {
      sql.append(" AND t.receipt_no = ?");
      params.add(q.receiptNo());
    }
    if (q.beforeId() != null) {
      sql.append(" AND t.id < ?");
      params.add(q.beforeId());
    }
    sql.append(" ORDER BY t.id DESC LIMIT ?");
    params.add(q.limit() + 1);
    return Jdbc.queryList(uow, sql.toString(), rs -> new JournalRow(rs.getLong("id"), rs.getString("receipt_no"),
        TransactionStatus.valueOf(rs.getString("status")), rs.getObject("business_date", LocalDate.class),
        rs.getLong("register_id"), rs.getString("register_code"), rs.getLong("session_id"),
        rs.getInt("session_no"), Timestamps.read(rs, "completed_at"), Timestamps.read(rs, "voided_at"),
        rs.getObject("completed_by_employee_id", Long.class), rs.getObject("voided_by_employee_id", Long.class),
        rs.getString("void_reason_code"), rs.getObject("void_approved_by_employee_id", Long.class),
        rs.getObject("customer_id", Long.class), rs.getString("customer_no"), rs.getString("customer_name"),
        rs.getBigDecimal("discount_total"), rs.getBoolean("discounts_approved"), rs.getBigDecimal("total"),
        rs.getBigDecimal("paid_amount"),
        rs.getBigDecimal("change_given"), rs.getBigDecimal("cash_rounding"),
        rs.getObject("invoice_id", Long.class), rs.getObject("register_entry_id", Long.class), rs.getInt("prints")),
        params.toArray());
  }

  /** The approved payments of these transactions, in their order. */
  public List<JournalTender> tenders(UnitOfWork uow, long companyId, Collection<Long> transactionIds) {
    if (transactionIds.isEmpty()) {
      return List.of();
    }
    String marks = String.join(", ", transactionIds.stream().map(i -> "?").toList());
    List<Object> params = new ArrayList<>();
    params.add(companyId);
    params.addAll(transactionIds);
    return Jdbc.queryList(uow, """
        SELECT p.transaction_id, tt.code, tt.kind, p.amount
        FROM pos_payments p
        JOIN tender_types tt ON tt.company_id = p.company_id AND tt.id = p.tender_type_id
        WHERE p.company_id = ? AND p.status = 'APPROVED' AND p.transaction_id IN (%s)
        ORDER BY p.transaction_id, p.payment_no""".formatted(marks),
        rs -> new JournalTender(rs.getLong("transaction_id"), rs.getString("code"),
            TenderKind.valueOf(rs.getString("kind")), rs.getBigDecimal("amount")),
        params.toArray());
  }

  private static ReceiptSource source(ResultSet rs) throws SQLException {
    List<String> address = new ArrayList<>();
    for (String line : new String[] {rs.getString("address_line1"), rs.getString("address_line2")}) {
      if (line != null && !line.isBlank()) {
        address.add(line.strip());
      }
    }
    String city = join(rs.getString("city"), rs.getString("province_code"));
    String cityLine = join(city, rs.getString("postal_code"));
    if (!cityLine.isEmpty()) {
      address.add(cityLine);
    }
    return new ReceiptSource(rs.getLong("id"), TransactionStatus.valueOf(rs.getString("status")),
        rs.getLong("store_id"), rs.getLong("register_id"), rs.getString("receipt_no"),
        rs.getObject("business_date", LocalDate.class), Timestamps.read(rs, "completed_at"),
        rs.getObject("completed_by_employee_id", Long.class), rs.getObject("sales_staff_id", Long.class),
        rs.getObject("invoiced_customer_id", Long.class), rs.getBigDecimal("discount_percent"),
        rs.getBigDecimal("order_discount_total"), rs.getBigDecimal("subtotal"),
        rs.getBigDecimal("gst_amount"), rs.getBigDecimal("hst_amount"), rs.getBigDecimal("qst_amount"),
        rs.getBigDecimal("pst_amount"), rs.getBigDecimal("tax_total"), rs.getBigDecimal("total"),
        rs.getBigDecimal("paid_amount"), rs.getBigDecimal("change_given"), rs.getBigDecimal("cash_rounding"),
        rs.getString("store_code"), rs.getString("store_name"), rs.getLong("walk_in_customer_id"),
        rs.getInt("return_days"), rs.getString("receipt_header_fr"), rs.getString("receipt_header_en"),
        rs.getString("receipt_footer_fr"), rs.getString("receipt_footer_en"), List.copyOf(address),
        rs.getString("register_code"), rs.getInt("session_no"), rs.getString("customer_no"),
        rs.getString("customer_name"), rs.getString("customer_language"), rs.getString("default_language"),
        rs.getString("currency_code"), rs.getString("post_void_of"), rs.getBigDecimal("on_account_amount"),
        rs.getObject("account_due_date", LocalDate.class), rs.getBigDecimal("account_balance"),
        rs.getBigDecimal("account_payment"), rs.getString("tax_exemption_name"),
        rs.getString("tax_exemption_number"), rs.getString("tax_exemption_holder"),
        rs.getObject("customer_id", Long.class), rs.getString("quote_no"), Timestamps.read(rs, "quoted_at"),
        rs.getObject("quoted_by_employee_id", Long.class), rs.getObject("quoted_on", LocalDate.class),
        rs.getString("customer_order_no"),
        rs.getString("fulfillment") == null ? null : Fulfillment.valueOf(rs.getString("fulfillment")),
        rs.getObject("requested_date", LocalDate.class), deliveryAddress(rs), rs.getBigDecimal("order_payment"),
        rs.getBigDecimal("deposit_amount"), rs.getBigDecimal("order_total"),
        rs.getBigDecimal("deposits_to_date"), rs.getBigDecimal("pickup_total"), rs.getBigDecimal("deposit_applied"),
        rs.getBoolean("order_change"), rs.getBigDecimal("cancelled_total"), rs.getBigDecimal("deposit_refund"),
        rs.getString("transfer_order_no"), rs.getBigDecimal("transfer_amount"));
  }

  /** A delivery's address as printed: its lines, the city with its province and postal code; empty for none. */
  private static List<String> deliveryAddress(ResultSet rs) throws SQLException {
    List<String> out = new ArrayList<>();
    for (String line : new String[] {rs.getString("delivery_address_line1"), rs.getString("delivery_address_line2")}) {
      if (line != null && !line.isBlank()) {
        out.add(line.strip());
      }
    }
    String cityLine = join(join(rs.getString("delivery_city"), rs.getString("delivery_province_code")),
        rs.getString("delivery_postal_code"));
    if (!cityLine.isEmpty()) {
      out.add(cityLine);
    }
    return List.copyOf(out);
  }

  private static StoredPrint print(PosReceiptPrint p) {
    return new StoredPrint(p.id(), PosReceiptPrint.TRANSACTION_ID.get(p),
        PosReceiptPrint.PRINT_NO.get(p).intValue(), PosReceiptPrint.KIND.get(p),
        Boolean.TRUE.equals(PosReceiptPrint.IS_COPY.get(p)), PosReceiptPrint.LANGUAGE.get(p),
        PosReceiptPrint.REGISTER_ID.get(p), PosReceiptPrint.EMPLOYEE_ID.get(p),
        PosReceiptPrint.APPROVED_BY_EMPLOYEE_ID.get(p), p.createdAt());
  }

  private static String join(String a, String b) {
    String sa = a == null ? "" : a.strip();
    String sb = b == null ? "" : b.strip();
    return sa.isEmpty() ? sb : sb.isEmpty() ? sa : sa + " " + sb;
  }
}
