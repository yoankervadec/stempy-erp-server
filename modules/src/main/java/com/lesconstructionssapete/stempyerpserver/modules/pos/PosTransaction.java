package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.gl.JournalEntry;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.Location;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.currencies.Currency;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.Customer;
import com.lesconstructionssapete.stempyerpserver.modules.sales.PostedSalesInvoice;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRegisterEntry;
import com.lesconstructionssapete.stempyerpserver.modules.staff.Employee;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A finished POS transaction (docs/ARCHITECTURE.md §33.4): COMPLETED or
 * VOIDED, never live. The header of a PosCart, moved here under the same id
 * when the till completed or voided it (PosCartMoveRepository), and never changed
 * again. It has no lines: it links what it made, its invoice, its sales
 * register entry (with the credit notes and entries), its customer order and
 * its payments (PosPayment). Read in the back office (/pos/transactions).
 * Amounts in the company's base currency.
 */
public final class PosTransaction extends StandardEntity {

  public static final EntityDefinition<PosTransaction> DEF = Entities.defineWithoutDelete("posTransaction",
      "pos_transactions", PosTransaction::new);

  public static final Field<PosTransaction, Long> STORE_ID = DEF.integer("storeId", "store_id",
      t -> t.storeId, (t, v) -> t.storeId = v).required().immutable();
  /** The register it is open on, or was last; resuming a suspended cart moves it. */
  public static final Field<PosTransaction, Long> REGISTER_ID = DEF.integer("registerId", "register_id",
      t -> t.registerId, (t, v) -> t.registerId = v).required().immutable();
  public static final Field<PosTransaction, Long> SESSION_ID = DEF.integer("sessionId", "session_id",
      t -> t.sessionId, (t, v) -> t.sessionId = v).required().immutable();
  public static final Field<PosTransaction, TransactionStatus> STATUS = DEF.enumeration("status", "status",
      TransactionStatus.class, t -> t.status, (t, v) -> t.status = v).readOnly();
  /**
   * A quote (§33.8, §33.15 step 9c): the toggle. A quote needs a customer
   * (not the walk-in), holds sale lines only, is saved and printed instead of
   * paid. Switched off, the cart is a sale again, at the quoted prices.
   */
  public static final Field<PosTransaction, Boolean> IS_QUOTE = DEF.bool("isQuote", "is_quote",
      t -> t.isQuote, (t, v) -> t.isQuote = v);
  /** Its quote's number, given when it is first saved as a quote; kept once switched back to a sale. */
  public static final Field<PosTransaction, String> QUOTE_NO = DEF.string("quoteNo", "quote_no",
      t -> t.quoteNo, (t, v) -> t.quoteNo = v).readOnly().maxLength(50);
  /** The last time it was saved as a quote. */
  public static final Field<PosTransaction, Instant> QUOTED_AT = DEF.instant("quotedAt", "quoted_at",
      t -> t.quotedAt, (t, v) -> t.quotedAt = v).readOnly();
  public static final Field<PosTransaction, Long> QUOTED_BY_EMPLOYEE_ID = DEF.integer("quotedByEmployeeId",
      "quoted_by_employee_id", t -> t.quotedByEmployeeId, (t, v) -> t.quotedByEmployeeId = v).readOnly();
  /** That save's session's business date: the quote's date. */
  public static final Field<PosTransaction, LocalDate> QUOTED_ON = DEF.date("quotedOn", "quoted_on",
      t -> t.quotedOn, (t, v) -> t.quotedOn = v).readOnly();
  /**
   * A customer order (§33.8, §33.15 step 9d1): the toggle. An order needs a
   * customer (not the walk-in), holds sale lines only, each line taking its
   * stock from a sellable location of the store's site (its locationId, else
   * the cart's). Completed, it makes a customer order and one sales order per
   * source location, reserved there; nothing is paid in step 9d1.
   */
  public static final Field<PosTransaction, Boolean> IS_ORDER = DEF.bool("isOrder", "is_order",
      t -> t.isOrder, (t, v) -> t.isOrder = v);
  /** An order's: picked up at the store (the default) or delivered. */
  public static final Field<PosTransaction, Fulfillment> FULFILLMENT = DEF.enumeration("fulfillment",
      "fulfillment", Fulfillment.class, t -> t.fulfillment, (t, v) -> t.fulfillment = v);
  /** An order's: when the customer wants it, informative. */
  public static final Field<PosTransaction, LocalDate> REQUESTED_DATE = DEF.date("requestedDate",
      "requested_date", t -> t.requestedDate, (t, v) -> t.requestedDate = v);
  /**
   * A delivery's address: the customer's when the cart becomes a delivery
   * without one; its province makes the place of supply.
   */
  public static final Field<PosTransaction, String> DELIVERY_ADDRESS_LINE1 = DEF.string("deliveryAddressLine1",
      "delivery_address_line1", t -> t.deliveryAddressLine1, (t, v) -> t.deliveryAddressLine1 = v).maxLength(255);
  public static final Field<PosTransaction, String> DELIVERY_ADDRESS_LINE2 = DEF.string("deliveryAddressLine2",
      "delivery_address_line2", t -> t.deliveryAddressLine2, (t, v) -> t.deliveryAddressLine2 = v).maxLength(255);
  public static final Field<PosTransaction, String> DELIVERY_CITY = DEF.string("deliveryCity", "delivery_city",
      t -> t.deliveryCity, (t, v) -> t.deliveryCity = v).maxLength(100);
  public static final Field<PosTransaction, String> DELIVERY_PROVINCE_CODE = DEF.string("deliveryProvinceCode",
      "delivery_province_code", t -> t.deliveryProvinceCode, (t, v) -> t.deliveryProvinceCode = v).maxLength(10);
  public static final Field<PosTransaction, String> DELIVERY_POSTAL_CODE = DEF.string("deliveryPostalCode",
      "delivery_postal_code", t -> t.deliveryPostalCode, (t, v) -> t.deliveryPostalCode = v).maxLength(20);
  public static final Field<PosTransaction, String> DELIVERY_COUNTRY_CODE = DEF.string("deliveryCountryCode",
      "delivery_country_code", t -> t.deliveryCountryCode, (t, v) -> t.deliveryCountryCode = v).maxLength(2);
  /** Its receipt's number, given when it completes: gapless per register (pos.receipt). */
  public static final Field<PosTransaction, String> RECEIPT_NO = DEF.string("receiptNo", "receipt_no",
      t -> t.receiptNo, (t, v) -> t.receiptNo = v).readOnly().maxLength(50);
  /** Its session's business date, when it completes: its invoice's and its entries' date. */
  public static final Field<PosTransaction, LocalDate> BUSINESS_DATE = DEF.date("businessDate", "business_date",
      t -> t.businessDate, (t, v) -> t.businessDate = v).readOnly();
  public static final Field<PosTransaction, Long> OPENED_BY_EMPLOYEE_ID = DEF.integer("openedByEmployeeId",
      "opened_by_employee_id", t -> t.openedByEmployeeId, (t, v) -> t.openedByEmployeeId = v).required()
      .immutable();
  /** None: a walk-in, invoiced to the store's walk-in customer at completion. */
  public static final Field<PosTransaction, Long> CUSTOMER_ID = DEF.integer("customerId", "customer_id",
      t -> t.customerId, (t, v) -> t.customerId = v);
  /** Who the sale is allocated to (§33.11): each line's, when the line names no one. */
  public static final Field<PosTransaction, Long> SALES_STAFF_ID = DEF.integer("salesStaffId", "sales_staff_id",
      t -> t.salesStaffId, (t, v) -> t.salesStaffId = v);
  public static final Field<PosTransaction, Long> CURRENCY_ID = DEF.integer("currencyId", "currency_id",
      t -> t.currencyId, (t, v) -> t.currencyId = v).readOnly();
  /** The store's province, as the tax rules name it: "CA-QC". */
  public static final Field<PosTransaction, String> PLACE_OF_SUPPLY = DEF.string("placeOfSupply",
      "place_of_supply", t -> t.placeOfSupply, (t, v) -> t.placeOfSupply = v).readOnly().maxLength(10);
  /**
   * The cart's tax exemption (§19.7, §33.15 step 8b): a tax exemption type's
   * code, its kinds of tax not charged. A new cart, or one given a customer,
   * takes the customer's while it holds; the cashier may set or clear it.
   */
  public static final Field<PosTransaction, String> TAX_EXEMPTION_CODE = DEF.string("taxExemptionCode",
      "tax_exemption_code", t -> t.taxExemptionCode, (t, v) -> t.taxExemptionCode = v).maxLength(20);
  /** The certificate's number: required when its type says so. */
  public static final Field<PosTransaction, String> TAX_EXEMPTION_NUMBER = DEF.string("taxExemptionNumber",
      "tax_exemption_number", t -> t.taxExemptionNumber, (t, v) -> t.taxExemptionNumber = v).maxLength(50);
  /** Whose certificate it is: required without a customer (a walk-in); null: the customer. */
  public static final Field<PosTransaction, String> TAX_EXEMPTION_HOLDER = DEF.string("taxExemptionHolder",
      "tax_exemption_holder", t -> t.taxExemptionHolder, (t, v) -> t.taxExemptionHolder = v).maxLength(255);
  /** Where its stock leaves from: the store's default location. */
  public static final Field<PosTransaction, Long> LOCATION_ID = DEF.integer("locationId", "location_id",
      t -> t.locationId, (t, v) -> t.locationId = v).readOnly();
  public static final Field<PosTransaction, String> NOTE = DEF.string("note", "note", t -> t.note,
      (t, v) -> t.note = v).maxLength(255);
  /** The cart's discount, a percentage of the lines' amounts or an amount: one or the other (§32.5). */
  public static final Field<PosTransaction, BigDecimal> DISCOUNT_PERCENT = DEF.percent("discountPercent",
      "discount_percent", t -> t.discountPercent, (t, v) -> t.discountPercent = v).scale(2).min("0").max("100");
  public static final Field<PosTransaction, BigDecimal> DISCOUNT_AMOUNT = DEF.amount("discountAmount",
      "discount_amount", t -> t.discountAmount, (t, v) -> t.discountAmount = v).min("0");
  public static final Field<PosTransaction, String> DISCOUNT_REASON_CODE = DEF.string("discountReasonCode",
      "discount_reason_code", t -> t.discountReasonCode, (t, v) -> t.discountReasonCode = v).maxLength(20);
  /** Who approved the cart's discount above the cashier's limit (§33.15 step 4f); none: within it. */
  public static final Field<PosTransaction, Long> DISCOUNT_APPROVED_BY_EMPLOYEE_ID = DEF.integer(
      "discountApprovedByEmployeeId", "discount_approved_by_employee_id", t -> t.discountApprovedByEmployeeId,
      (t, v) -> t.discountApprovedByEmployeeId = v).readOnly();

