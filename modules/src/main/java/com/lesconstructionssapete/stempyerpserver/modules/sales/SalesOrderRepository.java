package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.query.Insert;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/** What sales orders read beyond the generic document routes (docs/ARCHITECTURE.md §33.8). No rules. */
public class SalesOrderRepository {

  /**
   * A live order as its reservations need it (§30.5): its number, its
   * location, when it was taken, and its product lines.
   */
  public record OrderDemand(String orderNo, long locationId, Instant createdAt, List<DemandLine> lines) {
  }

  /** A product line: its quantity in its unit, with the unit's conversion to the stock unit. */
  public record DemandLine(long lineId, long productId, BigDecimal quantity, BigDecimal unitQuantity,
      BigDecimal stockQuantity) {
  }

  /** The order and its live product lines not posted yet, in line order; empty when the order is gone. */
  public Optional<OrderDemand> orderDemand(UnitOfWork uow, long companyId, long orderId) {
    Optional<OrderDemand> order = Jdbc.queryFirst(uow, """
        SELECT order_no, location_id, created_at FROM sales_orders
        WHERE company_id = ? AND id = ? AND deleted_at IS NULL""",
        rs -> new OrderDemand(rs.getString("order_no"), rs.getLong("location_id"),
            Timestamps.read(rs, "created_at"), List.of()),
        companyId, orderId);
    return order.map(o -> new OrderDemand(o.orderNo(), o.locationId(), o.createdAt(), Jdbc.queryList(uow, """
        SELECT id, product_id, quantity, unit_quantity, stock_quantity FROM sales_order_lines
        WHERE company_id = ? AND order_id = ? AND deleted_at IS NULL AND product_id IS NOT NULL
          AND posted_invoice_id IS NULL AND cancelled_at IS NULL
        ORDER BY line_no, id""",
        rs -> new DemandLine(rs.getLong("id"), rs.getLong("product_id"), rs.getBigDecimal("quantity"),
            rs.getBigDecimal("unit_quantity"), rs.getBigDecimal("stock_quantity")),
        companyId, orderId)));
  }

  // ---- posting (§33.15 step 9b2) ----

  /** A live order as posting reads it, under its lock, with every live line. */
  public record OrderForPosting(long id, long version, String orderNo, String status, long customerId,
      long currencyId, String placeOfSupply, long locationId, String customerReference, Long salesStaffId,
      BigDecimal discountPercent, BigDecimal discountAmount, String discountReasonCode, String taxExemptionCode,
      String taxExemptionNumber, String taxExemptionHolder, Long customerOrderId, String customerOrderNo,
      List<OrderLine> lines) {
  }

  /** A line as the order computed it; {@code postedInvoiceId} null while it isn't posted. */
  public record OrderLine(long id, long lineNo, Long productId, String description, BigDecimal quantity,
      Long unitOfMeasureId, BigDecimal unitQuantity, BigDecimal stockQuantity, BigDecimal listPrice,
      BigDecimal unitPrice, String priceOverrideReasonCode, BigDecimal discountPercent, BigDecimal discountAmount,
      String discountReasonCode, BigDecimal orderDiscountAmount, String taxCategoryCode, BigDecimal lineAmount,
      BigDecimal taxAmount, Long salesStaffId, Long postedInvoiceId, boolean cancelled) {

    /** Neither posted nor cancelled: still to go out. */
    public boolean open() {
      return postedInvoiceId == null && !cancelled;
    }
  }

