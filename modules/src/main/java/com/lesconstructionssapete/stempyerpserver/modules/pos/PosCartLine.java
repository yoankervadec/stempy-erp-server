package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.Location;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.Product;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.units.UnitOfMeasure;
import com.lesconstructionssapete.stempyerpserver.modules.sales.PostedSalesInvoiceLine;
import com.lesconstructionssapete.stempyerpserver.modules.staff.Employee;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A line of a cart on a till (docs/ARCHITECTURE.md §33.4), a product or a
 * payment, mixed as the till shows them: the products first, then the
 * payments as they are taken.
 *
 * <p>
 * A product (SALE, RETURN, PRICE_ADJUSTMENT), by barcode or search, its
 * quantity, and the cashier's price override and discount with their reasons
 * (§32.5, step 4f). Everything else is the server's: the description, unit
 * and tax category from the product, the list price from PricingApi on the
 * business date, the amounts, the share of the cart's discount, the
 * approver. A SALE line is in the unit its barcode was scanned in, else the
 * product's sales unit, or in any sellable unit of the product the till
 * names (§33.15 step 6b); its conversion to the stock unit is the one in
 * force when the unit was chosen (§33.17).
 *
 * <p>
 * A PAYMENT (§33.5), as it is taken: a split payment is several. Written by
 * the payment routes only (/pos/carts/{id}/payments, PosCheckoutRepository),
 * never by the cart's document. Never deleted: one taken back is VOIDED. The
 * change and the cash rounding are the transaction's.
 */
public final class PosCartLine extends StandardEntity {

  public static final EntityDefinition<PosCartLine> DEF = Entities.define("posCartLine",
      "pos_cart_lines", PosCartLine::new);

