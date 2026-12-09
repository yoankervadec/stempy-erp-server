package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * What sales staff and commissions read and write beyond the generic routes
 * (docs/ARCHITECTURE.md §33.11): who a sale is allocated to, plans' rates,
 * commission entries and their reports. No rules.
 */
public class SalesStaffRepository {

  /** A sales staff member as invoices and posting read them; planId null: no plan. */
  public record StaffRow(long id, String code, String name, boolean enabled, Long planId) {
  }

  /** A plan's rates: the default, per product category, per product. */
  public record PlanRates(long planId, BigDecimal defaultRate, Map<Long, BigDecimal> byCategory,
      Map<Long, BigDecimal> byProduct) {
  }

  /** One commission entry to write. */
  public record EntryRow(long companyId, long salesStaffId, long invoiceId, long lineId, LocalDate entryDate,
      CommissionEntryKind kind, Long planId, BigDecimal basisAmount, BigDecimal ratePercent,
      BigDecimal commissionAmount) {
  }

  /** What a line's entries add up to for one sales staff member. */
  public record LineCommission(long lineId, long salesStaffId, BigDecimal basisAmount, BigDecimal commissionAmount) {
  }

  /** One row of the commissions report: a sales staff member's period. */
  public record StaffTotals(long salesStaffId, String code, String name, BigDecimal netSales,
      BigDecimal commission) {
  }

  /** One row of the sales by staff report: who posted what over a period. */
  public record PostedByStaff(long staffId, long invoices, long creditNotes, BigDecimal netSales) {
  }

  private static String marks(int n) {
    return String.join(", ", Collections.nCopies(n, "?"));
  }

  /** The company's live sales staff with these ids. */
  public Map<Long, StaffRow> staff(UnitOfWork uow, long companyId, Collection<Long> ids) {
    if (ids.isEmpty()) {
      return Map.of();
    }
    List<Object> params = new ArrayList<>();
    params.add(companyId);
    params.addAll(ids);
    Map<Long, StaffRow> out = new HashMap<>();
    Jdbc.queryList(uow, "SELECT id, code, name, is_enabled, commission_plan_id FROM sales_staff"
        + " WHERE company_id = ? AND deleted_at IS NULL AND id IN (" + marks(ids.size()) + ")",
        rs -> new StaffRow(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
            rs.getBoolean("is_enabled"), rs.getObject("commission_plan_id", Long.class)),
        params.toArray()).forEach(s -> out.put(s.id(), s));
    return out;
  }

  /** The user's own enabled sales staff record in the company, if they have one. */
  public Optional<Long> staffOfUser(UnitOfWork uow, long companyId, long userId) {
    return Jdbc.queryFirst(uow, """
        SELECT id FROM sales_staff WHERE company_id = ? AND user_id = ? AND is_enabled AND deleted_at IS NULL""",
        rs -> rs.getLong(1), companyId, userId);
  }

  /** The live plans with these ids and their live rates. */
  public Map<Long, PlanRates> plans(UnitOfWork uow, long companyId, Collection<Long> planIds) {
    if (planIds.isEmpty()) {
      return Map.of();
    }
    List<Object> params = new ArrayList<>();
    params.add(companyId);
    params.addAll(planIds);
    Map<Long, PlanRates> out = new LinkedHashMap<>();
    Jdbc.queryList(uow, "SELECT id, default_rate_percent FROM commission_plans"
        + " WHERE company_id = ? AND deleted_at IS NULL AND id IN (" + marks(planIds.size()) + ")",
        rs -> new PlanRates(rs.getLong(1), rs.getBigDecimal(2), new HashMap<>(), new HashMap<>()),
        params.toArray()).forEach(p -> out.put(p.planId(), p));
    if (out.isEmpty()) {
      return out;
    }
    record Rate(long planId, Long categoryId, Long productId, BigDecimal rate) {
    }
    Jdbc.queryList(uow, "SELECT plan_id, product_category_id, product_id, rate_percent FROM commission_plan_rates"
        + " WHERE deleted_at IS NULL AND is_enabled AND plan_id IN (" + marks(out.size()) + ")",
        rs -> new Rate(rs.getLong(1), rs.getObject(2, Long.class), rs.getObject(3, Long.class), rs.getBigDecimal(4)),
        out.keySet().toArray()).forEach(r -> {
          PlanRates p = out.get(r.planId());
          if (r.productId() != null) {
            p.byProduct().put(r.productId(), r.rate());
          } else if (r.categoryId() != null) {
            p.byCategory().put(r.categoryId(), r.rate());
          }
        });
    return out;
  }

