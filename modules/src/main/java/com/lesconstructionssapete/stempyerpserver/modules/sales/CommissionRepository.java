package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Insert;
import com.lesconstructionssapete.stempyerpserver.platform.query.Update;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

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
    Insert.into(CommissionEntry.DEF)
        .set(CommissionEntry.SALES_STAFF_ID, e.salesStaffId())
        .set(CommissionEntry.INVOICE_ID, e.invoiceId())
        .set(CommissionEntry.LINE_ID, e.lineId())
        .set(CommissionEntry.ENTRY_DATE, e.entryDate())
        .set(CommissionEntry.KIND, e.kind())
        .set(CommissionEntry.COMMISSION_PLAN_ID, e.planId())
        .set(CommissionEntry.BASIS_AMOUNT, e.basisAmount())
        .set(CommissionEntry.RATE_PERCENT, e.ratePercent())
        .set(CommissionEntry.COMMISSION_AMOUNT, e.commissionAmount())
        .run(uow, new WriteContext(e.companyId(), userId, at));
  }

  /** Who a posted line is allocated to. */
  public void setLineSalesStaff(UnitOfWork uow, WriteContext ctx, long lineId, long salesStaffId) {
    Update.of(PostedSalesInvoiceLine.DEF)
        .set(PostedSalesInvoiceLine.SALES_STAFF_ID, salesStaffId)
        .where(PostedSalesInvoiceLine.DEF.id().eq(lineId))
        .run(uow, ctx);
  }

  /** A posted invoice changed: its version moves on, and who it is allocated to when given (null: as it is). */
  public void touchInvoice(UnitOfWork uow, long invoiceId, Long salesStaffId, Instant at, long userId) {
    Jdbc.update(uow, """
        UPDATE posted_sales_invoices SET sales_staff_id = COALESCE(?, sales_staff_id), updated_at = ?, updated_by = ?,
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
        FROM posted_sales_invoices
        WHERE company_id = ? AND staff_id IS NOT NULL AND invoice_date BETWEEN ? AND ?
        GROUP BY staff_id ORDER BY staff_id""",
        rs -> new PostedByStaff(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getBigDecimal(4)),
        companyId, from, to);
  }
}