  public static final Field<PosCartLine, Long> TRANSACTION_ID = DEF.integer("transactionId",
      "transaction_id", l -> l.transactionId, (l, v) -> l.transactionId = v).required().immutable();
  public static final Field<PosCartLine, Long> LINE_NO = DEF.integer("lineNo", "line_no", l -> l.lineNo,
      (l, v) -> l.lineNo = v).readOnly();
  /** SALE (the default), RETURN or PRICE_ADJUSTMENT, given when the line is added (§33.10); PAYMENT: the server's. */
  public static final Field<PosCartLine, LineKind> LINE_KIND = DEF.enumeration("lineKind", "line_kind",
      LineKind.class, l -> l.lineKind, (l, v) -> l.lineKind = v).immutable();
  /**
   * A RETURN's: the line it brings back, of a completed transaction's
   * posted invoice (§33.10). Its product, description, unit, tax category, sales staff and
   * price are that line's, as it was paid for. A PRICE_ADJUSTMENT's: the
   * line whose price dropped since (step 5c).
   */
  public static final Field<PosCartLine, Long> RETURN_OF_LINE_ID = DEF.integer("returnOfLineId",
      "return_of_line_id", l -> l.returnOfLineId, (l, v) -> l.returnOfLineId = v).immutable();
  /**
   * A RETURN's: the location of the store's site its goods go back to. A SALE line of an order's (step
   * 9d1): the sellable location of the store's site its stock comes from. None: the cart's (the store's default).
   */
  public static final Field<PosCartLine, Long> LOCATION_ID = DEF.integer("locationId", "location_id",
      l -> l.locationId, (l, v) -> l.locationId = v);
  /**
   * A change cart's copy of the order line it replaces (§33.15 step 9f2):
   * the line's product, unit and quantity, its price as taken unless
   * overridden, its source changeable. Put there by the order-change route.
   */
  public static final Field<PosCartLine, Long> REPLACES_ORDER_LINE_ID = DEF.integer("replacesOrderLineId",
      "replaces_order_line_id", l -> l.replacesOrderLineId, (l, v) -> l.replacesOrderLineId = v).immutable();
  public static final Field<PosCartLine, Long> PRODUCT_ID = DEF.integer("productId", "product_id",
      l -> l.productId, (l, v) -> l.productId = v).required().immutable();
  /** The barcode scanned, as stored; none when the product was searched or typed. */
  public static final Field<PosCartLine, String> BARCODE = DEF.string("barcode", "barcode",
      l -> l.barcode, (l, v) -> l.barcode = v).immutable().maxLength(48);
  public static final Field<PosCartLine, String> DESCRIPTION = DEF.string("description", "description",
      l -> l.description, (l, v) -> l.description = v).readOnly();
  public static final Field<PosCartLine, BigDecimal> QUANTITY = DEF.quantity("quantity", "quantity",
      l -> l.quantity, (l, v) -> l.quantity = v).required();
  /**
   * A sellable unit of the product (§33.17): none given, the scan's or the
   * sales unit. A RETURN or PRICE_ADJUSTMENT is in the unit of the line it
   * credits, which never changes.
   */
  public static final Field<PosCartLine, Long> UNIT_OF_MEASURE_ID = DEF.integer("unitOfMeasureId",
      "unit_of_measure_id", l -> l.unitOfMeasureId, (l, v) -> l.unitOfMeasureId = v);
  /** unitQuantity of the line's unit = stockQuantity of the product's stock unit (§33.17). */
  public static final Field<PosCartLine, BigDecimal> UNIT_QUANTITY = DEF.quantity("unitQuantity",
      "unit_quantity", l -> l.unitQuantity, (l, v) -> l.unitQuantity = v).readOnly();
  public static final Field<PosCartLine, BigDecimal> STOCK_QUANTITY = DEF.quantity("stockQuantity",
      "stock_quantity", l -> l.stockQuantity, (l, v) -> l.stockQuantity = v).readOnly();
  /** The product's price on the business date, per its price unit. */
  public static final Field<PosCartLine, BigDecimal> PRICE_UNIT_PRICE = DEF.unitPrice("priceUnitPrice",
      "price_unit_price", l -> l.priceUnitPrice, (l, v) -> l.priceUnitPrice = v).readOnly();
  /** That price in the line's unit, to the cent: what the line charges unless overridden. */
  public static final Field<PosCartLine, BigDecimal> LIST_PRICE = DEF.unitPrice("listPrice", "list_price",
      l -> l.listPrice, (l, v) -> l.listPrice = v).readOnly();
  /**
   * A SALE line's past price (§33.10, step 5c): the list price is the
   * product's on this date, not today's; null: today's. Set by the historical
   * price action (pos.price.historical, or an approval), with a reason.
   */
  public static final Field<PosCartLine, LocalDate> PRICE_DATE = DEF.date("priceDate", "price_date",
      l -> l.priceDate, (l, v) -> l.priceDate = v);
  /** Why the line takes a past price: an enabled PAST_PRICE reason code, required with priceDate. */
  public static final Field<PosCartLine, String> PRICE_DATE_REASON_CODE = DEF.string("priceDateReasonCode",
      "price_date_reason_code", l -> l.priceDateReasonCode, (l, v) -> l.priceDateReasonCode = v).maxLength(20);
  /** Who approved the past price when the cashier lacks pos.price.historical; none: the cashier holds it. */
  public static final Field<PosCartLine, Long> PRICE_DATE_APPROVED_BY_EMPLOYEE_ID = DEF.integer(
      "priceDateApprovedByEmployeeId", "price_date_approved_by_employee_id", l -> l.priceDateApprovedByEmployeeId,
      (l, v) -> l.priceDateApprovedByEmployeeId = v).readOnly();
  /**
   * A quoted sale line's (§33.15 step 9c): the date its quote was saved. Its
   * list price is then the one saved, on every later save, its sale
   * included, while its unit and its price date stay; null: priced on every
   * save.
   */
  public static final Field<PosCartLine, LocalDate> QUOTED_ON = DEF.date("quotedOn", "quoted_on",
      l -> l.quotedOn, (l, v) -> l.quotedOn = v).readOnly();
  /**
   * The price charged before the discount: the list price, or an override,
   * kept while the line has a price override reason (§32.5, step 4f).
   */
  public static final Field<PosCartLine, BigDecimal> UNIT_PRICE = DEF.unitPrice("unitPrice", "unit_price",
      l -> l.unitPrice, (l, v) -> l.unitPrice = v).min("0");
  public static final Field<PosCartLine, String> PRICE_OVERRIDE_REASON_CODE = DEF.string(
      "priceOverrideReasonCode", "price_override_reason_code", l -> l.priceOverrideReasonCode,
      (l, v) -> l.priceOverrideReasonCode = v).maxLength(20);
  /** The line's discount, a percentage of quantity x unit price, or an amount for the line: one or the other. */
  public static final Field<PosCartLine, BigDecimal> DISCOUNT_PERCENT = DEF.percent("discountPercent",
      "discount_percent", l -> l.discountPercent, (l, v) -> l.discountPercent = v).scale(2).min("0").max("100");
  public static final Field<PosCartLine, BigDecimal> DISCOUNT_AMOUNT = DEF.amount("discountAmount",
      "discount_amount", l -> l.discountAmount, (l, v) -> l.discountAmount = v).min("0");
  public static final Field<PosCartLine, String> DISCOUNT_REASON_CODE = DEF.string("discountReasonCode",
      "discount_reason_code", l -> l.discountReasonCode, (l, v) -> l.discountReasonCode = v).maxLength(20);
  /** The line's share of the cart's discount. */
  public static final Field<PosCartLine, BigDecimal> ORDER_DISCOUNT_AMOUNT = DEF.amount(
      "orderDiscountAmount", "order_discount_amount", l -> l.orderDiscountAmount,
      (l, v) -> l.orderDiscountAmount = v).readOnly();
  /** Who approved what the line asks above the cashier's limits (§33.15 step 4f); none: within them. */
  public static final Field<PosCartLine, Long> APPROVED_BY_EMPLOYEE_ID = DEF.integer(
      "approvedByEmployeeId", "approved_by_employee_id", l -> l.approvedByEmployeeId,
      (l, v) -> l.approvedByEmployeeId = v).readOnly();
  public static final Field<PosCartLine, String> TAX_CATEGORY_CODE = DEF.string("taxCategoryCode",
      "tax_category_code", l -> l.taxCategoryCode, (l, v) -> l.taxCategoryCode = v).readOnly();
  public static final Field<PosCartLine, BigDecimal> LINE_AMOUNT = DEF.amount("lineAmount", "line_amount",
      l -> l.lineAmount, (l, v) -> l.lineAmount = v).readOnly();
  public static final Field<PosCartLine, BigDecimal> TAX_AMOUNT = DEF.amount("taxAmount", "tax_amount",
      l -> l.taxAmount, (l, v) -> l.taxAmount = v).readOnly();
  /** Who this line is allocated to (§33.11); none: the transaction's. A RETURN's is the line it brings back's. */
  public static final Field<PosCartLine, Long> SALES_STAFF_ID = DEF.integer("salesStaffId",
      "sales_staff_id", l -> l.salesStaffId, (l, v) -> l.salesStaffId = v);