  /**
   * The order and its lines, both locked (FOR UPDATE: a locking read sees
   * the latest rows, whatever the transaction's snapshot); empty when gone.
   */
  public Optional<OrderForPosting> lockForPosting(UnitOfWork uow, long companyId, long orderId) {
    Optional<OrderForPosting> order = Jdbc.queryFirst(uow, """
        SELECT id, version, order_no, status, customer_id, currency_id, place_of_supply, location_id,
               customer_reference, sales_staff_id, discount_percent, discount_amount, discount_reason_code,
               tax_exemption_code, tax_exemption_number, tax_exemption_holder, customer_order_id, customer_order_no
        FROM sales_orders WHERE company_id = ? AND id = ? AND deleted_at IS NULL FOR UPDATE""",
        rs -> new OrderForPosting(rs.getLong("id"), rs.getLong("version"), rs.getString("order_no"),
            rs.getString("status"), rs.getLong("customer_id"), rs.getLong("currency_id"),
            rs.getString("place_of_supply"), rs.getLong("location_id"), rs.getString("customer_reference"),
            rs.getObject("sales_staff_id", Long.class), rs.getBigDecimal("discount_percent"),
            rs.getBigDecimal("discount_amount"), rs.getString("discount_reason_code"),
            rs.getString("tax_exemption_code"), rs.getString("tax_exemption_number"),
            rs.getString("tax_exemption_holder"), rs.getObject("customer_order_id", Long.class),
            rs.getString("customer_order_no"), List.of()),
        companyId, orderId);
    return order.map(o -> new OrderForPosting(o.id(), o.version(), o.orderNo(), o.status(), o.customerId(),
        o.currencyId(), o.placeOfSupply(), o.locationId(), o.customerReference(), o.salesStaffId(),
        o.discountPercent(), o.discountAmount(), o.discountReasonCode(), o.taxExemptionCode(),
        o.taxExemptionNumber(), o.taxExemptionHolder(), o.customerOrderId(), o.customerOrderNo(),
        Jdbc.queryList(uow, """
            SELECT id, line_no, product_id, description, quantity, unit_of_measure_id, unit_quantity, stock_quantity,
                   list_price, unit_price, price_override_reason_code, discount_percent, discount_amount,
                   discount_reason_code, order_discount_amount, tax_category_code, line_amount, tax_amount,
                   sales_staff_id, posted_invoice_id, cancelled_at
            FROM sales_order_lines WHERE company_id = ? AND order_id = ? AND deleted_at IS NULL
            ORDER BY line_no, id FOR UPDATE""", SalesOrderRepository::line, companyId, orderId)));
  }

  private static OrderLine line(ResultSet rs) throws SQLException {
    return new OrderLine(rs.getLong("id"), rs.getLong("line_no"), rs.getObject("product_id", Long.class),
        rs.getString("description"), rs.getBigDecimal("quantity"), rs.getObject("unit_of_measure_id", Long.class),
        rs.getBigDecimal("unit_quantity"), rs.getBigDecimal("stock_quantity"), rs.getBigDecimal("list_price"),
        rs.getBigDecimal("unit_price"), rs.getString("price_override_reason_code"),
        rs.getBigDecimal("discount_percent"), rs.getBigDecimal("discount_amount"),
        rs.getString("discount_reason_code"), rs.getBigDecimal("order_discount_amount"),
        rs.getString("tax_category_code"), rs.getBigDecimal("line_amount"), rs.getBigDecimal("tax_amount"),
        rs.getObject("sales_staff_id", Long.class), rs.getObject("posted_invoice_id", Long.class),
        rs.getObject("cancelled_at") != null);
  }

  /**
   * Each order line posted to its invoice line, and the order's version
   * bumped, as a save would: the caller holds the order's lock.
   *
   * @param invoiceLines order line id -> the posted invoice line it went out on
   */
  public void markPosted(UnitOfWork uow, long companyId, long orderId, long invoiceId,
      Map<Long, Long> invoiceLines, Instant at, long userId) {
    invoiceLines.forEach((orderLine, invoiceLine) -> {
      int n = Jdbc.update(uow, """
          UPDATE sales_order_lines SET posted_invoice_id = ?, posted_invoice_line_id = ?, posted_at = ?,
            version = version + 1, updated_at = ?, updated_by = ?
          WHERE company_id = ? AND id = ? AND posted_invoice_id IS NULL AND deleted_at IS NULL""",
          invoiceId, invoiceLine, at, at, userId, companyId, orderLine);
      if (n != 1) {
        throw new IllegalStateException("Sales order line " + orderLine + " changed under its lock");
      }
    });
    Jdbc.update(uow, """
        UPDATE sales_orders SET version = version + 1, updated_at = ?, updated_by = ?
        WHERE company_id = ? AND id = ?""", at, userId, companyId, orderId);
  }