  public void insertEntry(UnitOfWork uow, EntryRow e, Instant at, long userId) {
    Jdbc.update(uow, """
        INSERT INTO commission_entries (company_id, version, sales_staff_id, invoice_id, line_id, entry_date, kind,
          commission_plan_id, basis_amount, rate_percent, commission_amount, created_at, created_by, updated_at,
          updated_by, live_key) VALUES (?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1)""",
        e.companyId(), e.salesStaffId(), e.invoiceId(), e.lineId(), e.entryDate(), e.kind().name(), e.planId(),
        e.basisAmount(), e.ratePercent(), e.commissionAmount(), at, userId, at, userId);
  }

  /** Who a posted line is allocated to. */
  public void setLineSalesStaff(UnitOfWork uow, long lineId, long salesStaffId, Instant at, long userId) {
    Jdbc.update(uow, """
        UPDATE sales_invoice_lines SET sales_staff_id = ?, updated_at = ?, updated_by = ?, version = version + 1
        WHERE id = ?""", salesStaffId, at, userId, lineId);
  }

  /** A posted invoice changed: its version moves on, and who it is allocated to when given (null: as it is). */
  public void touchInvoice(UnitOfWork uow, long invoiceId, Long salesStaffId, Instant at, long userId) {
    Jdbc.update(uow, """
        UPDATE sales_invoices SET sales_staff_id = COALESCE(?, sales_staff_id), updated_at = ?, updated_by = ?,
          version = version + 1
        WHERE id = ?""", salesStaffId, at, userId, invoiceId);
  }

  /** What each line's entries add up to per sales staff member, leaving out what nets to nothing. */
  public List<LineCommission> lineCommissions(UnitOfWork uow, long invoiceId) {
    return Jdbc.queryList(uow, """
        SELECT line_id, sales_staff_id, SUM(basis_amount), SUM(commission_amount) FROM commission_entries
        WHERE invoice_id = ? AND deleted_at IS NULL
        GROUP BY line_id, sales_staff_id
        HAVING SUM(basis_amount) <> 0 OR SUM(commission_amount) <> 0
        ORDER BY line_id, sales_staff_id""",
        rs -> new LineCommission(rs.getLong(1), rs.getLong(2), rs.getBigDecimal(3), rs.getBigDecimal(4)), invoiceId);
  }

  /** Each sales staff member's net sales and commission over a period (entries by date); one's when given. */
  public List<StaffTotals> commissions(UnitOfWork uow, long companyId, Long salesStaffId, LocalDate from,
      LocalDate to) {
    String sql = """
        SELECT s.id, s.code, s.name, SUM(e.basis_amount), SUM(e.commission_amount)
        FROM commission_entries e JOIN sales_staff s ON s.id = e.sales_staff_id
        WHERE e.company_id = ? AND e.deleted_at IS NULL AND e.entry_date BETWEEN ? AND ?""";
    Jdbc.RowMapper<StaffTotals> row = rs -> new StaffTotals(rs.getLong(1), rs.getString(2), rs.getString(3),
        rs.getBigDecimal(4), rs.getBigDecimal(5));
    String group = " GROUP BY s.id, s.code, s.name ORDER BY s.code";
    return salesStaffId == null
        ? Jdbc.queryList(uow, sql + group, row, companyId, from, to)
        : Jdbc.queryList(uow, sql + " AND s.id = ?" + group, row, companyId, from, to, salesStaffId);
  }

  /** Posted invoices and credit notes per user who posted them, over a period, in the base currency. */
  public List<PostedByStaff> salesByStaff(UnitOfWork uow, long companyId, LocalDate from, LocalDate to) {
    return Jdbc.queryList(uow, """
        SELECT staff_id, COALESCE(SUM(kind = 'INVOICE'), 0), COALESCE(SUM(kind = 'CREDIT_NOTE'), 0),
               COALESCE(SUM(CASE WHEN kind = 'CREDIT_NOTE' THEN -base_subtotal ELSE base_subtotal END), 0)
        FROM sales_invoices
        WHERE company_id = ? AND deleted_at IS NULL AND base_total IS NOT NULL AND staff_id IS NOT NULL
          AND invoice_date BETWEEN ? AND ?
        GROUP BY staff_id ORDER BY staff_id""",
        rs -> new PostedByStaff(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getBigDecimal(4)),
        companyId, from, to);
  }
}
