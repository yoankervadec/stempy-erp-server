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

/**
 * Paying for a cart and completing it (docs/ARCHITECTURE.md §33.4, §33.5,
 * §33.15 step 4d): pos_payments, the cart as completing reads and writes it,
 * and what a drawer session's completed carts took, per tender. No rules.
 */
public class PosCheckoutRepository {

  /** A tender type of the company, live or not, as a payment needs it. */
  public record Tender(long id, String code, String name, TenderKind kind, Long glAccountId, boolean isEnabled,
      boolean isLive, boolean mayRefund) {
  }

  /** A payment of a cart, with its tender type. */
  public record StoredPayment(long id, int paymentNo, long tenderTypeId, String tenderCode, String tenderName,
      TenderKind kind, Long glAccountId, BigDecimal amount, String reference, String bank, String cardLast4,
      PaymentStatus status, long employeeId, Instant createdAt, Instant voidedAt, Long voidedByEmployeeId) {
  }

  /**
   * A new payment; below zero, a refund.
   *
   * @param approvedByEmployeeId who approved a refund on another tender (pos.refund.otherTender); null: none
   */
  public record NewPayment(long companyId, long transactionId, long tenderTypeId, BigDecimal amount,
      String reference, String bank, String cardLast4, long employeeId, Long approvedByEmployeeId, Instant at,
      long userId) {
  }

  /** A cart's header as completing it reads it. */
  public record CompletingCart(long id, long version, Long customerId, Long salesStaffId, long currencyId,
      String placeOfSupply, Long locationId, BigDecimal discountPercent, BigDecimal discountAmount,
      String discountReasonCode, BigDecimal lineDiscountTotal, BigDecimal orderDiscountTotal, BigDecimal subtotal,
      BigDecimal taxTotal, BigDecimal total) {
  }

  /** A cart's live line as its invoice line takes it. */
  public record CompletingLine(long id, LineKind kind, Long returnOfLineId, Long locationId, long productId,
      String description, BigDecimal quantity,
      long unitOfMeasureId, BigDecimal unitQuantity, BigDecimal stockQuantity, BigDecimal listPrice,
      BigDecimal unitPrice, String priceOverrideReasonCode, BigDecimal discountPercent, BigDecimal discountAmount,
      String discountReasonCode, BigDecimal orderDiscountAmount, String taxCategoryCode, BigDecimal lineAmount,
      BigDecimal taxAmount, Long salesStaffId, LocalDate priceDate, String priceDateReasonCode) {
  }

  /** What completing writes on the cart. */
  public record Completion(long companyId, long id, String receiptNo, LocalDate businessDate, Instant at,
      long employeeId, long invoicedCustomerId, Long invoiceId, Long journalEntryId, long registerEntryId,
      BigDecimal paidAmount, BigDecimal changeGiven, BigDecimal cashRounding, long userId) {
  }

  /**
   * A drawer session's completed carts: how many, their total, the change
   * and the cash rounding; of them, those that brought goods back other than
   * post-voids (returns, exchanges: how many, what their RETURN lines gave
   * back, below zero), the post-voids (how many, their total) and those with
   * price adjustments (how many, what their PRICE_ADJUSTMENT lines gave
   * back, below zero).
   */
  public record SessionSales(int transactions, BigDecimal total, BigDecimal changeGiven, BigDecimal cashRounding,
      int returns, BigDecimal returnsTotal, int postVoids, BigDecimal postVoidsTotal, int priceAdjustments,
      BigDecimal priceAdjustmentsTotal) {
  }

  // ---- tenders and payments ----

  public Optional<Tender> tender(UnitOfWork uow, long companyId, long tenderTypeId) {
    return Jdbc.queryFirst(uow, """
        SELECT id, code, name, kind, gl_account_id, is_enabled, deleted_at IS NULL AS is_live, may_refund
        FROM tender_types WHERE company_id = ? AND id = ?""",
        rs -> new Tender(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
            TenderKind.valueOf(rs.getString("kind")), rs.getObject("gl_account_id", Long.class),
            rs.getBoolean("is_enabled"), rs.getBoolean("is_live"), rs.getBoolean("may_refund")),
        companyId, tenderTypeId);
  }

  /** A cart's payments, voided ones included, in the order taken. */
  public List<StoredPayment> payments(UnitOfWork uow, long companyId, long transactionId) {
    return Jdbc.queryList(uow, """
        SELECT p.id, p.payment_no, p.tender_type_id, t.code, t.name, t.kind, t.gl_account_id, p.amount, p.reference,
               p.bank, p.card_last4, p.status, p.employee_id, p.created_at, p.voided_at, p.voided_by_employee_id
        FROM pos_payments p JOIN tender_types t ON t.company_id = p.company_id AND t.id = p.tender_type_id
        WHERE p.company_id = ? AND p.transaction_id = ? ORDER BY p.payment_no""",
        PosCheckoutRepository::payment, companyId, transactionId);
  }

