package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;
import com.lesconstructionssapete.stempyerpserver.modules.staff.CommissionPlan;
import com.lesconstructionssapete.stempyerpserver.modules.staff.Employee;

/**
 * What a sales staff member earned on one line (commission_entries,
 * docs/ARCHITECTURE.md §33.11), in the company's base currency: written when
 * the invoice or credit note posts (POSTING; a credit note's negative), and
 * by a reassignment (REASSIGNMENT: the old one's negative, the new one's).
 * Read-only: never changed, never deleted.
 */
public final class CommissionEntry extends StandardEntity {

  public static final EntityDefinition<CommissionEntry> DEF = Entities.define("commissionEntry",
      "commission_entries", CommissionEntry::new);

  public static final Field<CommissionEntry, Long> SALES_STAFF_ID = DEF.integer("salesStaffId", "sales_staff_id",
      e -> e.salesStaffId, (e, v) -> e.salesStaffId = v).readOnly();
  public static final Field<CommissionEntry, Long> INVOICE_ID = DEF.integer("invoiceId", "invoice_id",
      e -> e.invoiceId, (e, v) -> e.invoiceId = v).readOnly();
  public static final Field<CommissionEntry, Long> LINE_ID = DEF.integer("lineId", "line_id", e -> e.lineId,
      (e, v) -> e.lineId = v).readOnly();
  /** The document's date: the period the entry counts in. */
  public static final Field<CommissionEntry, LocalDate> ENTRY_DATE = DEF.date("entryDate", "entry_date",
      e -> e.entryDate, (e, v) -> e.entryDate = v).readOnly();
  public static final Field<CommissionEntry, CommissionEntryKind> KIND = DEF.enumeration("kind", "kind",
      CommissionEntryKind.class, e -> e.kind, (e, v) -> e.kind = v).readOnly();
  public static final Field<CommissionEntry, Long> COMMISSION_PLAN_ID = DEF.integer("commissionPlanId",
      "commission_plan_id", e -> e.commissionPlanId, (e, v) -> e.commissionPlanId = v).readOnly();
  /** The line's amount in the base currency: negative on a credit note. */
  public static final Field<CommissionEntry, BigDecimal> BASIS_AMOUNT = DEF.amount("basisAmount", "basis_amount",
      e -> e.basisAmount, (e, v) -> e.basisAmount = v).readOnly();
  public static final Field<CommissionEntry, BigDecimal> RATE_PERCENT = DEF.percent("ratePercent", "rate_percent",
      e -> e.ratePercent, (e, v) -> e.ratePercent = v).readOnly().scale(4);
  public static final Field<CommissionEntry, BigDecimal> COMMISSION_AMOUNT = DEF.amount("commissionAmount",
      "commission_amount", e -> e.commissionAmount, (e, v) -> e.commissionAmount = v).readOnly();

  public static final Relation<CommissionEntry, Employee> SALES_STAFF_REL = DEF.manyToOne("salesStaff",
      () -> Employee.DEF, "sales_staff_id");
  public static final Relation<CommissionEntry, PostedSalesInvoice> INVOICE_REL = DEF.manyToOne("invoice",
      () -> PostedSalesInvoice.DEF, "invoice_id");
  public static final Relation<CommissionEntry, PostedSalesInvoiceLine> LINE_REL = DEF.manyToOne("line",
      () -> PostedSalesInvoiceLine.DEF, "line_id");
  public static final Relation<CommissionEntry, CommissionPlan> COMMISSION_PLAN_REL = DEF.manyToOne(
      "commissionPlan", () -> CommissionPlan.DEF, "commission_plan_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4): newest first. */
  static {
    for (Field<CommissionEntry, BigDecimal> f : List.of(BASIS_AMOUNT, COMMISSION_AMOUNT)) {
      f.money().rounded();
    }
    DEF.listColumns(ENTRY_DATE, SALES_STAFF_ID, INVOICE_ID, KIND, BASIS_AMOUNT, RATE_PERCENT, COMMISSION_AMOUNT)
        .defaultSort(SortKey.desc(ENTRY_DATE));
  }

  private Long salesStaffId;
  private Long invoiceId;
  private Long lineId;
  private LocalDate entryDate;
  private CommissionEntryKind kind;
  private Long commissionPlanId;
  private BigDecimal basisAmount;
  private BigDecimal ratePercent;
  private BigDecimal commissionAmount;
}
