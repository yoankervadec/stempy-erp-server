package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * What commissions read and write beyond the generic routes
 * (docs/ARCHITECTURE.md §33.11): who a posted line is allocated to,
 * commission entries and their reports. Employees and plans are the staff
 * module's (StaffApi). No rules.
 */
public class CommissionRepository {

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
        SELECT s.id, s.employee_no, s.name, SUM(e.basis_amount), SUM(e.commission_amount)
        FROM commission_entries e JOIN employees s ON s.id = e.sales_staff_id
        WHERE e.company_id = ? AND e.deleted_at IS NULL AND e.entry_date BETWEEN ? AND ?""";
    Jdbc.RowMapper<StaffTotals> row = rs -> new StaffTotals(rs.getLong(1), rs.getString(2), rs.getString(3),
        rs.getBigDecimal(4), rs.getBigDecimal(5));
    String group = " GROUP BY s.id, s.employee_no, s.name ORDER BY s.employee_no";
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