  public long insertPayment(UnitOfWork uow, NewPayment p) {
    int no = Jdbc.queryFirst(uow, """
        SELECT COALESCE(MAX(payment_no), 0) + 1 FROM pos_payments WHERE company_id = ? AND transaction_id = ?""",
        rs -> rs.getInt(1), p.companyId(), p.transactionId()).orElse(1);
    return Jdbc.insert(uow, """
        INSERT INTO pos_payments (company_id, version, transaction_id, payment_no, tender_type_id, amount, reference,
          bank, card_last4, status, employee_id, approved_by_employee_id, voided_at, voided_by_employee_id,
          created_at, created_by, updated_at, updated_by)
        VALUES (?, 0, ?, ?, ?, ?, ?, ?, ?, 'APPROVED', ?, ?, NULL, NULL, ?, ?, ?, ?)""",
        p.companyId(), p.transactionId(), no, p.tenderTypeId(), p.amount(), p.reference(), p.bank(),
        p.cardLast4(), p.employeeId(), p.approvedByEmployeeId(), p.at(), p.userId(), p.at(), p.userId());
  }

  /** APPROVED to VOIDED; 0 when it wasn't approved. */
  public int voidPayment(UnitOfWork uow, long companyId, long id, Instant at, long employeeId, long userId) {
    return Jdbc.update(uow, """
        UPDATE pos_payments SET status = 'VOIDED', voided_at = ?, voided_by_employee_id = ?, version = version + 1,
          updated_at = ?, updated_by = ?
        WHERE company_id = ? AND id = ? AND status = 'APPROVED'""", at, employeeId, at, userId, companyId, id);
  }

  // ---- completing ----

  public Optional<CompletingCart> completingCart(UnitOfWork uow, long companyId, long id) {
    return Jdbc.queryFirst(uow, """
        SELECT id, version, customer_id, sales_staff_id, currency_id, place_of_supply, location_id,
               discount_percent, discount_amount, discount_reason_code, line_discount_total, order_discount_total,
               subtotal, tax_total, total
        FROM pos_transactions WHERE company_id = ? AND id = ? AND deleted_at IS NULL""",
        rs -> new CompletingCart(rs.getLong("id"), rs.getLong("version"), rs.getObject("customer_id", Long.class),
            rs.getObject("sales_staff_id", Long.class), rs.getLong("currency_id"), rs.getString("place_of_supply"),
            rs.getObject("location_id", Long.class), rs.getBigDecimal("discount_percent"),
            rs.getBigDecimal("discount_amount"), rs.getString("discount_reason_code"),
            rs.getBigDecimal("line_discount_total"), rs.getBigDecimal("order_discount_total"),
            rs.getBigDecimal("subtotal"), rs.getBigDecimal("tax_total"), rs.getBigDecimal("total")),
        companyId, id);
  }

  public List<CompletingLine> completingLines(UnitOfWork uow, long companyId, long transactionId) {
    return Jdbc.queryList(uow, """
        SELECT id, line_kind, return_of_line_id, location_id, product_id, description, quantity, unit_of_measure_id, unit_quantity, stock_quantity, list_price,
               unit_price, price_override_reason_code, discount_percent, discount_amount, discount_reason_code,
               order_discount_amount, tax_category_code, line_amount, tax_amount, sales_staff_id, price_date,
               price_date_reason_code
        FROM pos_transaction_lines
        WHERE company_id = ? AND transaction_id = ? AND deleted_at IS NULL ORDER BY line_no, id""",
        rs -> new CompletingLine(rs.getLong("id"), LineKind.valueOf(rs.getString("line_kind")),
            rs.getObject("return_of_line_id", Long.class), rs.getObject("location_id", Long.class),
            rs.getLong("product_id"), rs.getString("description"),
            rs.getBigDecimal("quantity"), rs.getLong("unit_of_measure_id"), rs.getBigDecimal("unit_quantity"),
            rs.getBigDecimal("stock_quantity"), rs.getBigDecimal("list_price"), rs.getBigDecimal("unit_price"),
            rs.getString("price_override_reason_code"), rs.getBigDecimal("discount_percent"),
            rs.getBigDecimal("discount_amount"), rs.getString("discount_reason_code"),
            rs.getBigDecimal("order_discount_amount"), rs.getString("tax_category_code"),
            rs.getBigDecimal("line_amount"), rs.getBigDecimal("tax_amount"),
            rs.getObject("sales_staff_id", Long.class), rs.getObject("price_date", LocalDate.class),
            rs.getString("price_date_reason_code")),
        companyId, transactionId);
  }