  /**
   * Lines of the order cancelled with their customer order lines (§33.15
   * step 9f1), and the order's version bumped: the caller holds the order's
   * lock and checked the lines are open.
   */
  public void cancelLines(UnitOfWork uow, long companyId, long orderId, List<Long> lineIds, Instant at,
      long userId) {
    for (long lineId : lineIds) {
      int n = Jdbc.update(uow, """
          UPDATE sales_order_lines SET cancelled_at = ?, version = version + 1, updated_at = ?, updated_by = ?
          WHERE company_id = ? AND order_id = ? AND id = ? AND posted_invoice_id IS NULL AND cancelled_at IS NULL
            AND deleted_at IS NULL""", at, at, userId, companyId, orderId, lineId);
      if (n != 1) {
        throw new IllegalStateException("Sales order line " + lineId + " changed under its lock");
      }
    }
    Jdbc.update(uow, """
        UPDATE sales_orders SET version = version + 1, updated_at = ?, updated_by = ?
        WHERE company_id = ? AND id = ?""", at, userId, companyId, orderId);
  }

  /** Whether a line of the order has posted. */
  public boolean hasPostedLines(UnitOfWork uow, long companyId, long orderId) {
    return Jdbc.queryFirst(uow, """
        SELECT 1 FROM sales_order_lines
        WHERE company_id = ? AND order_id = ? AND deleted_at IS NULL AND posted_invoice_id IS NOT NULL LIMIT 1""",
        rs -> true, companyId, orderId).isPresent();
  }

  // ---- placed by a customer order (§33.15 step 9d1) ----

  /** An order made by a customer order at the register, priced and taxed by the caller. */
  public record PlacingOrder(String orderNo, long customerOrderId, String customerOrderNo, long customerId,
      long currencyId, LocalDate orderDate, LocalDate requestedDate, String placeOfSupply, long locationId,
      Long salesStaffId, BigDecimal discountPercent, BigDecimal discountAmount, String discountReasonCode,
      String taxExemptionCode, String taxExemptionNumber, String taxExemptionHolder, BigDecimal subtotal,
      BigDecimal lineDiscountTotal, BigDecimal orderDiscountTotal, BigDecimal gstAmount, BigDecimal hstAmount,
      BigDecimal qstAmount, BigDecimal pstAmount, BigDecimal taxTotal, BigDecimal total) {
  }

  public record PlacingLine(long lineNo, long productId, String description, BigDecimal quantity,
      long unitOfMeasureId, BigDecimal unitQuantity, BigDecimal stockQuantity, BigDecimal listPrice,
      BigDecimal unitPrice, String priceOverrideReasonCode, BigDecimal discountPercent, BigDecimal discountAmount,
      String discountReasonCode, BigDecimal orderDiscountAmount, String taxCategoryCode, BigDecimal lineAmount,
      BigDecimal taxAmount, Long salesStaffId) {
  }

