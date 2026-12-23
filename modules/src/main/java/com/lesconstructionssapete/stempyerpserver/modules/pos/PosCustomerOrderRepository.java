package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Insert;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * Customer orders taken at the register (docs/ARCHITECTURE.md §33.8, §33.15
 * step 9d1): what an order cart says beyond what completing a sale reads,
 * and the customer order and its lines as its completion writes them. No
 * rules.
 */
public class PosCustomerOrderRepository {

  /** An order cart's own fields, and its taxes per kind. */
  public record CartOrder(long storeId, Fulfillment fulfillment, LocalDate requestedDate,
      String deliveryAddressLine1, String deliveryAddressLine2, String deliveryCity, String deliveryProvinceCode,
      String deliveryPostalCode, String deliveryCountryCode, String note, BigDecimal gstAmount,
      BigDecimal hstAmount, BigDecimal qstAmount, BigDecimal pstAmount) {
  }

  /** The order a cart completes into: its header, from the cart. */
  public record NewOrder(long companyId, String orderNo, long customerId, long storeId, long transactionId,
      long takenByEmployeeId, Long salesStaffId, LocalDate orderDate, CartOrder cart, long currencyId,
      String placeOfSupply, String taxExemptionCode, String taxExemptionNumber, String taxExemptionHolder,
      BigDecimal discountPercent, BigDecimal discountAmount, String discountReasonCode, BigDecimal subtotal,
      BigDecimal lineDiscountTotal, BigDecimal orderDiscountTotal, BigDecimal taxTotal, BigDecimal total,
      Instant at, long userId) {
  }

  /** A line as its cart line was, with its source and the sales order line that carries it. */
  public record NewLine(long lineNo, long productId, String description, BigDecimal quantity, long unitOfMeasureId,
      BigDecimal unitQuantity, BigDecimal stockQuantity, BigDecimal listPrice, BigDecimal unitPrice,
      String priceOverrideReasonCode, BigDecimal discountPercent, BigDecimal discountAmount,
      String discountReasonCode, BigDecimal orderDiscountAmount, String taxCategoryCode, BigDecimal lineAmount,
      BigDecimal taxAmount, Long salesStaffId, long sourceLocationId, long salesOrderId, long salesOrderLineId) {
  }

  /**
   * A customer order as a deposit on it or a pickup of it needs it (§33.15
   * steps 9d2, 9e).
   *
   * @param depositApplied what its deposits paid of its invoices so far
   * @param fulfilledTotal what its lines posted so far came to as taken, taxes in
   */
  public record OrderToPay(long id, String orderNo, CustomerOrderStatus status, long customerId, BigDecimal total,
      BigDecimal depositTotal, long storeId, Fulfillment fulfillment, BigDecimal depositApplied,
      BigDecimal fulfilledTotal) {

    /**
     * What is left to pay on it: its total less its deposits, less what its
     * invoices took beyond them (the lines posted, less the deposits applied).
     */
    public BigDecimal balance() {
      return total.subtract(depositTotal).subtract(fulfilledTotal.subtract(depositApplied));
    }

    /** What its deposits still hold, not applied yet. */
    public BigDecimal depositsHeld() {
      return depositTotal.subtract(depositApplied);
    }

    public boolean open() {
      return status == CustomerOrderStatus.OPEN || status == CustomerOrderStatus.PARTLY_FULFILLED;
    }
  }

  /** A live customer order of the company; lock: FOR UPDATE, so deposits and pickups on it run one by one. */
  public Optional<OrderToPay> orderToPay(UnitOfWork uow, long companyId, long orderId, boolean lock) {
    return Jdbc.queryFirst(uow, """
        SELECT o.id, o.order_no, o.status, o.customer_id, o.total, o.deposit_total, o.store_id, o.fulfillment,
               o.deposit_applied,
               (SELECT COALESCE(SUM(l.line_amount + l.tax_amount), 0) FROM pos_customer_order_lines l
                WHERE l.company_id = o.company_id AND l.order_id = o.id AND l.invoice_id IS NOT NULL
                  AND l.deleted_at IS NULL) AS fulfilled_total
        FROM pos_customer_orders o
        WHERE o.company_id = ? AND o.id = ? AND o.deleted_at IS NULL""" + (lock ? " FOR UPDATE" : ""),
        rs -> new OrderToPay(rs.getLong("id"), rs.getString("order_no"),
            CustomerOrderStatus.valueOf(rs.getString("status")), rs.getLong("customer_id"),
            rs.getBigDecimal("total"), rs.getBigDecimal("deposit_total"), rs.getLong("store_id"),
            Fulfillment.valueOf(rs.getString("fulfillment")), rs.getBigDecimal("deposit_applied"),
            rs.getBigDecimal("fulfilled_total")),
        companyId, orderId);
  }