  /** The lines' amounts, after every discount. */
  public static final Field<PosTransaction, BigDecimal> SUBTOTAL = DEF.amount("subtotal", "subtotal",
      t -> t.subtotal, (t, v) -> t.subtotal = v).readOnly();
  /** What the lines' own discounts took off. */
  public static final Field<PosTransaction, BigDecimal> LINE_DISCOUNT_TOTAL = DEF.amount("lineDiscountTotal",
      "line_discount_total", t -> t.lineDiscountTotal, (t, v) -> t.lineDiscountTotal = v).readOnly();
  /** What the cart's discount took off, spread over the lines. */
  public static final Field<PosTransaction, BigDecimal> ORDER_DISCOUNT_TOTAL = DEF.amount("orderDiscountTotal",
      "order_discount_total", t -> t.orderDiscountTotal, (t, v) -> t.orderDiscountTotal = v).readOnly();
  public static final Field<PosTransaction, BigDecimal> GST_AMOUNT = DEF.amount("gstAmount", "gst_amount",
      t -> t.gstAmount, (t, v) -> t.gstAmount = v).readOnly();
  public static final Field<PosTransaction, BigDecimal> HST_AMOUNT = DEF.amount("hstAmount", "hst_amount",
      t -> t.hstAmount, (t, v) -> t.hstAmount = v).readOnly();
  public static final Field<PosTransaction, BigDecimal> QST_AMOUNT = DEF.amount("qstAmount", "qst_amount",
      t -> t.qstAmount, (t, v) -> t.qstAmount = v).readOnly();
  public static final Field<PosTransaction, BigDecimal> PST_AMOUNT = DEF.amount("pstAmount", "pst_amount",
      t -> t.pstAmount, (t, v) -> t.pstAmount = v).readOnly();
  public static final Field<PosTransaction, BigDecimal> TAX_TOTAL = DEF.amount("taxTotal", "tax_total",
      t -> t.taxTotal, (t, v) -> t.taxTotal = v).readOnly();
  public static final Field<PosTransaction, BigDecimal> TOTAL = DEF.amount("total", "total", t -> t.total,
      (t, v) -> t.total = v).readOnly();

