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
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository.EntryRow;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository.PlanRates;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository.StaffRow;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindSalesStaffOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCommissionPlansOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.RecordCommissionsOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.shared.Money;

/**
 * Sales staff and commissions at posting (docs/ARCHITECTURE.md §33.11):
 * every line goes to a sales staff member (its own, else the invoice's),
 * enabled, and earns them a commission entry at their plan's rate, in the
 * base currency; a credit note's entries are negative.
 */
class CommissionPostingService {

  /** Who each line goes to, line id -> sales staff member, and who they are. */
  record Allocation(Map<Long, Long> lineStaff, Map<Long, StaffRow> staff) {
  }

  private final FindSalesStaffOperation findStaff;
  private final LoadCommissionPlansOperation loadPlans;
  private final RecordCommissionsOperation record;

  CommissionPostingService(FindSalesStaffOperation findStaff, LoadCommissionPlansOperation loadPlans,
      RecordCommissionsOperation record) {
    this.findStaff = findStaff;
    this.loadPlans = loadPlans;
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
    Map<Long, StaffRow> staff = staff(uow, companyId, new LinkedHashSet<>(lineStaff.values()));
    for (int i = 0; i < lines.size(); i++) {
      String at = SalesInvoiceService.LINES + "[" + i + "]." + SalesInvoiceLine.SALES_STAFF_ID.name();
      Long id = lineStaff.get(lines.get(i).id());
      if (id == null) {
        v.add(at, "SALES_STAFF_REQUIRED", "each line needs a sales staff member, or the invoice one");
      } else if (staff.get(id) == null || !staff.get(id).enabled()) {
        String code = staff.get(id) == null ? String.valueOf(id) : staff.get(id).code();
        v.add(at, "SALES_STAFF_DISABLED", "sales staff " + code + " is disabled", Validation.params("code", code));
      }
    }
    return new Allocation(lineStaff, staff);
  }

  Map<Long, StaffRow> staff(UnitOfWork uow, long companyId, Set<Long> ids) {
    return ids.isEmpty() ? Map.of() : findStaff.execute(uow, new FindSalesStaffOperation.Input(companyId, ids));
  }

  /** The plans of these sales staff members, by plan id. */
  Map<Long, PlanRates> plans(UnitOfWork uow, long companyId, Iterable<StaffRow> staff) {
    Set<Long> ids = new LinkedHashSet<>();
    staff.forEach(s -> {
      if (s.planId() != null) {
        ids.add(s.planId());
      }
    });
    return ids.isEmpty() ? Map.of() : loadPlans.execute(uow, new LoadCommissionPlansOperation.Input(companyId, ids));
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
      StaffRow s = allocation.staff().get(staffId);
      Money basis = Commissions.basis(line.lineAmount(), rate, base, creditNote);
      entries.add(entry(companyId, invoice.id(), line.id(), invoice.invoiceDate(), CommissionEntryKind.POSTING, s,
          plans, line.productId() == null ? null : products.get(line.productId()), line.productId(), basis));
    }
    record.execute(uow, new RecordCommissionsOperation.Input(allocation.lineStaff(), entries, at, userId));
  }

  /** An entry for {@code s} on a line with this basis, at their plan's rate for the product. */
  static EntryRow entry(long companyId, long invoiceId, long lineId, LocalDate date, CommissionEntryKind kind,
      StaffRow s, Map<Long, PlanRates> plans, ProductInfo product, Long productId, Money basis) {
    PlanRates plan = s.planId() == null ? null : plans.get(s.planId());
    BigDecimal ratePercent = Commissions.rate(plan, productId, product == null ? null : product.productCategoryId());
    Money commission = Commissions.commission(basis, ratePercent);
    return new EntryRow(companyId, s.id(), invoiceId, lineId, date, kind, plan == null ? null : plan.planId(),
        basis.amount(), ratePercent, commission.amount());
  }
}