  // ---- fulfilling (§33.15 step 9e) ----

  /** The live order with this number. */
  public Optional<Long> idOf(UnitOfWork uow, long companyId, String orderNo) {
    return Jdbc.queryFirst(uow, """
        SELECT id FROM pos_customer_orders WHERE company_id = ? AND order_no = ? AND deleted_at IS NULL""",
        rs -> rs.getLong(1), companyId, orderNo);
  }

  /**
   * A line of a customer order as a pickup sees it.
   *
   * @param pickupTransactionId the cart holding it, or that took it; null: none
   * @param holderOpen          that cart is still OPEN or SUSPENDED
   */
  public record OrderLineToFulfil(long id, long lineNo, long productId, String description, BigDecimal quantity,
      String unitCode, BigDecimal unitPrice, BigDecimal lineAmount, BigDecimal taxAmount, long sourceLocationId,
      long salesOrderId, long salesOrderLineId, Long pickupTransactionId, boolean holderOpen, Long invoiceId,
      String invoiceNo, LocalDate fulfilledOn) {

    public boolean fulfilled() {
      return invoiceId != null;
    }
  }

  private static final String LINE_SELECT = """
      SELECT l.id, l.line_no, l.product_id, l.description, l.quantity, u.code AS unit_code, l.unit_price,
             l.line_amount, l.tax_amount, l.source_location_id, l.sales_order_id, l.sales_order_line_id,
             l.pickup_transaction_id, t.status IN ('OPEN', 'SUSPENDED') AS holder_open, l.invoice_id, l.invoice_no,
             l.fulfilled_on
      FROM pos_customer_order_lines l
      JOIN units_of_measure u ON u.company_id = l.company_id AND u.id = l.unit_of_measure_id
      LEFT JOIN pos_transactions t ON t.company_id = l.company_id AND t.id = l.pickup_transaction_id
      """;

  private static OrderLineToFulfil lineToFulfil(java.sql.ResultSet rs) throws java.sql.SQLException {
    return new OrderLineToFulfil(rs.getLong("id"), rs.getLong("line_no"), rs.getLong("product_id"),
        rs.getString("description"), rs.getBigDecimal("quantity"), rs.getString("unit_code"),
        rs.getBigDecimal("unit_price"), rs.getBigDecimal("line_amount"), rs.getBigDecimal("tax_amount"),
        rs.getLong("source_location_id"), rs.getLong("sales_order_id"), rs.getLong("sales_order_line_id"),
        rs.getObject("pickup_transaction_id", Long.class), rs.getBoolean("holder_open"),
        rs.getObject("invoice_id", Long.class), rs.getString("invoice_no"),
        rs.getObject("fulfilled_on", LocalDate.class));
  }

  /** The order's live lines, by line number. */
  public List<OrderLineToFulfil> orderLines(UnitOfWork uow, long companyId, long orderId) {
    return Jdbc.queryList(uow, LINE_SELECT + """
        WHERE l.company_id = ? AND l.order_id = ? AND l.deleted_at IS NULL ORDER BY l.line_no""",
        PosCustomerOrderRepository::lineToFulfil, companyId, orderId);
  }

  /** The lines a pickup cart holds, or took, by line number. */
  public List<OrderLineToFulfil> pickupLines(UnitOfWork uow, long companyId, long transactionId) {
    return Jdbc.queryList(uow, LINE_SELECT + """
        WHERE l.company_id = ? AND l.pickup_transaction_id = ? AND l.deleted_at IS NULL ORDER BY l.line_no""",
        PosCustomerOrderRepository::lineToFulfil, companyId, transactionId);
  }