  public static final Field<PosTransaction, Instant> SUSPENDED_AT = DEF.instant("suspendedAt", "suspended_at",
      t -> t.suspendedAt, (t, v) -> t.suspendedAt = v).readOnly();
  public static final Field<PosTransaction, Long> SUSPENDED_BY_EMPLOYEE_ID = DEF.integer("suspendedByEmployeeId",
      "suspended_by_employee_id", t -> t.suspendedByEmployeeId, (t, v) -> t.suspendedByEmployeeId = v)
      .readOnly();
  public static final Field<PosTransaction, Instant> VOIDED_AT = DEF.instant("voidedAt", "voided_at",
      t -> t.voidedAt, (t, v) -> t.voidedAt = v).readOnly();
  public static final Field<PosTransaction, Long> VOIDED_BY_EMPLOYEE_ID = DEF.integer("voidedByEmployeeId",
      "voided_by_employee_id", t -> t.voidedByEmployeeId, (t, v) -> t.voidedByEmployeeId = v).readOnly();
  /** A VOID reason code (§32.5); none when a cart without lines was dropped. */
  public static final Field<PosTransaction, String> VOID_REASON_CODE = DEF.string("voidReasonCode",
      "void_reason_code", t -> t.voidReasonCode, (t, v) -> t.voidReasonCode = v).readOnly();
  public static final Field<PosTransaction, String> VOID_NOTE = DEF.string("voidNote", "void_note",
      t -> t.voidNote, (t, v) -> t.voidNote = v).readOnly();
  /** Who approved the void when the cashier may not void (pos.transaction.void). */
  public static final Field<PosTransaction, Long> VOID_APPROVED_BY_EMPLOYEE_ID = DEF.integer(
      "voidApprovedByEmployeeId", "void_approved_by_employee_id", t -> t.voidApprovedByEmployeeId,
      (t, v) -> t.voidApprovedByEmployeeId = v).readOnly();

