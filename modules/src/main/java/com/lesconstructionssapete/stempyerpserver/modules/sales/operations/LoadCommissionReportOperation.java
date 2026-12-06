package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository.PostedByStaff;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository.StaffTotals;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * The figures of the staff reports over a period (§33.11): commissions per
 * sales staff member (one's when given), or the posted sales per user who
 * posted them.
 */
public class LoadCommissionReportOperation implements Operation<LoadCommissionReportOperation.Input,
    LoadCommissionReportOperation.Output> {

  /** @param byStaff true: sales by staff; false: commissions */
  public record Input(long companyId, Long salesStaffId, LocalDate from, LocalDate to, boolean byStaff) {

    public static Input commissions(long companyId, Long salesStaffId, LocalDate from, LocalDate to) {
      return new Input(companyId, salesStaffId, from, to, false);
    }

    public static Input byStaff(long companyId, LocalDate from, LocalDate to) {
      return new Input(companyId, null, from, to, true);
    }
  }

  /** One of the two lists, the other empty. */
  public record Output(List<StaffTotals> commissions, List<PostedByStaff> byStaff) {
  }

  private final SalesStaffRepository staff;

  public LoadCommissionReportOperation(SalesStaffRepository staff) {
    this.staff = staff;
  }

  @Override
  public Output execute(UnitOfWork uow, Input in) {
    return in.byStaff()
        ? new Output(List.of(), staff.salesByStaff(uow, in.companyId(), in.from(), in.to()))
        : new Output(staff.commissions(uow, in.companyId(), in.salesStaffId(), in.from(), in.to()), List.of());
  }
}