  /** Writes the order and its lines: the order's id, then its lines' ids in the order given. */
  public List<Long> insertPlaced(UnitOfWork uow, WriteContext ctx, PlacingOrder o, List<PlacingLine> lines) {
    long id = Insert.into(SalesOrder.DEF)
        .set(SalesOrder.ORDER_NO, o.orderNo())
        .set(SalesOrder.STATUS, SalesOrderStatus.OPEN)
        .set(SalesOrder.CUSTOMER_ID, o.customerId())
        .set(SalesOrder.CURRENCY_ID, o.currencyId())
        .set(SalesOrder.ORDER_DATE, o.orderDate())
        .set(SalesOrder.REQUESTED_DATE, o.requestedDate())
        .set(SalesOrder.PLACE_OF_SUPPLY, o.placeOfSupply())
        .set(SalesOrder.TAX_EXEMPTION_CODE, o.taxExemptionCode())
        .set(SalesOrder.TAX_EXEMPTION_NUMBER, o.taxExemptionNumber())
        .set(SalesOrder.TAX_EXEMPTION_HOLDER, o.taxExemptionHolder())
        .set(SalesOrder.LOCATION_ID, o.locationId())
        .set(SalesOrder.CUSTOMER_REFERENCE, null)
        .set(SalesOrder.SALES_STAFF_ID, o.salesStaffId())
        .set(SalesOrder.NOTES, null)
        .set(SalesOrder.CUSTOMER_ORDER_ID, o.customerOrderId())
        .set(SalesOrder.CUSTOMER_ORDER_NO, o.customerOrderNo())
        .set(SalesOrder.DISCOUNT_PERCENT, o.discountPercent())
        .set(SalesOrder.DISCOUNT_AMOUNT, o.discountAmount())
        .set(SalesOrder.DISCOUNT_REASON_CODE, o.discountReasonCode())
        .set(SalesOrder.SUBTOTAL, o.subtotal())
        .set(SalesOrder.LINE_DISCOUNT_TOTAL, o.lineDiscountTotal())
        .set(SalesOrder.ORDER_DISCOUNT_TOTAL, o.orderDiscountTotal())
        .set(SalesOrder.GST_AMOUNT, o.gstAmount())
        .set(SalesOrder.HST_AMOUNT, o.hstAmount())
        .set(SalesOrder.QST_AMOUNT, o.qstAmount())
        .set(SalesOrder.PST_AMOUNT, o.pstAmount())
        .set(SalesOrder.TAX_TOTAL, o.taxTotal())
        .set(SalesOrder.TOTAL, o.total())
        .run(uow, ctx);
    List<Long> ids = new ArrayList<>();
    ids.add(id);
    ids.addAll(Insert.into(SalesOrderLine.DEF)
        .set(SalesOrderLine.ORDER_ID, id)
        .runAll(uow, ctx, lines, (q, l) -> q
            .set(SalesOrderLine.LINE_NO, l.lineNo())
            .set(SalesOrderLine.PRODUCT_ID, l.productId())
            .set(SalesOrderLine.DESCRIPTION, l.description())
            .set(SalesOrderLine.QUANTITY, l.quantity())
            .set(SalesOrderLine.UNIT_OF_MEASURE_ID, l.unitOfMeasureId())
            .set(SalesOrderLine.UNIT_QUANTITY, l.unitQuantity())
            .set(SalesOrderLine.STOCK_QUANTITY, l.stockQuantity())
            .set(SalesOrderLine.LIST_PRICE, l.listPrice())
            .set(SalesOrderLine.UNIT_PRICE, l.unitPrice())
            .set(SalesOrderLine.PRICE_OVERRIDE_REASON_CODE, l.priceOverrideReasonCode())
            .set(SalesOrderLine.DISCOUNT_PERCENT, l.discountPercent())
            .set(SalesOrderLine.DISCOUNT_AMOUNT, l.discountAmount())
            .set(SalesOrderLine.DISCOUNT_REASON_CODE, l.discountReasonCode())
            .set(SalesOrderLine.ORDER_DISCOUNT_AMOUNT, l.orderDiscountAmount())
            .set(SalesOrderLine.TAX_CATEGORY_CODE, l.taxCategoryCode())
            .set(SalesOrderLine.LINE_AMOUNT, l.lineAmount())
            .set(SalesOrderLine.TAX_AMOUNT, l.taxAmount())
            .set(SalesOrderLine.SALES_STAFF_ID, l.salesStaffId())));
    return ids;
  }

  /** What lines added to an order add to its totals (§33.15 step 9f2). */
  public record AddedAmounts(BigDecimal subtotal, BigDecimal lineDiscountTotal, BigDecimal orderDiscountTotal,
      BigDecimal gstAmount, BigDecimal hstAmount, BigDecimal qstAmount, BigDecimal pstAmount, BigDecimal taxTotal,
      BigDecimal total) {
  }

