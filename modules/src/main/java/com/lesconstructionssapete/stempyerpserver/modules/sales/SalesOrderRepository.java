package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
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

  /** The order and its live product lines, in line order; empty when the order is gone. */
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
        ORDER BY line_no, id""",
        rs -> new DemandLine(rs.getLong("id"), rs.getLong("product_id"), rs.getBigDecimal("quantity"),
            rs.getBigDecimal("unit_quantity"), rs.getBigDecimal("stock_quantity")),
        companyId, orderId)));
  }
}