  // ---- a PAYMENT line's (§33.5): null on any other; its description is its tender's name ----

  /** 1, 2, 3... per transaction. */
  public static final Field<PosCartLine, Long> PAYMENT_NO = DEF.integer("paymentNo", "payment_no",
      l -> l.paymentNo, (l, v) -> l.paymentNo = v).readOnly();
  public static final Field<PosCartLine, Long> TENDER_TYPE_ID = DEF.integer("tenderTypeId",
      "tender_type_id", l -> l.tenderTypeId, (l, v) -> l.tenderTypeId = v).readOnly();
  /**
   * What the customer handed over in that tender; below zero: a refund
   * (§33.10). Apart from lineAmount, so the lines' sum is what was sold.
   */
  public static final Field<PosCartLine, BigDecimal> PAYMENT_AMOUNT = DEF.amount("paymentAmount",
      "payment_amount", l -> l.paymentAmount, (l, v) -> l.paymentAmount = v).readOnly();
  /** A cheque's number; a card's approval code. */
  public static final Field<PosCartLine, String> PAYMENT_REFERENCE = DEF.string("paymentReference",
      "payment_reference", l -> l.paymentReference, (l, v) -> l.paymentReference = v).readOnly().maxLength(50);
  /** The bank a cheque is drawn on. */
  public static final Field<PosCartLine, String> PAYMENT_BANK = DEF.string("paymentBank", "payment_bank",
      l -> l.paymentBank, (l, v) -> l.paymentBank = v).readOnly().maxLength(100);
  /** A card's last 4 digits, as the terminal shows them. */
  public static final Field<PosCartLine, String> CARD_LAST4 = DEF.string("cardLast4", "card_last4",
      l -> l.cardLast4, (l, v) -> l.cardLast4 = v).readOnly().maxLength(4);
  /** Only APPROVED counts as paid. */
  public static final Field<PosCartLine, PaymentStatus> PAYMENT_STATUS = DEF.enumeration("paymentStatus",
      "payment_status", PaymentStatus.class, l -> l.paymentStatus, (l, v) -> l.paymentStatus = v).readOnly();
  /** Why the card terminal didn't take it, in its own words. */
  public static final Field<PosCartLine, String> TERMINAL_MESSAGE = DEF.string("terminalMessage",
      "terminal_message", l -> l.terminalMessage, (l, v) -> l.terminalMessage = v).readOnly().maxLength(100);
  /** Who took it. */
  public static final Field<PosCartLine, Long> TAKEN_BY_EMPLOYEE_ID = DEF.integer("takenByEmployeeId",
      "taken_by_employee_id", l -> l.takenByEmployeeId, (l, v) -> l.takenByEmployeeId = v).readOnly();
  /** Taken back before the cart completed: when, and by whom. */
  public static final Field<PosCartLine, Instant> VOIDED_AT = DEF.instant("voidedAt", "voided_at",
      l -> l.voidedAt, (l, v) -> l.voidedAt = v).readOnly();
  public static final Field<PosCartLine, Long> VOIDED_BY_EMPLOYEE_ID = DEF.integer("voidedByEmployeeId",
      "voided_by_employee_id", l -> l.voidedByEmployeeId, (l, v) -> l.voidedByEmployeeId = v).readOnly();

