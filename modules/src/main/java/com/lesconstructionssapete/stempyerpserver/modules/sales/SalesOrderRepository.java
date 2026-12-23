package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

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
          AND posted_invoice_id IS NULL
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
      String taxExemptionNumber, String taxExemptionHolder, List<OrderLine> lines) {
  }

  /** A line as the order computed it; {@code postedInvoiceId} null while it isn't posted. */
  public record OrderLine(long id, long lineNo, Long productId, String description, BigDecimal quantity,
      Long unitOfMeasureId, BigDecimal unitQuantity, BigDecimal stockQuantity, BigDecimal listPrice,
      BigDecimal unitPrice, String priceOverrideReasonCode, BigDecimal discountPercent, BigDecimal discountAmount,
      String discountReasonCode, BigDecimal orderDiscountAmount, String taxCategoryCode, BigDecimal lineAmount,
      BigDecimal taxAmount, Long salesStaffId, Long postedInvoiceId) {
  }

  /**
   * The order and its lines, both locked (FOR UPDATE: a locking read sees
   * the latest rows, whatever the transaction's snapshot); empty when gone.
   */
  public Optional<OrderForPosting> lockForPosting(UnitOfWork uow, long companyId, long orderId) {
    Optional<OrderForPosting> order = Jdbc.queryFirst(uow, """
        SELECT id, version, order_no, status, customer_id, currency_id, place_of_supply, location_id,
               customer_reference, sales_staff_id, discount_percent, discount_amount, discount_reason_code,
               tax_exemption_code, tax_exemption_number, tax_exemption_holder
        FROM sales_orders WHERE company_id = ? AND id = ? AND deleted_at IS NULL FOR UPDATE""",
        rs -> new OrderForPosting(rs.getLong("id"), rs.getLong("version"), rs.getString("order_no"),
            rs.getString("status"), rs.getLong("customer_id"), rs.getLong("currency_id"),
            rs.getString("place_of_supply"), rs.getLong("location_id"), rs.getString("customer_reference"),
            rs.getObject("sales_staff_id", Long.class), rs.getBigDecimal("discount_percent"),
            rs.getBigDecimal("discount_amount"), rs.getString("discount_reason_code"),
            rs.getString("tax_exemption_code"), rs.getString("tax_exemption_number"),
            rs.getString("tax_exemption_holder"), List.of()),
        companyId, orderId);
    return order.map(o -> new OrderForPosting(o.id(), o.version(), o.orderNo(), o.status(), o.customerId(),
        o.currencyId(), o.placeOfSupply(), o.locationId(), o.customerReference(), o.salesStaffId(),
        o.discountPercent(), o.discountAmount(), o.discountReasonCode(), o.taxExemptionCode(),
        o.taxExemptionNumber(), o.taxExemptionHolder(), Jdbc.queryList(uow, """
            SELECT id, line_no, product_id, description, quantity, unit_of_measure_id, unit_quantity, stock_quantity,
                   list_price, unit_price, price_override_reason_code, discount_percent, discount_amount,
                   discount_reason_code, order_discount_amount, tax_category_code, line_amount, tax_amount,
                   sales_staff_id, posted_invoice_id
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
        rs.getObject("sales_staff_id", Long.class), rs.getObject("posted_invoice_id", Long.class));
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

  /** Whether a line of the order has posted. */
  public boolean hasPostedLines(UnitOfWork uow, long companyId, long orderId) {
    return Jdbc.queryFirst(uow, """
        SELECT 1 FROM sales_order_lines
        WHERE company_id = ? AND order_id = ? AND deleted_at IS NULL AND posted_invoice_id IS NOT NULL LIMIT 1""",
        rs -> true, companyId, orderId).isPresent();
  }

  // ---- done (§33.15 step 9b3, §35.9) ----

  private static final String HEADER_COLUMNS = """
      id, company_id, version, order_no, status, customer_id, currency_id, order_date, requested_date,
      place_of_supply, tax_exemption_code, tax_exemption_number, tax_exemption_holder, location_id,
      customer_reference, sales_staff_id, notes, discount_percent, discount_amount, discount_reason_code, subtotal,
      line_discount_total, order_discount_total, gst_amount, hst_amount, qst_amount, pst_amount, tax_total, total,
      created_at, created_by""";
  private static final String LINE_COLUMNS = """
      id, company_id, version, order_id, line_no, product_id, description, quantity, unit_of_measure_id,
      unit_quantity, stock_quantity, list_price, unit_price, price_override_reason_code, discount_percent,
      discount_amount, discount_reason_code, order_discount_amount, tax_category_code, line_amount, tax_amount,
      sales_staff_id, posted_invoice_id, posted_invoice_line_id, posted_at, created_at, created_by, updated_at,
      updated_by""";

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
