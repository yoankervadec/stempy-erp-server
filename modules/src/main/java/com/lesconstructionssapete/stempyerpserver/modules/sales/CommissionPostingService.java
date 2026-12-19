package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingInvoice;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingLine;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CommissionRepository.EntryRow;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.RecordCommissionsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi.Employee;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi.PlanRates;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.shared.Money;

/**
 * Sales staff and commissions at posting (docs/ARCHITECTURE.md §33.11):
 * every line goes to a sales staff member, an employee (its own, else the
 * invoice's), enabled, and earns them a commission entry at their plan's
 * rate, in the base currency; a credit note's entries are negative.
 * Employees and plans are the staff module's (StaffApi).
 */
class CommissionPostingService {

  /** Who each line goes to, line id -> sales staff member, and who they are. */
  record Allocation(Map<Long, Long> lineStaff, Map<Long, Employee> staff) {
  }

  private final StaffApi staffApi;
  private final RecordCommissionsOperation record;

  CommissionPostingService(StaffApi staffApi, RecordCommissionsOperation record) {
    this.staffApi = staffApi;
    this.record = record;
  }

  /**
   * Who each line goes to; SALES_STAFF_REQUIRED on a line with no one (nor
   * the invoice), SALES_STAFF_DISABLED on one whose member is disabled (or
   * gone), added to {@code v}.
   */
  Allocation allocate(UnitOfWork uow, long companyId, PostingInvoice invoice, List<PostingLine> lines,
      Validation v) {
    Map<Long, Long> lineStaff = new LinkedHashMap<>();
    for (PostingLine line : lines) {
      Long id = line.salesStaffId() != null ? line.salesStaffId() : invoice.salesStaffId();
      if (id != null) {
        lineStaff.put(line.id(), id);
      }
    }
    Map<Long, Employee> staff = staff(uow, companyId, new LinkedHashSet<>(lineStaff.values()));
    for (int i = 0; i < lines.size(); i++) {
      String at = SalesInvoiceService.LINES + "[" + i + "]." + SalesInvoiceLine.SALES_STAFF_ID.name();
      Long id = lineStaff.get(lines.get(i).id());
      if (id == null) {
        v.add(at, "SALES_STAFF_REQUIRED", "each line needs a sales staff member, or the invoice one");
      } else if (staff.get(id) == null || !staff.get(id).isEnabled()) {
        String code = staff.get(id) == null ? String.valueOf(id) : staff.get(id).employeeNo();
        v.add(at, "SALES_STAFF_DISABLED", "sales staff " + code + " is disabled", Validation.params("code", code));
      }
    }
    return new Allocation(lineStaff, staff);
  }

  Map<Long, Employee> staff(UnitOfWork uow, long companyId, Set<Long> ids) {
    return staffApi.employees(uow, companyId, ids);
  }

  /** The plans of these sales staff members, by plan id. */
  Map<Long, PlanRates> plans(UnitOfWork uow, long companyId, Iterable<Employee> staff) {
    Set<Long> ids = new LinkedHashSet<>();
    staff.forEach(s -> {
      if (s.commissionPlanId() != null) {
        ids.add(s.commissionPlanId());
      }
    });
    return staffApi.commissionPlans(uow, companyId, ids);
  }

  /**
   * Writes each line's sales staff member and its entry, converted at
   * {@code rate} to {@code base}. The caller holds the invoice's lock.
   */
  void record(UnitOfWork uow, long companyId, PostingInvoice invoice, List<PostingLine> lines,
      Allocation allocation, Map<Long, ProductInfo> products, BigDecimal rate, Currency base, Instant at,
      long userId) {
    Map<Long, PlanRates> plans = plans(uow, companyId, allocation.staff().values());
    boolean creditNote = invoice.kind() == InvoiceKind.CREDIT_NOTE;
    List<EntryRow> entries = new ArrayList<>();
    for (PostingLine line : lines) {
      long staffId = allocation.lineStaff().get(line.id());
      Employee s = allocation.staff().get(staffId);
      Money basis = Commissions.basis(line.lineAmount(), rate, base, creditNote);
      entries.add(entry(companyId, invoice.id(), line.id(), invoice.invoiceDate(), CommissionEntryKind.POSTING, s,
          plans, line.productId() == null ? null : products.get(line.productId()), line.productId(), basis));
    }
    record.execute(uow, new RecordCommissionsOperation.Input(companyId, allocation.lineStaff(), entries, at, userId));
  }

  /** An entry for {@code s} on a line with this basis, at their plan's rate for the product. */
  static EntryRow entry(long companyId, long invoiceId, long lineId, LocalDate date, CommissionEntryKind kind,
      Employee s, Map<Long, PlanRates> plans, ProductInfo product, Long productId, Money basis) {
    PlanRates plan = s.commissionPlanId() == null ? null : plans.get(s.commissionPlanId());
    BigDecimal ratePercent = Commissions.rate(plan, productId, product == null ? null : product.productCategoryId());
    Money commission = Commissions.commission(basis, ratePercent);
    return new EntryRow(companyId, s.id(), invoiceId, lineId, date, kind, plan == null ? null : plan.planId(),
        basis.amount(), ratePercent, commission.amount());
  }
}