  /** A post-void's (§33.10): the completed receipt whose every line it brings back, to its tenders. */
  public static final Field<PosTransaction, Long> POST_VOID_OF_ID = DEF.integer("postVoidOfId", "post_void_of_id",
      t -> t.postVoidOfId, (t, v) -> t.postVoidOfId = v).readOnly();
  /** A post-void's VOID reason code. */
  public static final Field<PosTransaction, String> POST_VOID_REASON_CODE = DEF.string("postVoidReasonCode",
      "post_void_reason_code", t -> t.postVoidReasonCode, (t, v) -> t.postVoidReasonCode = v).readOnly();
  /** Who approved the post-void when the cashier may not post-void (pos.transaction.postVoid). */
  public static final Field<PosTransaction, Long> POST_VOID_APPROVED_BY_EMPLOYEE_ID = DEF.integer(
      "postVoidApprovedByEmployeeId", "post_void_approved_by_employee_id", t -> t.postVoidApprovedByEmployeeId,
      (t, v) -> t.postVoidApprovedByEmployeeId = v).readOnly();

  public static final Field<PosTransaction, Instant> COMPLETED_AT = DEF.instant("completedAt", "completed_at",
      t -> t.completedAt, (t, v) -> t.completedAt = v).readOnly();
  /** The cashier who completed it (§33.11). */
  public static final Field<PosTransaction, Long> COMPLETED_BY_EMPLOYEE_ID = DEF.integer("completedByEmployeeId",
      "completed_by_employee_id", t -> t.completedByEmployeeId, (t, v) -> t.completedByEmployeeId = v).readOnly();
  /** Who it was invoiced to: its customer, else the store's walk-in customer. */
  public static final Field<PosTransaction, Long> INVOICED_CUSTOMER_ID = DEF.integer("invoicedCustomerId",
      "invoiced_customer_id", t -> t.invoicedCustomerId, (t, v) -> t.invoicedCustomerId = v).readOnly();
  /** The posted invoice it made (§28.12). */
  public static final Field<PosTransaction, Long> INVOICE_ID = DEF.integer("invoiceId", "invoice_id",
      t -> t.invoiceId, (t, v) -> t.invoiceId = v).readOnly();
  /** How many product lines its cart had; the lines themselves are its invoice's, credit notes' or order's (§33.4). */
  public static final Field<PosTransaction, Long> LINE_COUNT = DEF.integer("lineCount", "line_count",
      t -> t.lineCount, (t, v) -> t.lineCount = v).readOnly();
  /** What its returns gave back, taxes in, below zero (§33.10); none: it brought nothing back. */
  public static final Field<PosTransaction, BigDecimal> RETURNED_TOTAL = DEF.amount("returnedTotal",
      "returned_total", t -> t.returnedTotal, (t, v) -> t.returnedTotal = v).readOnly();
  /** What its price adjustments gave back, taxes in, below zero (§33.10); none: it made none. */
  public static final Field<PosTransaction, BigDecimal> ADJUSTED_TOTAL = DEF.amount("adjustedTotal",
      "adjusted_total", t -> t.adjustedTotal, (t, v) -> t.adjustedTotal = v).readOnly();
  /** Whether a line of its cart took an approval (§32.7): who gave it is in its history. */
  public static final Field<PosTransaction, Boolean> LINES_APPROVED = DEF.bool("linesApproved", "lines_approved",
      t -> t.linesApproved, (t, v) -> t.linesApproved = v).readOnly();
  /** The tenders' GL entry (§33.13): what was paid, against receivables. */
  public static final Field<PosTransaction, Long> JOURNAL_ENTRY_ID = DEF.integer("journalEntryId",
      "journal_entry_id", t -> t.journalEntryId, (t, v) -> t.journalEntryId = v).readOnly();
  /** Its sales register entry (§28.12). */
  public static final Field<PosTransaction, Long> REGISTER_ENTRY_ID = DEF.integer("registerEntryId",
      "register_entry_id", t -> t.registerEntryId, (t, v) -> t.registerEntryId = v).readOnly();
  /** The customer order its completion made (step 9d1). */
  public static final Field<PosTransaction, Long> CUSTOMER_ORDER_ID = DEF.integer("customerOrderId",
      "customer_order_id", t -> t.customerOrderId, (t, v) -> t.customerOrderId = v).readOnly();
  /** What the store kept: the payments less the change. */
  public static final Field<PosTransaction, BigDecimal> PAID_AMOUNT = DEF.amount("paidAmount", "paid_amount",
      t -> t.paidAmount, (t, v) -> t.paidAmount = v).readOnly();
  public static final Field<PosTransaction, BigDecimal> CHANGE_GIVEN = DEF.amount("changeGiven", "change_given",
      t -> t.changeGiven, (t, v) -> t.changeGiven = v).readOnly();
  /** The rounded cash due less the exact one (§33.1): below zero when rounded down. */
  public static final Field<PosTransaction, BigDecimal> CASH_ROUNDING = DEF.amount("cashRounding",
      "cash_rounding", t -> t.cashRounding, (t, v) -> t.cashRounding = v).readOnly();
  /** What its ON_ACCOUNT tenders charged to the customer's account (§33.15 step 7c1); null for none. */
  public static final Field<PosTransaction, BigDecimal> ON_ACCOUNT_AMOUNT = DEF.amount("onAccountAmount",
      "on_account_amount", t -> t.onAccountAmount, (t, v) -> t.onAccountAmount = v).readOnly();
  /** A sale on account: its invoice's due date. */
  public static final Field<PosTransaction, LocalDate> ACCOUNT_DUE_DATE = DEF.date("accountDueDate",
      "account_due_date", t -> t.accountDueDate, (t, v) -> t.accountDueDate = v).readOnly();
  /** A sale on account: the customer's balance just after it, as its receipt prints it. */
  public static final Field<PosTransaction, BigDecimal> ACCOUNT_BALANCE = DEF.amount("accountBalance",
      "account_balance", t -> t.accountBalance, (t, v) -> t.accountBalance = v).readOnly();
  /**
   * A payment on account (§33.15 step 7d): what the customer pays toward
   * their account. Such a cart has a customer and no lines; its total is
   * this amount. Null for any other cart.
   */
  public static final Field<PosTransaction, BigDecimal> ACCOUNT_PAYMENT = DEF.amount("accountPayment",
      "account_payment", t -> t.accountPayment, (t, v) -> t.accountPayment = v);
  /**
   * A cart paying on an existing customer order (§33.15 step 9d2): the
   * order, with orderPayment, its deposit's amount. Such a cart has no
   * lines; its customer is the order's and its total this amount. Null for
   * any other cart.
   */
  public static final Field<PosTransaction, Long> DEPOSIT_ORDER_ID = DEF.integer("depositOrderId",
      "deposit_order_id", t -> t.depositOrderId, (t, v) -> t.depositOrderId = v);
  public static final Field<PosTransaction, BigDecimal> ORDER_PAYMENT = DEF.amount("orderPayment",
      "order_payment", t -> t.orderPayment, (t, v) -> t.orderPayment = v);
  /** What it left as a deposit when it completed: an order's cart, or a cart paying on an order. */
  public static final Field<PosTransaction, BigDecimal> DEPOSIT_AMOUNT = DEF.amount("depositAmount",
      "deposit_amount", t -> t.depositAmount, (t, v) -> t.depositAmount = v).readOnly();
  /** Who approved an order's deposit below its store's minimum (pos.customerOrder.depositOverride). */
  public static final Field<PosTransaction, Long> DEPOSIT_APPROVED_BY_EMPLOYEE_ID = DEF.integer(
      "depositApprovedByEmployeeId", "deposit_approved_by_employee_id", t -> t.depositApprovedByEmployeeId,
      (t, v) -> t.depositApprovedByEmployeeId = v).readOnly();
  /**
   * A pickup (§33.15 step 9e): the customer order whose ready lines it
   * takes (POST /pos/carts/{id}/pickup), what their invoices come to, taxes
   * in, and what the order's deposits pay of it; its total is the rest. Set
   * by the pickup route only. Null for any other cart.
   */
  public static final Field<PosTransaction, Long> PICKUP_ORDER_ID = DEF.integer("pickupOrderId",
      "pickup_order_id", t -> t.pickupOrderId, (t, v) -> t.pickupOrderId = v).readOnly();
  public static final Field<PosTransaction, BigDecimal> PICKUP_TOTAL = DEF.amount("pickupTotal", "pickup_total",
      t -> t.pickupTotal, (t, v) -> t.pickupTotal = v).readOnly();
  public static final Field<PosTransaction, BigDecimal> DEPOSIT_APPLIED = DEF.amount("depositApplied",
      "deposit_applied", t -> t.depositApplied, (t, v) -> t.depositApplied = v).readOnly();
  /**
   * A change of a customer order (§33.15 step 9f1), set by POST
   * /pos/carts/{id}/order-change only: the order, the reason, who approved it
   * (without pos.customerOrder.cancel), what its cancelled lines come to
   * (taxes in), and what the order's deposits give back: refunded in tenders
   * (depositRefund, the cart's total below zero) or transferred to another
   * order. Null for any other cart.
   */
  public static final Field<PosTransaction, Long> CHANGE_ORDER_ID = DEF.integer("changeOrderId",
      "change_order_id", t -> t.changeOrderId, (t, v) -> t.changeOrderId = v).readOnly();
  public static final Field<PosTransaction, String> CHANGE_REASON_CODE = DEF.string("changeReasonCode",
      "change_reason_code", t -> t.changeReasonCode, (t, v) -> t.changeReasonCode = v).readOnly().maxLength(20);
  public static final Field<PosTransaction, Long> CHANGE_APPROVED_BY_EMPLOYEE_ID = DEF.integer(
      "changeApprovedByEmployeeId", "change_approved_by_employee_id", t -> t.changeApprovedByEmployeeId,
      (t, v) -> t.changeApprovedByEmployeeId = v).readOnly();
  public static final Field<PosTransaction, BigDecimal> CANCELLED_TOTAL = DEF.amount("cancelledTotal",
      "cancelled_total", t -> t.cancelledTotal, (t, v) -> t.cancelledTotal = v).readOnly();
  public static final Field<PosTransaction, BigDecimal> DEPOSIT_REFUND = DEF.amount("depositRefund",
      "deposit_refund", t -> t.depositRefund, (t, v) -> t.depositRefund = v).readOnly();
  public static final Field<PosTransaction, Long> TRANSFER_ORDER_ID = DEF.integer("transferOrderId",
      "transfer_order_id", t -> t.transferOrderId, (t, v) -> t.transferOrderId = v).readOnly();
  public static final Field<PosTransaction, BigDecimal> TRANSFER_AMOUNT = DEF.amount("transferAmount",
      "transfer_amount", t -> t.transferAmount, (t, v) -> t.transferAmount = v).readOnly();
  /**
   * A change cart's view of its order when the change was chosen (§33.15
   * step 9f2): its open lines not held by the cart (taxes in) and its
   * deposits held. The cart's total is these, less nothing else: open +
   * the cart's lines - held.
   */
  public static final Field<PosTransaction, BigDecimal> CHANGE_OPEN_TOTAL = DEF.amount("changeOpenTotal",
      "change_open_total", t -> t.changeOpenTotal, (t, v) -> t.changeOpenTotal = v).readOnly();
  public static final Field<PosTransaction, BigDecimal> CHANGE_DEPOSITS_HELD = DEF.amount("changeDepositsHeld",
      "change_deposits_held", t -> t.changeDepositsHeld, (t, v) -> t.changeDepositsHeld = v).readOnly();