  public static final Relation<PosCartLine, PosCart> TRANSACTION_REL = DEF.manyToOne("transaction",
      () -> PosCart.DEF, "transaction_id");
  public static final Relation<PosCartLine, Product> PRODUCT_REL = DEF.manyToOne("product",
      () -> Product.DEF, "product_id");
  public static final Relation<PosCartLine, UnitOfMeasure> UNIT_OF_MEASURE_REL = DEF.manyToOne(
      "unitOfMeasure", () -> UnitOfMeasure.DEF, "unit_of_measure_id");
  public static final Relation<PosCartLine, Employee> SALES_STAFF_REL = DEF.manyToOne("salesStaff",
      () -> Employee.DEF, "sales_staff_id");
  public static final Relation<PosCartLine, Employee> APPROVED_BY_REL = DEF.manyToOne("approvedByEmployee",
      () -> Employee.DEF, "approved_by_employee_id");
  public static final Relation<PosCartLine, Employee> PRICE_DATE_APPROVED_BY_REL = DEF.manyToOne(
      "priceDateApprovedByEmployee", () -> Employee.DEF, "price_date_approved_by_employee_id");
  public static final Relation<PosCartLine, PostedSalesInvoiceLine> RETURN_OF_REL = DEF.manyToOne("returnOf",
      () -> PostedSalesInvoiceLine.DEF, "return_of_line_id");
  public static final Relation<PosCartLine, Location> LOCATION_REL = DEF.manyToOne("location",
      () -> Location.DEF, "location_id");
  public static final Relation<PosCartLine, TenderType> TENDER_TYPE_REL = DEF.manyToOne("tenderType",
      () -> TenderType.DEF, "tender_type_id");
  public static final Relation<PosCartLine, Employee> TAKEN_BY_REL = DEF.manyToOne("takenByEmployee",
      () -> Employee.DEF, "taken_by_employee_id");
  public static final Relation<PosCartLine, Employee> VOIDED_BY_REL = DEF.manyToOne("voidedByEmployee",
      () -> Employee.DEF, "voided_by_employee_id");

  static {
    LINE_KIND.defaultValue(LineKind.SALE);
    for (Field<PosCartLine, BigDecimal> f : List.of(PRICE_UNIT_PRICE, LIST_PRICE, UNIT_PRICE)) {
      f.money(TRANSACTION_REL, PosCart.CURRENCY_ID);
    }
    for (Field<PosCartLine, BigDecimal> f : List.of(DISCOUNT_AMOUNT, ORDER_DISCOUNT_AMOUNT)) {
      f.money(TRANSACTION_REL, PosCart.CURRENCY_ID).rounded();
    }
    PAYMENT_AMOUNT.money(TRANSACTION_REL, PosCart.CURRENCY_ID).rounded();
    ORDER_DISCOUNT_AMOUNT.defaultValue(BigDecimal.ZERO);
    for (Field<PosCartLine, BigDecimal> f : List.of(LINE_AMOUNT, TAX_AMOUNT)) {
      f.money(TRANSACTION_REL, PosCart.CURRENCY_ID).rounded();
      f.defaultValue(BigDecimal.ZERO);
    }
    DEF.listColumns(LINE_NO, LINE_KIND, PRODUCT_ID, DESCRIPTION, QUANTITY, UNIT_PRICE, DISCOUNT_PERCENT, LINE_AMOUNT,
        PAYMENT_AMOUNT, PAYMENT_STATUS)
        .defaultSort(SortKey.asc(LINE_NO));
  }

  private Long transactionId;
  private Long lineNo;
  private LineKind lineKind;
  private Long returnOfLineId;
  private Long locationId;
  private Long productId;
  private String barcode;
  private String description;
  private BigDecimal quantity;
  private Long replacesOrderLineId;
  private Long unitOfMeasureId;
  private BigDecimal unitQuantity;
  private BigDecimal stockQuantity;
  private BigDecimal priceUnitPrice;
  private BigDecimal listPrice;
  private LocalDate priceDate;
  private String priceDateReasonCode;
  private Long priceDateApprovedByEmployeeId;
  private LocalDate quotedOn;
  private BigDecimal unitPrice;
  private String priceOverrideReasonCode;
  private BigDecimal discountPercent;
  private BigDecimal discountAmount;
  private String discountReasonCode;
  private BigDecimal orderDiscountAmount;
  private Long approvedByEmployeeId;
  private String taxCategoryCode;
  private BigDecimal lineAmount;
  private BigDecimal taxAmount;
  private Long salesStaffId;
  private Long paymentNo;
  private Long tenderTypeId;
  private BigDecimal paymentAmount;
  private String paymentReference;
  private String paymentBank;
  private String cardLast4;
  private PaymentStatus paymentStatus;
  private String terminalMessage;
  private Long takenByEmployeeId;
  private Instant voidedAt;
  private Long voidedByEmployeeId;
}
