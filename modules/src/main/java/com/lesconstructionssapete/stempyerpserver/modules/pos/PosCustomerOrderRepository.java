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
   * A customer order as a deposit on it, a pickup or a change of it needs it
   * (§33.15 steps 9d2, 9e, 9f1).
   *
   * @param depositApplied  what its deposits paid of its invoices so far
   * @param fulfilledTotal  what its lines posted so far came to as taken, taxes in
   * @param cancelledTotal  what its cancelled lines came to, taxes in
   * @param depositRefunded what left its deposits: refunded, or transferred to another order
   */
  public record OrderToPay(long id, String orderNo, CustomerOrderStatus status, long customerId, BigDecimal total,
      BigDecimal depositTotal, long storeId, Fulfillment fulfillment, BigDecimal depositApplied,
      BigDecimal fulfilledTotal, BigDecimal cancelledTotal, BigDecimal depositRefunded, LocalDate requestedDate) {

    /** What its open lines (neither fulfilled nor cancelled) come to, taxes in. */
    public BigDecimal openTotal() {
      return total.subtract(cancelledTotal).subtract(fulfilledTotal);
    }

    /**
     * What is left to pay on it: its open lines less what its deposits hold
     * (below zero: the deposits hold more than the open lines need).
     */
    public BigDecimal balance() {
      return openTotal().subtract(depositsHeld());
    }

    /** What its deposits still hold: neither applied to its invoices nor given back. */
    public BigDecimal depositsHeld() {
      return depositTotal.subtract(depositApplied).subtract(depositRefunded);
    }

    public boolean open() {
      return status == CustomerOrderStatus.OPEN || status == CustomerOrderStatus.PARTLY_FULFILLED;
    }
  }

  /** A live customer order of the company; lock: FOR UPDATE, so deposits and pickups on it run one by one. */
  public Optional<OrderToPay> orderToPay(UnitOfWork uow, long companyId, long orderId, boolean lock) {
    return Jdbc.queryFirst(uow, """
        SELECT o.id, o.order_no, o.status, o.customer_id, o.total, o.deposit_total, o.store_id, o.fulfillment,
               o.deposit_applied, o.cancelled_total, o.deposit_refunded, o.requested_date,
               (SELECT COALESCE(SUM(l.line_amount + l.tax_amount), 0) FROM pos_customer_order_lines l
                WHERE l.company_id = o.company_id AND l.order_id = o.id AND l.invoice_id IS NOT NULL
                  AND l.deleted_at IS NULL) AS fulfilled_total
        FROM pos_customer_orders o
        WHERE o.company_id = ? AND o.id = ? AND o.deleted_at IS NULL""" + (lock ? " FOR UPDATE" : ""),
        rs -> new OrderToPay(rs.getLong("id"), rs.getString("order_no"),
            CustomerOrderStatus.valueOf(rs.getString("status")), rs.getLong("customer_id"),
            rs.getBigDecimal("total"), rs.getBigDecimal("deposit_total"), rs.getLong("store_id"),
            Fulfillment.valueOf(rs.getString("fulfillment")), rs.getBigDecimal("deposit_applied"),
            rs.getBigDecimal("fulfilled_total"), rs.getBigDecimal("cancelled_total"),
            rs.getBigDecimal("deposit_refunded"), rs.getObject("requested_date", LocalDate.class)),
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
   * A line of a customer order as a pickup or a change sees it.
   *
   * @param pickupTransactionId the cart holding it, or that took it; null: none
   * @param holderOpen          that cart is still OPEN or SUSPENDED
   * @param changeTransactionId the change cart cancelling it, or that did; null: none
   * @param changeHolderOpen    that cart is still OPEN or SUSPENDED
   */
  public record OrderLineToFulfil(long id, long lineNo, long productId, String description, BigDecimal quantity,
      String unitCode, BigDecimal unitPrice, BigDecimal lineAmount, BigDecimal taxAmount, long sourceLocationId,
      long salesOrderId, long salesOrderLineId, Long pickupTransactionId, boolean holderOpen, Long invoiceId,
      String invoiceNo, LocalDate fulfilledOn, Long changeTransactionId, boolean changeHolderOpen,
      LocalDate cancelledOn, String cancelReasonCode) {

    public boolean fulfilled() {
      return invoiceId != null;
    }

    public boolean cancelled() {
      return cancelledOn != null;
    }

    /** Neither fulfilled nor cancelled. */
    public boolean open() {
      return !fulfilled() && !cancelled();
    }

    /** What it comes to, taxes in. */
    public BigDecimal amount() {
      return lineAmount.add(taxAmount);
    }

    /** The open cart holding it other than {@code cartId}: a pickup or a change; null: none. */
    public Long heldElsewhere(long cartId) {
      if (holderOpen && pickupTransactionId != null && pickupTransactionId != cartId) {
        return pickupTransactionId;
      }
      if (changeHolderOpen && changeTransactionId != null && changeTransactionId != cartId) {
        return changeTransactionId;
      }
      return null;
    }
  }

  private static final String LINE_SELECT = """
      SELECT l.id, l.line_no, l.product_id, l.description, l.quantity, u.code AS unit_code, l.unit_price,
             l.line_amount, l.tax_amount, l.source_location_id, l.sales_order_id, l.sales_order_line_id,
             l.pickup_transaction_id, t.status IN ('OPEN', 'SUSPENDED') AS holder_open, l.invoice_id, l.invoice_no,
             l.fulfilled_on, l.change_transaction_id, c.status IN ('OPEN', 'SUSPENDED') AS change_holder_open,
             l.cancelled_on, l.cancel_reason_code
      FROM pos_customer_order_lines l
      JOIN units_of_measure u ON u.company_id = l.company_id AND u.id = l.unit_of_measure_id
      LEFT JOIN pos_transactions t ON t.company_id = l.company_id AND t.id = l.pickup_transaction_id
      LEFT JOIN pos_transactions c ON c.company_id = l.company_id AND c.id = l.change_transaction_id
      """;

  private static OrderLineToFulfil lineToFulfil(java.sql.ResultSet rs) throws java.sql.SQLException {
    return new OrderLineToFulfil(rs.getLong("id"), rs.getLong("line_no"), rs.getLong("product_id"),
        rs.getString("description"), rs.getBigDecimal("quantity"), rs.getString("unit_code"),
        rs.getBigDecimal("unit_price"), rs.getBigDecimal("line_amount"), rs.getBigDecimal("tax_amount"),
        rs.getLong("source_location_id"), rs.getLong("sales_order_id"), rs.getLong("sales_order_line_id"),
        rs.getObject("pickup_transaction_id", Long.class), rs.getBoolean("holder_open"),
        rs.getObject("invoice_id", Long.class), rs.getString("invoice_no"),
        rs.getObject("fulfilled_on", LocalDate.class), rs.getObject("change_transaction_id", Long.class),
        rs.getBoolean("change_holder_open"), rs.getObject("cancelled_on", LocalDate.class),
        rs.getString("cancel_reason_code"));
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

  /** The lines a change cart holds, or cancelled, by line number. */
  public List<OrderLineToFulfil> changeLines(UnitOfWork uow, long companyId, long transactionId) {
    return Jdbc.queryList(uow, LINE_SELECT + """
        WHERE l.company_id = ? AND l.change_transaction_id = ? AND l.deleted_at IS NULL ORDER BY l.line_no""",
        PosCustomerOrderRepository::lineToFulfil, companyId, transactionId);
  }

  /** The lines the cart held and didn't take, or didn't cancel, go back to the order: none held. */
  public void releaseLines(UnitOfWork uow, long companyId, long transactionId, Instant at, long userId) {
    Jdbc.update(uow, """
        UPDATE pos_customer_order_lines SET pickup_transaction_id = NULL, version = version + 1, updated_at = ?,
          updated_by = ?
        WHERE company_id = ? AND pickup_transaction_id = ? AND invoice_id IS NULL""",
        at, userId, companyId, transactionId);
    Jdbc.update(uow, """
        UPDATE pos_customer_order_lines SET change_transaction_id = NULL, version = version + 1, updated_at = ?,
          updated_by = ?
        WHERE company_id = ? AND change_transaction_id = ? AND cancelled_on IS NULL""",
        at, userId, companyId, transactionId);
  }

  /** These lines held by the change cart, to cancel. */
  public void holdChangeLines(UnitOfWork uow, long companyId, long transactionId, List<Long> lineIds, Instant at,
      long userId) {
    for (long lineId : lineIds) {
      Jdbc.update(uow, """
          UPDATE pos_customer_order_lines SET change_transaction_id = ?, version = version + 1, updated_at = ?,
            updated_by = ?
          WHERE company_id = ? AND id = ?""", transactionId, at, userId, companyId, lineId);
    }
  }

  /**
   * What a change cart does (§33.15 steps 9f1, 9f2), set by its route only:
   * the order, the reason, what the lines it holds come to (cancelled or
   * replaced), the order to transfer the deposits to, and the order as the
   * change was chosen: its open lines not held by the cart and its deposits
   * held. Null {@code orderId} clears it all. Read back, depositRefund and
   * transferAmount are what the cart's rules computed from them and its own
   * lines (CartCalculationService).
   */
  public record ChangeAmounts(Long orderId, Long customerId, String reasonCode, BigDecimal cancelledTotal,
      BigDecimal depositRefund, Long transferOrderId, BigDecimal transferAmount, BigDecimal openTotal,
      BigDecimal depositsHeld) {
  }

  /**
   * Sets the change; with an order, the cart takes the order's place of
   * supply and tax exemption and the default location of the site of the
   * order's store (where added lines come from unless they name another);
   * cleared, the place of supply and location of its own store again. Its
   * total is the order's open lines less its deposits held until the cart's
   * rules price it again.
   */
  public void setChange(UnitOfWork uow, long companyId, long transactionId, ChangeAmounts c, Instant at,
      long userId) {
    BigDecimal z = BigDecimal.ZERO;
    BigDecimal total = c.orderId() == null ? z : c.openTotal().subtract(c.depositsHeld());
    int n = Jdbc.update(uow, """
        UPDATE pos_transactions SET change_order_id = ?, customer_id = ?, change_reason_code = ?, cancelled_total = ?,
          deposit_refund = ?, transfer_order_id = ?, transfer_amount = ?, change_open_total = ?,
          change_deposits_held = ?, subtotal = ?, gst_amount = ?, hst_amount = ?, qst_amount = ?, pst_amount = ?,
          tax_total = ?, total = ?, version = version + 1, updated_at = ?, updated_by = ?
        WHERE company_id = ? AND id = ? AND status = 'OPEN'""", c.orderId(), c.customerId(), c.reasonCode(),
        c.cancelledTotal(), total.signum() < 0 && c.transferOrderId() == null ? total.negate() : null,
        c.transferOrderId(), total.signum() < 0 && c.transferOrderId() != null ? total.negate() : null,
        c.openTotal(), c.depositsHeld(), z, z, z, z, z, z,
        total.signum() < 0 && c.transferOrderId() != null ? z : total,
        at, userId, companyId, transactionId);
    if (n != 1) {
      throw new IllegalStateException("Cart " + transactionId + " isn't open");
    }
    if (c.orderId() != null) {
      Jdbc.update(uow, """
          UPDATE pos_transactions t
          JOIN pos_customer_orders o ON o.company_id = t.company_id AND o.id = ?
          JOIN pos_stores s ON s.company_id = o.company_id AND s.id = o.store_id
          JOIN sites si ON si.company_id = s.company_id AND si.id = s.site_id
          SET t.place_of_supply = o.place_of_supply, t.tax_exemption_code = o.tax_exemption_code,
            t.tax_exemption_number = o.tax_exemption_number, t.tax_exemption_holder = o.tax_exemption_holder,
            t.location_id = si.default_location_id
          WHERE t.company_id = ? AND t.id = ?""", c.orderId(), companyId, transactionId);
    } else {
      Jdbc.update(uow, """
          UPDATE pos_transactions t
          JOIN pos_stores s ON s.company_id = t.company_id AND s.id = t.store_id
          JOIN sites si ON si.company_id = s.company_id AND si.id = s.site_id
          SET t.place_of_supply = CASE WHEN si.country_code = 'CA' AND si.province_code IS NOT NULL
              THEN CONCAT('CA-', si.province_code) END, t.tax_exemption_code = NULL,
            t.tax_exemption_number = NULL, t.tax_exemption_holder = NULL, t.location_id = si.default_location_id
          WHERE t.company_id = ? AND t.id = ?""", companyId, transactionId);
    }
  }

  /** What a change cart does, as its route set it and its rules priced it; empty for a cart that isn't one. */
  public Optional<ChangeAmounts> change(UnitOfWork uow, long companyId, long transactionId) {
    return Jdbc.queryFirst(uow, """
        SELECT change_order_id, customer_id, change_reason_code, cancelled_total, deposit_refund, transfer_order_id,
               transfer_amount, change_open_total, change_deposits_held
        FROM pos_transactions WHERE company_id = ? AND id = ? AND change_order_id IS NOT NULL""",
        rs -> new ChangeAmounts(rs.getLong("change_order_id"), rs.getObject("customer_id", Long.class),
            rs.getString("change_reason_code"), rs.getBigDecimal("cancelled_total"),
            rs.getBigDecimal("deposit_refund"), rs.getObject("transfer_order_id", Long.class),
            rs.getBigDecimal("transfer_amount"), rs.getBigDecimal("change_open_total"),
            rs.getBigDecimal("change_deposits_held")),
        companyId, transactionId);
  }

  /**
   * A customer order line as a change cart copies it to replace it (§33.15
   * step 9f2): what the copy keeps.
   *
   * @param changeTransactionId the change cart holding it; null: none
   */
  public record LineToCopy(long id, long orderId, long productId, String description, BigDecimal quantity,
      long unitOfMeasureId, BigDecimal unitQuantity, BigDecimal stockQuantity, BigDecimal listPrice,
      BigDecimal unitPrice, String priceOverrideReasonCode, BigDecimal discountPercent, BigDecimal discountAmount,
      String discountReasonCode, BigDecimal orderDiscountAmount, String taxCategoryCode, BigDecimal lineAmount,
      BigDecimal taxAmount, Long salesStaffId, long sourceLocationId, Long changeTransactionId) {
  }

  /** These live lines, by id. */
  public java.util.Map<Long, LineToCopy> linesToCopy(UnitOfWork uow, long companyId, java.util.Collection<Long> ids) {
    java.util.Map<Long, LineToCopy> out = new java.util.LinkedHashMap<>();
    if (ids.isEmpty()) {
      return out;
    }
    String marks = String.join(", ", java.util.Collections.nCopies(ids.size(), "?"));
    Object[] params = new Object[ids.size() + 1];
    params[0] = companyId;
    int i = 1;
    for (Long id : ids) {
      params[i++] = id;
    }
    Jdbc.queryList(uow, """
        SELECT id, order_id, product_id, description, quantity, unit_of_measure_id, unit_quantity, stock_quantity,
               list_price, unit_price, price_override_reason_code, discount_percent, discount_amount,
               discount_reason_code, order_discount_amount, tax_category_code, line_amount, tax_amount, sales_staff_id,
               source_location_id, change_transaction_id
        FROM pos_customer_order_lines WHERE company_id = ? AND id IN (""" + marks + ") AND deleted_at IS NULL",
        rs -> new LineToCopy(rs.getLong("id"), rs.getLong("order_id"), rs.getLong("product_id"),
            rs.getString("description"), rs.getBigDecimal("quantity"), rs.getLong("unit_of_measure_id"),
            rs.getBigDecimal("unit_quantity"), rs.getBigDecimal("stock_quantity"), rs.getBigDecimal("list_price"),
            rs.getBigDecimal("unit_price"), rs.getString("price_override_reason_code"),
            rs.getBigDecimal("discount_percent"), rs.getBigDecimal("discount_amount"),
            rs.getString("discount_reason_code"), rs.getBigDecimal("order_discount_amount"),
            rs.getString("tax_category_code"), rs.getBigDecimal("line_amount"), rs.getBigDecimal("tax_amount"),
            rs.getObject("sales_staff_id", Long.class), rs.getLong("source_location_id"),
            rs.getObject("change_transaction_id", Long.class)),
        params).forEach(l -> out.put(l.id(), l));
    return out;
  }

  /**
   * Lines a change cart added (§33.15 step 9f2), as insertLines wrote them:
   * the cart named, and each line it replaced pointing to it.
   *
   * @param replaced added line id -> the line it replaces
   */
  public void markAdded(UnitOfWork uow, long companyId, long transactionId, List<Long> lineIds,
      java.util.Map<Long, Long> replaced, Instant at, long userId) {
    for (long lineId : lineIds) {
      Jdbc.update(uow, """
          UPDATE pos_customer_order_lines SET added_transaction_id = ? WHERE company_id = ? AND id = ?""",
          transactionId, companyId, lineId);
    }
    replaced.forEach((added, old) -> Jdbc.update(uow, """
        UPDATE pos_customer_order_lines SET replaced_by_line_id = ?, version = version + 1, updated_at = ?,
          updated_by = ?
        WHERE company_id = ? AND id = ?""", added, at, userId, companyId, old));
  }

  /** What lines added to the order come to (§33.15 step 9f2), added to its totals. */
  public record AddedTotals(BigDecimal subtotal, BigDecimal lineDiscountTotal, BigDecimal orderDiscountTotal,
      BigDecimal gstAmount, BigDecimal hstAmount, BigDecimal qstAmount, BigDecimal pstAmount, BigDecimal taxTotal,
      BigDecimal total) {
  }

  /** The order's totals raised by lines added; the caller holds its lock. */
  public void addToTotals(UnitOfWork uow, long companyId, long orderId, AddedTotals a, Instant at, long userId) {
    int n = Jdbc.update(uow, """
        UPDATE pos_customer_orders SET subtotal = subtotal + ?, line_discount_total = line_discount_total + ?,
          order_discount_total = order_discount_total + ?, gst_amount = gst_amount + ?, hst_amount = hst_amount + ?,
          qst_amount = qst_amount + ?, pst_amount = pst_amount + ?, tax_total = tax_total + ?, total = total + ?,
          version = version + 1, updated_at = ?, updated_by = ?
        WHERE company_id = ? AND id = ? AND deleted_at IS NULL""", a.subtotal(), a.lineDiscountTotal(),
        a.orderDiscountTotal(), a.gstAmount(), a.hstAmount(), a.qstAmount(), a.pstAmount(), a.taxTotal(), a.total(),
        at, userId, companyId, orderId);
    if (n != 1) {
      throw new IllegalStateException("Customer order " + orderId + " is gone");
    }
  }

  /** The order's last line number. */
  public long lastLineNo(UnitOfWork uow, long companyId, long orderId) {
    return Jdbc.queryFirst(uow, """
        SELECT COALESCE(MAX(line_no), 0) FROM pos_customer_order_lines WHERE company_id = ? AND order_id = ?""",
        rs -> rs.getLong(1), companyId, orderId).orElse(0L);
  }

  /** Who approved the change, when the cashier couldn't cancel. */
  public void approveChange(UnitOfWork uow, long companyId, long transactionId, long employeeId) {
    Jdbc.update(uow, """
        UPDATE pos_transactions SET change_approved_by_employee_id = ? WHERE company_id = ? AND id = ?""",
        employeeId, companyId, transactionId);
  }

  /** The change cart's lines cancelled on {@code date} for the reason; returns how many. */
  public int cancelLines(UnitOfWork uow, long companyId, long orderId, List<Long> lineIds, LocalDate date,
      String reasonCode, long transactionId, Instant at, long userId) {
    int n = 0;
    for (long lineId : lineIds) {
      n += Jdbc.update(uow, """
          UPDATE pos_customer_order_lines SET cancelled_on = ?, cancel_reason_code = ?, change_transaction_id = ?,
            version = version + 1, updated_at = ?, updated_by = ?
          WHERE company_id = ? AND order_id = ? AND id = ? AND invoice_id IS NULL AND cancelled_on IS NULL""",
          date, reasonCode, transactionId, at, userId, companyId, orderId, lineId);
    }
    return n;
  }

  /**
   * The order's status from its lines: OPEN or PARTLY_FULFILLED while some
   * are neither fulfilled nor cancelled, then FULFILLED (some fulfilled) or
   * CANCELLED (none).
   */
  public CustomerOrderStatus statusFromLines(UnitOfWork uow, long companyId, long orderId) {
    return Jdbc.queryFirst(uow, """
        SELECT COALESCE(SUM(invoice_id IS NULL AND cancelled_on IS NULL), 0) AS open_lines,
               COALESCE(SUM(invoice_id IS NOT NULL), 0) AS fulfilled_lines
        FROM pos_customer_order_lines WHERE company_id = ? AND order_id = ? AND deleted_at IS NULL""",
        rs -> {
          boolean open = rs.getInt("open_lines") > 0;
          boolean fulfilled = rs.getInt("fulfilled_lines") > 0;
          return open ? fulfilled ? CustomerOrderStatus.PARTLY_FULFILLED : CustomerOrderStatus.OPEN
              : fulfilled ? CustomerOrderStatus.FULFILLED : CustomerOrderStatus.CANCELLED;
        }, companyId, orderId).orElseThrow();
  }

  /**
   * The order once a change cart completed: what its lines cancelled came
   * to and what its deposits gave back added, its status set. The caller
   * holds its lock.
   */
  public void afterChange(UnitOfWork uow, long companyId, long orderId, BigDecimal cancelled, BigDecimal refunded,
      CustomerOrderStatus status, Instant at, long userId) {
    int n = Jdbc.update(uow, """
        UPDATE pos_customer_orders SET cancelled_total = cancelled_total + ?, deposit_refunded = deposit_refunded + ?,
          status = ?, version = version + 1, updated_at = ?, updated_by = ?
        WHERE company_id = ? AND id = ? AND deleted_at IS NULL""", cancelled, refunded, status.name(), at, userId,
        companyId, orderId);
    if (n != 1) {
      throw new IllegalStateException("Customer order " + orderId + " is gone");
    }
  }

  /** The completed carts that took a deposit on the order: its own, and those paying on it. */
  public List<Long> depositTransactions(UnitOfWork uow, long companyId, long orderId) {
    return Jdbc.queryList(uow, """
        SELECT id FROM pos_transactions
        WHERE company_id = ? AND customer_order_id = ? AND status = 'COMPLETED' AND deposit_amount > 0
          AND deleted_at IS NULL ORDER BY id""", rs -> rs.getLong(1), companyId, orderId);
  }

  private static final String ORDER_COLUMNS = """
      id, company_id, version, order_no, status, customer_id, store_id, transaction_id, taken_by_employee_id,
      sales_staff_id, order_date, fulfillment, requested_date, delivery_address_line1, delivery_address_line2,
      delivery_city, delivery_province_code, delivery_postal_code, delivery_country_code, currency_id,
      place_of_supply, tax_exemption_code, tax_exemption_number, tax_exemption_holder, note, discount_percent,
      discount_amount, discount_reason_code, subtotal, line_discount_total, order_discount_total, gst_amount,
      hst_amount, qst_amount, pst_amount, tax_total, total, deposit_total, deposit_applied, cancelled_total,
      deposit_refunded, created_at, created_by""";
  private static final String LINE_COLUMNS = """
      id, company_id, version, order_id, line_no, product_id, description, quantity, unit_of_measure_id,
      unit_quantity, stock_quantity, list_price, unit_price, price_override_reason_code, discount_percent,
      discount_amount, discount_reason_code, order_discount_amount, tax_category_code, line_amount, tax_amount,
      sales_staff_id, source_location_id, sales_order_id, sales_order_line_id, pickup_transaction_id, invoice_id,
      invoice_no, fulfilled_on, change_transaction_id, cancelled_on, cancel_reason_code, added_transaction_id,
      replaced_by_line_id, created_at, created_by, updated_at, updated_by""";

  /**
   * The order moved to posted_customer_orders and its live lines to
   * posted_customer_order_lines (§35.9), keeping their ids, its active rows
   * deleted. The caller holds its lock. Returns whether it was there to move.
   */
  public boolean moveToPosted(UnitOfWork uow, long companyId, long orderId, Instant at, long userId) {
    int moved = Jdbc.update(uow, "INSERT INTO posted_customer_orders (" + ORDER_COLUMNS
        + ", completed_at, completed_by, updated_at, updated_by) SELECT "
        + ORDER_COLUMNS.replace("id, company_id, version,", "id, company_id, version + 1,")
        + ", ?, ?, ?, ? FROM pos_customer_orders WHERE company_id = ? AND id = ? AND deleted_at IS NULL",
        at, userId, at, userId, companyId, orderId);
    if (moved != 1) {
      return false;
    }
    Jdbc.update(uow, "INSERT INTO posted_customer_order_lines (" + LINE_COLUMNS + ") SELECT " + LINE_COLUMNS
        + " FROM pos_customer_order_lines WHERE company_id = ? AND order_id = ? AND deleted_at IS NULL",
        companyId, orderId);
    Jdbc.update(uow, "DELETE FROM pos_customer_order_lines WHERE company_id = ? AND order_id = ?", companyId,
        orderId);
    Jdbc.update(uow, "DELETE FROM pos_customer_orders WHERE company_id = ? AND id = ?", companyId, orderId);
    return true;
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
   * status from its lines (statusFromLines). Returns the status. The caller
   * holds its lock.
   */
  public CustomerOrderStatus afterFulfilment(UnitOfWork uow, long companyId, long orderId,
      BigDecimal depositApplied, Instant at, long userId) {
    CustomerOrderStatus status = statusFromLines(uow, companyId, orderId);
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