  public static final Relation<PosTransaction, PosStore> STORE_REL = DEF.manyToOne("store", () -> PosStore.DEF,
      "store_id");
  public static final Relation<PosTransaction, PosRegister> REGISTER_REL = DEF.manyToOne("register",
      () -> PosRegister.DEF, "register_id");
  public static final Relation<PosTransaction, PosSession> SESSION_REL = DEF.manyToOne("session",
      () -> PosSession.DEF, "session_id");
  public static final Relation<PosTransaction, Employee> OPENED_BY_REL = DEF.manyToOne("openedByEmployee",
      () -> Employee.DEF, "opened_by_employee_id");
  public static final Relation<PosTransaction, Customer> CUSTOMER_REL = DEF.manyToOne("customer",
      () -> Customer.DEF, "customer_id");
  public static final Relation<PosTransaction, Employee> SALES_STAFF_REL = DEF.manyToOne("salesStaff",
      () -> Employee.DEF, "sales_staff_id");
  public static final Relation<PosTransaction, Currency> CURRENCY_REL = DEF.manyToOne("currency",
      () -> Currency.DEF, "currency_id");
  public static final Relation<PosTransaction, Location> LOCATION_REL = DEF.manyToOne("location",
      () -> Location.DEF, "location_id");
  public static final Relation<PosTransaction, Employee> SUSPENDED_BY_REL = DEF.manyToOne("suspendedByEmployee",
      () -> Employee.DEF, "suspended_by_employee_id");
  public static final Relation<PosTransaction, Employee> QUOTED_BY_REL = DEF.manyToOne("quotedByEmployee",
      () -> Employee.DEF, "quoted_by_employee_id");
  public static final Relation<PosTransaction, Employee> VOIDED_BY_REL = DEF.manyToOne("voidedByEmployee",
      () -> Employee.DEF, "voided_by_employee_id");
  public static final Relation<PosTransaction, Employee> DISCOUNT_APPROVED_BY_REL = DEF.manyToOne(
      "discountApprovedByEmployee", () -> Employee.DEF, "discount_approved_by_employee_id");
  public static final Relation<PosTransaction, Employee> VOID_APPROVED_BY_REL = DEF.manyToOne(
      "voidApprovedByEmployee", () -> Employee.DEF, "void_approved_by_employee_id");
  public static final Relation<PosTransaction, PosTransaction> POST_VOID_OF_REL = DEF.manyToOne("postVoidOf",
      () -> PosTransaction.DEF, "post_void_of_id");
  public static final Relation<PosTransaction, Employee> POST_VOID_APPROVED_BY_REL = DEF.manyToOne(
      "postVoidApprovedByEmployee", () -> Employee.DEF, "post_void_approved_by_employee_id");
  public static final Relation<PosTransaction, Employee> COMPLETED_BY_REL = DEF.manyToOne(
      "completedByEmployee", () -> Employee.DEF, "completed_by_employee_id");
  public static final Relation<PosTransaction, Customer> INVOICED_CUSTOMER_REL = DEF.manyToOne(
      "invoicedCustomer", () -> Customer.DEF, "invoiced_customer_id");
  public static final Relation<PosTransaction, PosCustomerOrder> CUSTOMER_ORDER_REL = DEF.manyToOne(
      "customerOrder", () -> PosCustomerOrder.DEF, "customer_order_id");
  public static final Relation<PosTransaction, PosCustomerOrder> DEPOSIT_ORDER_REL = DEF.manyToOne(
      "depositOrder", () -> PosCustomerOrder.DEF, "deposit_order_id");
  public static final Relation<PosTransaction, PosCustomerOrder> PICKUP_ORDER_REL = DEF.manyToOne(
      "pickupOrder", () -> PosCustomerOrder.DEF, "pickup_order_id");
  public static final Relation<PosTransaction, Employee> DEPOSIT_APPROVED_BY_REL = DEF.manyToOne(
      "depositApprovedByEmployee", () -> Employee.DEF, "deposit_approved_by_employee_id");
  public static final Relation<PosTransaction, PosReceiptPrint> RECEIPT_PRINTS_REL = DEF.oneToMany(
      "receiptPrints", () -> PosReceiptPrint.DEF, "transaction_id");
  /** Its payments, voided and refused ones included (§33.5). */
  public static final Relation<PosTransaction, PosPayment> PAYMENTS_REL = DEF.oneToMany("payments",
      () -> PosPayment.DEF, "transaction_id");