  /** The lines the cart held and didn't take go back to the order: none held. */
  public void releaseLines(UnitOfWork uow, long companyId, long transactionId, Instant at, long userId) {
    Jdbc.update(uow, """
        UPDATE pos_customer_order_lines SET pickup_transaction_id = NULL, version = version + 1, updated_at = ?,
          updated_by = ?
        WHERE company_id = ? AND pickup_transaction_id = ? AND invoice_id IS NULL""",
        at, userId, companyId, transactionId);
  }

  /** These lines held by the cart. */
  public void holdLines(UnitOfWork uow, long companyId, long transactionId, List<Long> lineIds, Instant at,
      long userId) {
    for (long lineId : lineIds) {
      Jdbc.update(uow, """
          UPDATE pos_customer_order_lines SET pickup_transaction_id = ?, version = version + 1, updated_at = ?,
            updated_by = ?
          WHERE company_id = ? AND id = ?""", transactionId, at, userId, companyId, lineId);
    }
  }

  /** What a pickup cart takes, and its total: set by the pickup route only. */
  public void setPickup(UnitOfWork uow, long companyId, long transactionId, Long orderId, Long customerId,
      PickupAmounts amounts, Instant at, long userId) {
    int n = Jdbc.update(uow, """
        UPDATE pos_transactions SET pickup_order_id = ?, customer_id = ?, pickup_total = ?, deposit_applied = ?,
          subtotal = ?, gst_amount = ?, hst_amount = ?, qst_amount = ?, pst_amount = ?, tax_total = ?, total = ?,
          version = version + 1, updated_at = ?, updated_by = ?
        WHERE company_id = ? AND id = ? AND status = 'OPEN'""", orderId, customerId,
        orderId == null ? null : amounts.total(), orderId == null ? null : amounts.depositApplied(),
        amounts.subtotal(), amounts.gst(), amounts.hst(), amounts.qst(), amounts.pst(), amounts.taxTotal(),
        amounts.total().subtract(amounts.depositApplied()), at, userId, companyId, transactionId);
    if (n != 1) {
      throw new IllegalStateException("Cart " + transactionId + " isn't open");
    }
  }

  /** A pickup's invoices as quoted, and what the order's deposits pay of them. */
  public record PickupAmounts(BigDecimal subtotal, BigDecimal gst, BigDecimal hst, BigDecimal qst, BigDecimal pst,
      BigDecimal taxTotal, BigDecimal total, BigDecimal depositApplied) {

    public static PickupAmounts none() {
      BigDecimal z = BigDecimal.ZERO;
      return new PickupAmounts(z, z, z, z, z, z, z, z);
    }
  }

  /** Sales order lines posted into an invoice: the customer order's lines they carry, fulfilled on {@code date}. */
  public int fulfil(UnitOfWork uow, long companyId, long orderId, List<Long> salesOrderLineIds, long invoiceId,
      String invoiceNo, LocalDate date, Long pickupTransactionId, Instant at, long userId) {
    int n = 0;
    for (long lineId : salesOrderLineIds) {
      n += Jdbc.update(uow, """
          UPDATE pos_customer_order_lines SET invoice_id = ?, invoice_no = ?, fulfilled_on = ?,
            pickup_transaction_id = COALESCE(?, pickup_transaction_id), version = version + 1, updated_at = ?,
            updated_by = ?
          WHERE company_id = ? AND order_id = ? AND sales_order_line_id = ? AND invoice_id IS NULL""",
          invoiceId, invoiceNo, date, pickupTransactionId, at, userId, companyId, orderId, lineId);
    }
    return n;
  }

  /**
   * The order once lines of it posted: the deposits they applied added, its
   * status from its lines (FULFILLED when none is left, else
   * PARTLY_FULFILLED). Returns the status. The caller holds its lock.
   */
  public CustomerOrderStatus afterFulfilment(UnitOfWork uow, long companyId, long orderId,
      BigDecimal depositApplied, Instant at, long userId) {
    int left = Jdbc.queryFirst(uow, """
        SELECT COUNT(*) FROM pos_customer_order_lines
        WHERE company_id = ? AND order_id = ? AND invoice_id IS NULL AND deleted_at IS NULL""",
        rs -> rs.getInt(1), companyId, orderId).orElse(0);
    CustomerOrderStatus status = left == 0 ? CustomerOrderStatus.FULFILLED : CustomerOrderStatus.PARTLY_FULFILLED;
    int n = Jdbc.update(uow, """
        UPDATE pos_customer_orders SET deposit_applied = deposit_applied + ?, status = ?, version = version + 1,
          updated_at = ?, updated_by = ?
        WHERE company_id = ? AND id = ? AND deleted_at IS NULL""", depositApplied, status.name(), at, userId,
        companyId, orderId);
    if (n != 1) {
      throw new IllegalStateException("Customer order " + orderId + " is gone");
    }
    return status;
  }