  /**
   * Lines added to an order made by a customer order (§33.15 step 9f2),
   * after its last, and what they come to added to its totals: their ids in
   * the order given. The caller holds the order's lock.
   */
  public List<Long> insertAdded(UnitOfWork uow, WriteContext ctx, long orderId, List<PlacingLine> lines,
      AddedAmounts a) {
    List<Long> ids = Insert.into(SalesOrderLine.DEF)
        .set(SalesOrderLine.ORDER_ID, orderId)
        .runAll(uow, ctx, lines, (q, l) -> q
            .set(SalesOrderLine.LINE_NO, l.lineNo())
            .set(SalesOrderLine.PRODUCT_ID, l.productId())
            .set(SalesOrderLine.DESCRIPTION, l.description())
            .set(SalesOrderLine.QUANTITY, l.quantity())
            .set(SalesOrderLine.UNIT_OF_MEASURE_ID, l.unitOfMeasureId())
            .set(SalesOrderLine.UNIT_QUANTITY, l.unitQuantity())
            .set(SalesOrderLine.STOCK_QUANTITY, l.stockQuantity())
            .set(SalesOrderLine.LIST_PRICE, l.listPrice())
            .set(SalesOrderLine.UNIT_PRICE, l.unitPrice())
            .set(SalesOrderLine.PRICE_OVERRIDE_REASON_CODE, l.priceOverrideReasonCode())
            .set(SalesOrderLine.DISCOUNT_PERCENT, l.discountPercent())
            .set(SalesOrderLine.DISCOUNT_AMOUNT, l.discountAmount())
            .set(SalesOrderLine.DISCOUNT_REASON_CODE, l.discountReasonCode())
            .set(SalesOrderLine.ORDER_DISCOUNT_AMOUNT, l.orderDiscountAmount())
            .set(SalesOrderLine.TAX_CATEGORY_CODE, l.taxCategoryCode())
            .set(SalesOrderLine.LINE_AMOUNT, l.lineAmount())
            .set(SalesOrderLine.TAX_AMOUNT, l.taxAmount())
            .set(SalesOrderLine.SALES_STAFF_ID, l.salesStaffId()));
    int n = Jdbc.update(uow, """
        UPDATE sales_orders SET subtotal = subtotal + ?, line_discount_total = line_discount_total + ?,
          order_discount_total = order_discount_total + ?, gst_amount = gst_amount + ?, hst_amount = hst_amount + ?,
          qst_amount = qst_amount + ?, pst_amount = pst_amount + ?, tax_total = tax_total + ?, total = total + ?,
          version = version + 1, updated_at = ?, updated_by = ?
        WHERE company_id = ? AND id = ? AND deleted_at IS NULL""", a.subtotal(), a.lineDiscountTotal(),
        a.orderDiscountTotal(), a.gstAmount(), a.hstAmount(), a.qstAmount(), a.pstAmount(), a.taxTotal(), a.total(),
        ctx.now(), ctx.userId(), ctx.companyId(), orderId);
    if (n != 1) {
      throw new IllegalStateException("Sales order " + orderId + " is gone");
    }
    return ids;
  }

  // ---- done (§33.15 step 9b3, §35.9) ----

  private static final String HEADER_COLUMNS = """
      id, company_id, version, order_no, status, customer_id, currency_id, order_date, requested_date,
      place_of_supply, tax_exemption_code, tax_exemption_number, tax_exemption_holder, location_id,
      customer_reference, sales_staff_id, notes, customer_order_id, customer_order_no, discount_percent, discount_amount, discount_reason_code, subtotal,
      line_discount_total, order_discount_total, gst_amount, hst_amount, qst_amount, pst_amount, tax_total, total,
      created_at, created_by""";
  private static final String LINE_COLUMNS = """
      id, company_id, version, order_id, line_no, product_id, description, quantity, unit_of_measure_id,
      unit_quantity, stock_quantity, list_price, unit_price, price_override_reason_code, discount_percent,
      discount_amount, discount_reason_code, order_discount_amount, tax_category_code, line_amount, tax_amount,
      sales_staff_id, posted_invoice_id, posted_invoice_line_id, posted_at, cancelled_at, created_at, created_by,
      updated_at, updated_by""";

  /**
   * The order moved to posted_sales_orders and its live lines to
   * posted_sales_order_lines, keeping their ids, and its active rows deleted
   * (removed lines with them). The caller holds the order's lock. Returns
   * whether the order was there to move.
   */
  public boolean moveToPosted(UnitOfWork uow, long companyId, long orderId, String status, String closeReason,
      Instant at, long userId) {
    String header = HEADER_COLUMNS;
    int moved = Jdbc.update(uow, "INSERT INTO posted_sales_orders (" + header
        + ", completed_at, completed_by, close_reason, updated_at, updated_by) SELECT "
        + header.replace("version, order_no, status,", "version + 1, order_no, ?,")
        + ", ?, ?, ?, ?, ? FROM sales_orders WHERE company_id = ? AND id = ? AND status = 'OPEN'"
        + " AND deleted_at IS NULL",
        status, at, userId, closeReason, at, userId, companyId, orderId);
    if (moved != 1) {
      return false;
    }
    Jdbc.update(uow, "INSERT INTO posted_sales_order_lines (" + LINE_COLUMNS + ") SELECT " + LINE_COLUMNS
        + " FROM sales_order_lines WHERE company_id = ? AND order_id = ? AND deleted_at IS NULL", companyId, orderId);
    Jdbc.update(uow, "DELETE FROM sales_order_lines WHERE company_id = ? AND order_id = ?", companyId, orderId);
    Jdbc.update(uow, "DELETE FROM sales_orders WHERE company_id = ? AND id = ?", companyId, orderId);
    return true;
  }
}