  /** OPEN to COMPLETED, with what completing wrote; 0 when it wasn't open. */
  public int complete(UnitOfWork uow, Completion c) {
    return Jdbc.update(uow, """
        UPDATE pos_transactions SET status = 'COMPLETED', open_key = NULL, receipt_no = ?, business_date = ?,
          completed_at = ?, completed_by_employee_id = ?, invoiced_customer_id = ?, invoice_id = ?,
          journal_entry_id = ?, register_entry_id = ?, paid_amount = ?, change_given = ?, cash_rounding = ?,
          version = version + 1, updated_at = ?, updated_by = ?
        WHERE company_id = ? AND id = ? AND status = 'OPEN'""",
        c.receiptNo(), c.businessDate(), c.at(), c.employeeId(), c.invoicedCustomerId(), c.invoiceId(),
        c.journalEntryId(), c.registerEntryId(), c.paidAmount(), c.changeGiven(), c.cashRounding(), c.at(),
        c.userId(), c.companyId(), c.id());
  }

  // ---- a drawer session's sales ----

  /** What a tender type took in a session: what was handed over in it (cash before change). */
  public record TenderTaking(long tenderTypeId, TenderKind kind, BigDecimal amount) {
  }

  /** What the session's completed carts took, per tender type. */
  public Map<Long, TenderTaking> sessionTenders(UnitOfWork uow, long companyId, long sessionId) {
    Map<Long, TenderTaking> out = new LinkedHashMap<>();
    Jdbc.queryList(uow, """
        SELECT p.tender_type_id, tt.kind, SUM(p.amount) AS amount
        FROM pos_payments p
        JOIN pos_transactions t ON t.company_id = p.company_id AND t.id = p.transaction_id
        JOIN tender_types tt ON tt.company_id = p.company_id AND tt.id = p.tender_type_id
        WHERE t.company_id = ? AND t.session_id = ? AND t.status = 'COMPLETED' AND p.status = 'APPROVED'
        GROUP BY p.tender_type_id, tt.kind ORDER BY p.tender_type_id""",
        rs -> new TenderTaking(rs.getLong(1), TenderKind.valueOf(rs.getString(2)), rs.getBigDecimal(3)),
        companyId, sessionId).forEach(t -> out.put(t.tenderTypeId(), t));
    return out;
  }

  public SessionSales sessionSales(UnitOfWork uow, long companyId, long sessionId) {
    return Jdbc.queryFirst(uow, """
        SELECT COUNT(*), COALESCE(SUM(t.total), 0), COALESCE(SUM(t.change_given), 0),
               COALESCE(SUM(t.cash_rounding), 0),
               COALESCE(SUM(t.post_void_of_id IS NULL AND r.returned IS NOT NULL), 0),
               COALESCE(SUM(CASE WHEN t.post_void_of_id IS NULL THEN r.returned END), 0),
               COALESCE(SUM(t.post_void_of_id IS NOT NULL), 0),
               COALESCE(SUM(CASE WHEN t.post_void_of_id IS NOT NULL THEN t.total END), 0),
               COALESCE(SUM(a.adjusted IS NOT NULL), 0), COALESCE(SUM(a.adjusted), 0)
        FROM pos_transactions t
        LEFT JOIN (SELECT transaction_id, SUM(line_amount + tax_amount) AS returned FROM pos_transaction_lines
                   WHERE company_id = ? AND line_kind = 'RETURN' AND deleted_at IS NULL
                   GROUP BY transaction_id) r ON r.transaction_id = t.id
        LEFT JOIN (SELECT transaction_id, SUM(line_amount + tax_amount) AS adjusted FROM pos_transaction_lines
                   WHERE company_id = ? AND line_kind = 'PRICE_ADJUSTMENT' AND deleted_at IS NULL
                   GROUP BY transaction_id) a ON a.transaction_id = t.id
        WHERE t.company_id = ? AND t.session_id = ? AND t.status = 'COMPLETED'""",
        rs -> new SessionSales(rs.getInt(1), rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getBigDecimal(4),
            rs.getInt(5), rs.getBigDecimal(6), rs.getInt(7), rs.getBigDecimal(8), rs.getInt(9),
            rs.getBigDecimal(10)),
        companyId, companyId, companyId, sessionId).orElseThrow();
  }

  private static StoredPayment payment(ResultSet rs) throws SQLException {
    return new StoredPayment(rs.getLong("id"), rs.getInt("payment_no"), rs.getLong("tender_type_id"),
        rs.getString("code"), rs.getString("name"), TenderKind.valueOf(rs.getString("kind")),
        rs.getObject("gl_account_id", Long.class), rs.getBigDecimal("amount"), rs.getString("reference"),
        rs.getString("bank"), rs.getString("card_last4"), PaymentStatus.valueOf(rs.getString("status")),
        rs.getLong("employee_id"), Timestamps.read(rs, "created_at"), Timestamps.read(rs, "voided_at"),
        rs.getObject("voided_by_employee_id", Long.class));
  }
}