  /** A deposit added to the order's total of deposits; the caller holds the order's lock. */
  public void addDeposit(UnitOfWork uow, long companyId, long orderId, BigDecimal amount, Instant at, long userId) {
    int n = Jdbc.update(uow, """
        UPDATE pos_customer_orders SET deposit_total = deposit_total + ?, version = version + 1, updated_at = ?,
          updated_by = ?
        WHERE company_id = ? AND id = ? AND deleted_at IS NULL""", amount, at, userId, companyId, orderId);
    if (n != 1) {
      throw new IllegalStateException("Customer order " + orderId + " is gone");
    }
  }

  public Optional<CartOrder> cartOrder(UnitOfWork uow, long companyId, long transactionId) {
    return Select.from(PosTransaction.DEF).where(PosTransaction.DEF.id().eq(transactionId)).first(uow, companyId)
        .map(t -> new CartOrder(PosTransaction.STORE_ID.get(t), PosTransaction.FULFILLMENT.get(t),
            PosTransaction.REQUESTED_DATE.get(t), PosTransaction.DELIVERY_ADDRESS_LINE1.get(t),
            PosTransaction.DELIVERY_ADDRESS_LINE2.get(t), PosTransaction.DELIVERY_CITY.get(t),
            PosTransaction.DELIVERY_PROVINCE_CODE.get(t), PosTransaction.DELIVERY_POSTAL_CODE.get(t),
            PosTransaction.DELIVERY_COUNTRY_CODE.get(t), PosTransaction.NOTE.get(t),
            PosTransaction.GST_AMOUNT.get(t), PosTransaction.HST_AMOUNT.get(t), PosTransaction.QST_AMOUNT.get(t),
            PosTransaction.PST_AMOUNT.get(t)));
  }

  /** Writes the order's header: its id. A pickup keeps no address. */
  public long insertOrder(UnitOfWork uow, NewOrder o) {
    CartOrder c = o.cart();
    boolean delivery = c.fulfillment() == Fulfillment.DELIVERY;
    return Insert.into(PosCustomerOrder.DEF)
        .set(PosCustomerOrder.ORDER_NO, o.orderNo())
        .set(PosCustomerOrder.STATUS, CustomerOrderStatus.OPEN)
        .set(PosCustomerOrder.CUSTOMER_ID, o.customerId())
        .set(PosCustomerOrder.STORE_ID, o.storeId())
        .set(PosCustomerOrder.TRANSACTION_ID, o.transactionId())
        .set(PosCustomerOrder.TAKEN_BY_EMPLOYEE_ID, o.takenByEmployeeId())
        .set(PosCustomerOrder.SALES_STAFF_ID, o.salesStaffId())
        .set(PosCustomerOrder.ORDER_DATE, o.orderDate())
        .set(PosCustomerOrder.FULFILLMENT, delivery ? Fulfillment.DELIVERY : Fulfillment.PICKUP)
        .set(PosCustomerOrder.REQUESTED_DATE, c.requestedDate())
        .set(PosCustomerOrder.DELIVERY_ADDRESS_LINE1, delivery ? c.deliveryAddressLine1() : null)
        .set(PosCustomerOrder.DELIVERY_ADDRESS_LINE2, delivery ? c.deliveryAddressLine2() : null)
        .set(PosCustomerOrder.DELIVERY_CITY, delivery ? c.deliveryCity() : null)
        .set(PosCustomerOrder.DELIVERY_PROVINCE_CODE, delivery ? c.deliveryProvinceCode() : null)
        .set(PosCustomerOrder.DELIVERY_POSTAL_CODE, delivery ? c.deliveryPostalCode() : null)
        .set(PosCustomerOrder.DELIVERY_COUNTRY_CODE, delivery ? c.deliveryCountryCode() : null)
        .set(PosCustomerOrder.CURRENCY_ID, o.currencyId())
        .set(PosCustomerOrder.PLACE_OF_SUPPLY, o.placeOfSupply())
        .set(PosCustomerOrder.TAX_EXEMPTION_CODE, o.taxExemptionCode())
        .set(PosCustomerOrder.TAX_EXEMPTION_NUMBER, o.taxExemptionNumber())
        .set(PosCustomerOrder.TAX_EXEMPTION_HOLDER, o.taxExemptionHolder())
        .set(PosCustomerOrder.NOTE, c.note())
        .set(PosCustomerOrder.DISCOUNT_PERCENT, o.discountPercent())
        .set(PosCustomerOrder.DISCOUNT_AMOUNT, o.discountAmount())
        .set(PosCustomerOrder.DISCOUNT_REASON_CODE, o.discountReasonCode())
        .set(PosCustomerOrder.SUBTOTAL, o.subtotal())
        .set(PosCustomerOrder.LINE_DISCOUNT_TOTAL, o.lineDiscountTotal())
        .set(PosCustomerOrder.ORDER_DISCOUNT_TOTAL, o.orderDiscountTotal())
        .set(PosCustomerOrder.GST_AMOUNT, c.gstAmount())
        .set(PosCustomerOrder.HST_AMOUNT, c.hstAmount())
        .set(PosCustomerOrder.QST_AMOUNT, c.qstAmount())
        .set(PosCustomerOrder.PST_AMOUNT, c.pstAmount())
        .set(PosCustomerOrder.TAX_TOTAL, o.taxTotal())
        .set(PosCustomerOrder.TOTAL, o.total())
        .run(uow, new WriteContext(o.companyId(), o.userId(), o.at()));
  }

