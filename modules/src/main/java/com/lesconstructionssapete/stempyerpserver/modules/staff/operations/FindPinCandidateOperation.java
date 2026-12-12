package com.lesconstructionssapete.stempyerpserver.modules.staff.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffRepository;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffRepository.PinCandidate;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The company's live employee with this staff ID, with their PIN hash and whether they work at the site (§37.2). */
public class FindPinCandidateOperation implements Operation<FindPinCandidateOperation.Input, Optional<PinCandidate>> {

  public record Input(long companyId, String employeeNo, long siteId) {
  }

  private final StaffRepository staff;

  public FindPinCandidateOperation(StaffRepository staff) {
    this.staff = staff;
  }

  @Override
  public Optional<PinCandidate> execute(UnitOfWork uow, Input in) {
    return staff.pinCandidate(uow, in.companyId(), in.employeeNo(), in.siteId());
  }
}
