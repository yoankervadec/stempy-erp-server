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

  /** A customer order as a deposit on it needs it (§33.15 step 9d2). */
  public record OrderToPay(long id, String orderNo, CustomerOrderStatus status, long customerId, BigDecimal total,
      BigDecimal depositTotal) {

    /** What is left to pay on it: its total less its deposits. */
    public BigDecimal balance() {
      return total.subtract(depositTotal);
    }
  }

  /** A live customer order of the company; lock: FOR UPDATE, so two deposits on it run one after the other. */
  public Optional<OrderToPay> orderToPay(UnitOfWork uow, long companyId, long orderId, boolean lock) {
    return Jdbc.queryFirst(uow, """
        SELECT id, order_no, status, customer_id, total, deposit_total FROM pos_customer_orders
        WHERE company_id = ? AND id = ? AND deleted_at IS NULL""" + (lock ? " FOR UPDATE" : ""),
        rs -> new OrderToPay(rs.getLong("id"), rs.getString("order_no"),
            CustomerOrderStatus.valueOf(rs.getString("status")), rs.getLong("customer_id"),
            rs.getBigDecimal("total"), rs.getBigDecimal("deposit_total")),
        companyId, orderId);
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