  /** Writes the order's lines: their ids, in the order given. */
  public List<Long> insertLines(UnitOfWork uow, long companyId, long orderId, List<NewLine> lines, Instant at,
      long userId) {
    return Insert.into(PosCustomerOrderLine.DEF)
        .set(PosCustomerOrderLine.ORDER_ID, orderId)
        .runAll(uow, new WriteContext(companyId, userId, at), lines, (q, l) -> q
            .set(PosCustomerOrderLine.LINE_NO, l.lineNo())
            .set(PosCustomerOrderLine.PRODUCT_ID, l.productId())
            .set(PosCustomerOrderLine.DESCRIPTION, l.description())
            .set(PosCustomerOrderLine.QUANTITY, l.quantity())
            .set(PosCustomerOrderLine.UNIT_OF_MEASURE_ID, l.unitOfMeasureId())
            .set(PosCustomerOrderLine.UNIT_QUANTITY, l.unitQuantity())
            .set(PosCustomerOrderLine.STOCK_QUANTITY, l.stockQuantity())
            .set(PosCustomerOrderLine.LIST_PRICE, l.listPrice())
            .set(PosCustomerOrderLine.UNIT_PRICE, l.unitPrice())
            .set(PosCustomerOrderLine.PRICE_OVERRIDE_REASON_CODE, l.priceOverrideReasonCode())
            .set(PosCustomerOrderLine.DISCOUNT_PERCENT, l.discountPercent())
            .set(PosCustomerOrderLine.DISCOUNT_AMOUNT, l.discountAmount())
            .set(PosCustomerOrderLine.DISCOUNT_REASON_CODE, l.discountReasonCode())
            .set(PosCustomerOrderLine.ORDER_DISCOUNT_AMOUNT, l.orderDiscountAmount())
            .set(PosCustomerOrderLine.TAX_CATEGORY_CODE, l.taxCategoryCode())
            .set(PosCustomerOrderLine.LINE_AMOUNT, l.lineAmount())
            .set(PosCustomerOrderLine.TAX_AMOUNT, l.taxAmount())
            .set(PosCustomerOrderLine.SALES_STAFF_ID, l.salesStaffId())
            .set(PosCustomerOrderLine.SOURCE_LOCATION_ID, l.sourceLocationId())
            .set(PosCustomerOrderLine.SALES_ORDER_ID, l.salesOrderId())
            .set(PosCustomerOrderLine.SALES_ORDER_LINE_ID, l.salesOrderLineId()));
  }
}