  static {
    List<Field<PosTransaction, BigDecimal>> amounts = List.of(SUBTOTAL, LINE_DISCOUNT_TOTAL, ORDER_DISCOUNT_TOTAL,
        GST_AMOUNT, HST_AMOUNT, QST_AMOUNT, PST_AMOUNT, TAX_TOTAL, TOTAL);
    for (Field<PosTransaction, BigDecimal> f : amounts) {
      f.money(CURRENCY_ID).rounded();
      f.defaultValue(BigDecimal.ZERO); // computed on every save; zero until the first lines
    }
    for (Field<PosTransaction, BigDecimal> f : List.of(DISCOUNT_AMOUNT, PAID_AMOUNT, CHANGE_GIVEN, CASH_ROUNDING,
        ON_ACCOUNT_AMOUNT, ACCOUNT_BALANCE, RETURNED_TOTAL, ADJUSTED_TOTAL, ACCOUNT_PAYMENT, ORDER_PAYMENT,
        DEPOSIT_AMOUNT, PICKUP_TOTAL, DEPOSIT_APPLIED, CANCELLED_TOTAL, DEPOSIT_REFUND, TRANSFER_AMOUNT,
        CHANGE_OPEN_TOTAL, CHANGE_DEPOSITS_HELD)) {
      f.money(CURRENCY_ID).rounded();
    }
    INVOICE_ID.references(() -> PostedSalesInvoice.DEF);
    JOURNAL_ENTRY_ID.references(() -> JournalEntry.DEF);
    REGISTER_ENTRY_ID.references(() -> SalesRegisterEntry.DEF);
    IS_QUOTE.defaultValue(Boolean.FALSE);
    IS_ORDER.defaultValue(Boolean.FALSE);
    DEF.titleField(RECEIPT_NO)
        .listColumns(STORE_ID, REGISTER_ID, STATUS, RECEIPT_NO, CUSTOMER_ID, OPENED_BY_EMPLOYEE_ID, TOTAL)
        .defaultSort(SortKey.desc(DEF.id()));
  }

