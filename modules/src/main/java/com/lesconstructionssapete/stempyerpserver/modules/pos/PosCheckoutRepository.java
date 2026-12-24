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
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;
import com.lesconstructionssapete.stempyerpserver.platform.query.Update;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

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

  /** A payment of a cart, with its tender type (opensDrawer: as the tender type says now). */
  public record StoredPayment(long id, int paymentNo, long tenderTypeId, String tenderCode, String tenderName,
      TenderKind kind, Long glAccountId, BigDecimal amount, String reference, String bank, String cardLast4,
      PaymentStatus status, String terminalMessage, long employeeId, Instant createdAt,
      Instant voidedAt, Long voidedByEmployeeId,
      Long approvedByEmployeeId, boolean opensDrawer) {
  }

  /**
   * A new payment; below zero, a refund.
   *
   * @param approvedByEmployeeId who approved a refund on another tender (pos.refund.otherTender), or a charge
   *                             to an account beyond its limit (pos.account.overLimit); null: none
   */
  public record NewPayment(long companyId, long transactionId, long tenderTypeId, BigDecimal amount,
      String reference, String bank, String cardLast4, PaymentStatus status, long employeeId,
      Long approvedByEmployeeId, Instant at, long userId) {
  }

  /** A cart's header as completing it reads it. */
  public record CompletingCart(long id, long version, Long customerId, Long salesStaffId, long currencyId,
      String placeOfSupply, Long locationId, BigDecimal discountPercent, BigDecimal discountAmount,
      String discountReasonCode, BigDecimal lineDiscountTotal, BigDecimal orderDiscountTotal, BigDecimal subtotal,
      BigDecimal taxTotal, BigDecimal total, String taxExemptionCode, String taxExemptionNumber,
      String taxExemptionHolder, BigDecimal gstAmount, BigDecimal hstAmount, BigDecimal qstAmount,
      BigDecimal pstAmount) {
  }

  /** A cart's live line as its invoice line takes it. */
  public record CompletingLine(long id, LineKind kind, Long returnOfLineId, Long locationId, long productId,
      String description, BigDecimal quantity,
      long unitOfMeasureId, BigDecimal unitQuantity, BigDecimal stockQuantity, BigDecimal listPrice,
      BigDecimal unitPrice, String priceOverrideReasonCode, BigDecimal discountPercent, BigDecimal discountAmount,
      String discountReasonCode, BigDecimal orderDiscountAmount, String taxCategoryCode, BigDecimal lineAmount,
      BigDecimal taxAmount, Long salesStaffId, LocalDate priceDate, String priceDateReasonCode,
      Long replacesOrderLineId) {
  }

  /**
   * What completing writes on the cart.
   *
   * @param registerEntryId its sales register entry; null for an order, which posts nothing (§33.15 step 9d1)
   * @param customerOrderId the customer order an order cart made, or a deposit cart paid on; null otherwise
   * @param depositAmount   what such a cart left as a deposit (§33.15 step 9d2); null for any other cart
   * @param onAccount what went on the customer's account, null for nothing; with it, the invoice's due date and
   *                  the customer's balance just after (§33.15 step 7c1)
   */
  public record Completion(long companyId, long id, String receiptNo, LocalDate businessDate, Instant at,
      long employeeId, long invoicedCustomerId, Long invoiceId, Long journalEntryId, Long registerEntryId,
      BigDecimal paidAmount, BigDecimal changeGiven, BigDecimal cashRounding, BigDecimal onAccount,
      LocalDate accountDueDate, BigDecimal accountBalance, Long customerOrderId, BigDecimal depositAmount,
      Long depositApprovedByEmployeeId, long userId) {

    /** A sale or a payment on account: no customer order. */
    public Completion(long companyId, long id, String receiptNo, LocalDate businessDate, Instant at,
        long employeeId, long invoicedCustomerId, Long invoiceId, Long journalEntryId, Long registerEntryId,
        BigDecimal paidAmount, BigDecimal changeGiven, BigDecimal cashRounding, BigDecimal onAccount,
        LocalDate accountDueDate, BigDecimal accountBalance, long userId) {
      this(companyId, id, receiptNo, businessDate, at, employeeId, invoicedCustomerId, invoiceId, journalEntryId,
          registerEntryId, paidAmount, changeGiven, cashRounding, onAccount, accountDueDate, accountBalance, null,
          null, null, userId);
    }
  }

  /**
   * A drawer session's completed carts: how many sales, their total (the
   * customer orders and the carts paying on one left out, §33.15 steps 9d1,
   * 9d2), the change and the cash rounding of all; the deposits taken (how
   * many, their total); of them, those that brought goods back other than
   * post-voids (returns, exchanges: how many, what their RETURN lines gave
   * back, below zero), the post-voids (how many, their total) and those with
   * price adjustments (how many, what their PRICE_ADJUSTMENT lines gave
   * back, below zero). Step 9e: the pickups of customer orders (how many,
   * what their invoices came to, what the order's deposits paid of that),
   * not counted as sales. Step 9f1: the changes of customer orders, not
   * sales either, and the deposits they refunded (how many, how much).
   */
  public record SessionSales(int transactions, BigDecimal total, BigDecimal changeGiven, BigDecimal cashRounding,
      int returns, BigDecimal returnsTotal, int postVoids, BigDecimal postVoidsTotal, int priceAdjustments,
      BigDecimal priceAdjustmentsTotal, int onAccount, BigDecimal onAccountTotal, int accountPayments,
      BigDecimal accountPaymentsTotal, int taxExempt, BigDecimal taxExemptTotal, int deposits,
      BigDecimal depositsTotal, int pickups, BigDecimal pickupsTotal, BigDecimal pickupsDepositApplied,
      int depositRefunds, BigDecimal depositRefundsTotal) {
  }

  // ---- tenders and payments ----

  public Optional<Tender> tender(UnitOfWork uow, long companyId, long tenderTypeId) {
    return Select.from(TenderType.DEF).where(TenderType.DEF.id().eq(tenderTypeId)).includeDeleted()
        .first(uow, companyId)
        .map(t -> new Tender(t.id(), TenderType.CODE.get(t), TenderType.NAME.get(t), TenderType.KIND.get(t),
            TenderType.GL_ACCOUNT_ID.get(t), Boolean.TRUE.equals(TenderType.IS_ENABLED.get(t)),
            t.deletedAt() == null, Boolean.TRUE.equals(TenderType.MAY_REFUND.get(t))));
  }

  /** A cart's payments, voided ones included, in the order taken. */
  public List<StoredPayment> payments(UnitOfWork uow, long companyId, long transactionId) {
    return Jdbc.queryList(uow, """
        SELECT p.id, p.payment_no, p.tender_type_id, t.code, t.name, t.kind, t.gl_account_id, p.amount, p.reference,
               p.bank, p.card_last4, p.status, p.terminal_message, p.employee_id, p.created_at, p.voided_at,
               p.voided_by_employee_id, p.approved_by_employee_id, t.opens_drawer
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
        VALUES (?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, NULL, ?, ?, ?, ?)""",
        p.companyId(), p.transactionId(), no, p.tenderTypeId(), p.amount(), p.reference(), p.bank(),
        p.cardLast4(), p.status().name(), p.employeeId(), p.approvedByEmployeeId(), p.at(), p.userId(),
        p.at(), p.userId());
  }

  /** PENDING to what the terminal, or the till, made of it; 0 when it wasn't pending. */
  public int settleCard(UnitOfWork uow, long companyId, long id, PaymentStatus status, String reference,
      String cardLast4, String message, Instant at, long userId) {
    return Update.of(PosPayment.DEF)
        .set(PosPayment.STATUS, status)
        .set(PosPayment.REFERENCE, reference)
        .set(PosPayment.CARD_LAST4, cardLast4)
        .set(PosPayment.TERMINAL_MESSAGE, message)
        .where(PosPayment.DEF.id().eq(id))
        .where(PosPayment.STATUS.eq(PaymentStatus.PENDING))
        .run(uow, new WriteContext(companyId, userId, at));
  }

  /** APPROVED to VOIDED; 0 when it wasn't approved. */
  public int voidPayment(UnitOfWork uow, long companyId, long id, Instant at, long employeeId, long userId) {
    return Update.of(PosPayment.DEF)
        .set(PosPayment.STATUS, PaymentStatus.VOIDED)
        .set(PosPayment.VOIDED_AT, at)
        .set(PosPayment.VOIDED_BY_EMPLOYEE_ID, employeeId)
        .where(PosPayment.DEF.id().eq(id))
        .where(PosPayment.STATUS.eq(PaymentStatus.APPROVED))
        .run(uow, new WriteContext(companyId, userId, at));
  }

  // ---- completing ----

  public Optional<CompletingCart> completingCart(UnitOfWork uow, long companyId, long id) {
    return Select.from(PosTransaction.DEF).where(PosTransaction.DEF.id().eq(id)).first(uow, companyId)
        .map(t -> new CompletingCart(t.id(), t.version(), PosTransaction.CUSTOMER_ID.get(t),
            PosTransaction.SALES_STAFF_ID.get(t), PosTransaction.CURRENCY_ID.get(t),
            PosTransaction.PLACE_OF_SUPPLY.get(t), PosTransaction.LOCATION_ID.get(t),
            PosTransaction.DISCOUNT_PERCENT.get(t), PosTransaction.DISCOUNT_AMOUNT.get(t),
            PosTransaction.DISCOUNT_REASON_CODE.get(t), PosTransaction.LINE_DISCOUNT_TOTAL.get(t),
            PosTransaction.ORDER_DISCOUNT_TOTAL.get(t), PosTransaction.SUBTOTAL.get(t),
            PosTransaction.TAX_TOTAL.get(t), PosTransaction.TOTAL.get(t), PosTransaction.TAX_EXEMPTION_CODE.get(t),
            PosTransaction.TAX_EXEMPTION_NUMBER.get(t), PosTransaction.TAX_EXEMPTION_HOLDER.get(t),
            PosTransaction.GST_AMOUNT.get(t), PosTransaction.HST_AMOUNT.get(t), PosTransaction.QST_AMOUNT.get(t),
            PosTransaction.PST_AMOUNT.get(t)));
  }

  public List<CompletingLine> completingLines(UnitOfWork uow, long companyId, long transactionId) {
    return Select.from(PosTransactionLine.DEF)
        .where(PosTransactionLine.TRANSACTION_ID.eq(transactionId))
        .orderBy(PosTransactionLine.LINE_NO).orderBy(PosTransactionLine.DEF.id())
        .list(uow, companyId).stream()
        .map(l -> new CompletingLine(l.id(), PosTransactionLine.LINE_KIND.get(l),
            PosTransactionLine.RETURN_OF_LINE_ID.get(l), PosTransactionLine.LOCATION_ID.get(l),
            PosTransactionLine.PRODUCT_ID.get(l), PosTransactionLine.DESCRIPTION.get(l),
            PosTransactionLine.QUANTITY.get(l), PosTransactionLine.UNIT_OF_MEASURE_ID.get(l),
            PosTransactionLine.UNIT_QUANTITY.get(l), PosTransactionLine.STOCK_QUANTITY.get(l),
            PosTransactionLine.LIST_PRICE.get(l), PosTransactionLine.UNIT_PRICE.get(l),
            PosTransactionLine.PRICE_OVERRIDE_REASON_CODE.get(l), PosTransactionLine.DISCOUNT_PERCENT.get(l),
            PosTransactionLine.DISCOUNT_AMOUNT.get(l), PosTransactionLine.DISCOUNT_REASON_CODE.get(l),
            PosTransactionLine.ORDER_DISCOUNT_AMOUNT.get(l), PosTransactionLine.TAX_CATEGORY_CODE.get(l),
            PosTransactionLine.LINE_AMOUNT.get(l), PosTransactionLine.TAX_AMOUNT.get(l),
            PosTransactionLine.SALES_STAFF_ID.get(l), PosTransactionLine.PRICE_DATE.get(l),
            PosTransactionLine.PRICE_DATE_REASON_CODE.get(l), PosTransactionLine.REPLACES_ORDER_LINE_ID.get(l)))
        .toList();
  }

  /** OPEN to COMPLETED, with what completing wrote; 0 when it wasn't open. */
  public int complete(UnitOfWork uow, Completion c) {
    return Update.of(PosTransaction.DEF)
        .set(PosTransaction.STATUS, TransactionStatus.COMPLETED)
        .set(PosTransaction.OPEN_KEY, null)
        .set(PosTransaction.RECEIPT_NO, c.receiptNo())
        .set(PosTransaction.BUSINESS_DATE, c.businessDate())
        .set(PosTransaction.COMPLETED_AT, c.at())
        .set(PosTransaction.COMPLETED_BY_EMPLOYEE_ID, c.employeeId())
        .set(PosTransaction.INVOICED_CUSTOMER_ID, c.invoicedCustomerId())
        .set(PosTransaction.INVOICE_ID, c.invoiceId())
        .set(PosTransaction.JOURNAL_ENTRY_ID, c.journalEntryId())
        .set(PosTransaction.REGISTER_ENTRY_ID, c.registerEntryId())
        .set(PosTransaction.PAID_AMOUNT, c.paidAmount())
        .set(PosTransaction.CHANGE_GIVEN, c.changeGiven())
        .set(PosTransaction.CASH_ROUNDING, c.cashRounding())
        .set(PosTransaction.ON_ACCOUNT_AMOUNT, c.onAccount())
        .set(PosTransaction.ACCOUNT_DUE_DATE, c.accountDueDate())
        .set(PosTransaction.ACCOUNT_BALANCE, c.accountBalance())
        .set(PosTransaction.CUSTOMER_ORDER_ID, c.customerOrderId())
        .set(PosTransaction.DEPOSIT_AMOUNT, c.depositAmount())
        .set(PosTransaction.DEPOSIT_APPROVED_BY_EMPLOYEE_ID, c.depositApprovedByEmployeeId())
        .where(PosTransaction.DEF.id().eq(c.id()))
        .where(PosTransaction.STATUS.eq(TransactionStatus.OPEN))
        .run(uow, new WriteContext(c.companyId(), c.userId(), c.at()));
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
        SELECT COALESCE(SUM(t.account_payment IS NULL AND t.order_payment IS NULL AND t.is_order = FALSE
                            AND t.pickup_order_id IS NULL AND t.change_order_id IS NULL), 0),
               COALESCE(SUM(CASE WHEN t.account_payment IS NULL AND t.order_payment IS NULL
                                  AND t.is_order = FALSE AND t.pickup_order_id IS NULL
                                  AND t.change_order_id IS NULL THEN t.total END), 0),
               COALESCE(SUM(t.change_given), 0),
               COALESCE(SUM(t.cash_rounding), 0),
               COALESCE(SUM(t.post_void_of_id IS NULL AND r.returned IS NOT NULL), 0),
               COALESCE(SUM(CASE WHEN t.post_void_of_id IS NULL THEN r.returned END), 0),
               COALESCE(SUM(t.post_void_of_id IS NOT NULL), 0),
               COALESCE(SUM(CASE WHEN t.post_void_of_id IS NOT NULL THEN t.total END), 0),
               COALESCE(SUM(a.adjusted IS NOT NULL), 0), COALESCE(SUM(a.adjusted), 0),
               COALESCE(SUM(t.on_account_amount IS NOT NULL), 0), COALESCE(SUM(t.on_account_amount), 0),
               COALESCE(SUM(t.account_payment IS NOT NULL), 0), COALESCE(SUM(t.account_payment), 0),
               COALESCE(SUM(t.tax_exemption_code IS NOT NULL AND t.is_order = FALSE), 0),
               COALESCE(SUM(CASE WHEN t.tax_exemption_code IS NOT NULL AND t.is_order = FALSE
                                 THEN t.subtotal END), 0),
               COALESCE(SUM(t.deposit_amount > 0), 0), COALESCE(SUM(t.deposit_amount), 0),
               COALESCE(SUM(t.pickup_order_id IS NOT NULL), 0), COALESCE(SUM(t.pickup_total), 0),
               COALESCE(SUM(t.deposit_applied), 0),
               COALESCE(SUM(t.deposit_refund > 0), 0), COALESCE(SUM(t.deposit_refund), 0)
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
            rs.getBigDecimal(10), rs.getInt(11), rs.getBigDecimal(12), rs.getInt(13), rs.getBigDecimal(14),
            rs.getInt(15), rs.getBigDecimal(16), rs.getInt(17), rs.getBigDecimal(18), rs.getInt(19),
            rs.getBigDecimal(20), rs.getBigDecimal(21), rs.getInt(22), rs.getBigDecimal(23)),
        companyId, companyId, companyId, sessionId).orElseThrow();
  }

  private static StoredPayment payment(ResultSet rs) throws SQLException {
    return new StoredPayment(rs.getLong("id"), rs.getInt("payment_no"), rs.getLong("tender_type_id"),
        rs.getString("code"), rs.getString("name"), TenderKind.valueOf(rs.getString("kind")),
        rs.getObject("gl_account_id", Long.class), rs.getBigDecimal("amount"), rs.getString("reference"),
        rs.getString("bank"), rs.getString("card_last4"), PaymentStatus.valueOf(rs.getString("status")),
        rs.getString("terminal_message"),
        rs.getLong("employee_id"), Timestamps.read(rs, "created_at"), Timestamps.read(rs, "voided_at"),
        rs.getObject("voided_by_employee_id", Long.class), rs.getObject("approved_by_employee_id", Long.class),
        rs.getBoolean("opens_drawer"));
  }
}