  private Long lineCount;
  private BigDecimal returnedTotal;
  private BigDecimal adjustedTotal;
  private Boolean linesApproved;
  private Long storeId;
  private Long registerId;
  private Long sessionId;
  private TransactionStatus status;
  private Boolean isQuote;
  private String quoteNo;
  private Instant quotedAt;
  private Long quotedByEmployeeId;
  private LocalDate quotedOn;
  private Boolean isOrder;
  private Fulfillment fulfillment;
  private LocalDate requestedDate;
  private String deliveryAddressLine1;
  private String deliveryAddressLine2;
  private String deliveryCity;
  private String deliveryProvinceCode;
  private String deliveryPostalCode;
  private String deliveryCountryCode;
  private Long customerOrderId;
  private Long openedByEmployeeId;
  private Long customerId;
  private Long salesStaffId;
  private Long currencyId;
  private String placeOfSupply;
  private String taxExemptionCode;
  private String taxExemptionNumber;
  private String taxExemptionHolder;
  private Long locationId;
  private String note;
  private BigDecimal discountPercent;
  private BigDecimal discountAmount;
  private String discountReasonCode;
  private Long discountApprovedByEmployeeId;
  private BigDecimal lineDiscountTotal;
  private BigDecimal orderDiscountTotal;
  private Long voidApprovedByEmployeeId;
  private Long postVoidOfId;
  private String postVoidReasonCode;
  private Long postVoidApprovedByEmployeeId;
  private BigDecimal subtotal;
  private BigDecimal gstAmount;
  private BigDecimal hstAmount;
  private BigDecimal qstAmount;
  private BigDecimal pstAmount;
  private BigDecimal taxTotal;
  private BigDecimal total;
  private Instant suspendedAt;
  private Long suspendedByEmployeeId;
  private Instant voidedAt;
  private Long voidedByEmployeeId;
  private String voidReasonCode;
  private String voidNote;
  private String receiptNo;
  private LocalDate businessDate;
  private Instant completedAt;
  private Long completedByEmployeeId;
  private Long invoicedCustomerId;
  private Long invoiceId;
  private Long journalEntryId;
  private Long registerEntryId;
  private BigDecimal paidAmount;
  private BigDecimal changeGiven;
  private BigDecimal cashRounding;
  private BigDecimal onAccountAmount;
  private LocalDate accountDueDate;
  private BigDecimal accountBalance;
  private BigDecimal accountPayment;
  private Long depositOrderId;
  private BigDecimal orderPayment;
  private BigDecimal depositAmount;
  private Long depositApprovedByEmployeeId;
  private Long pickupOrderId;
  private BigDecimal pickupTotal;
  private BigDecimal depositApplied;
  private Long changeOrderId;
  private String changeReasonCode;
  private Long changeApprovedByEmployeeId;
  private BigDecimal cancelledTotal;
  private BigDecimal depositRefund;
  private Long transferOrderId;
  private BigDecimal transferAmount;
  private BigDecimal changeOpenTotal;
  private BigDecimal changeDepositsHeld;
}
