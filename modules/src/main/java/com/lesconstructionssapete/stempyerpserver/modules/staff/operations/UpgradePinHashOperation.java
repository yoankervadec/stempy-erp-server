package com.lesconstructionssapete.stempyerpserver.modules.staff.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Replaces a PIN hash by a stronger one of the same PIN, after a successful check; not audited. */
public class UpgradePinHashOperation implements Operation<UpgradePinHashOperation.Input, Void> {

  public record Input(long companyId, long employeeId, String oldHash, String newHash) {
    @Override
    public String toString() {
      return "Input[companyId=" + companyId + ", employeeId=" + employeeId + "]";
    }
  }

  private final StaffRepository staff;

  public UpgradePinHashOperation(StaffRepository staff) {
    this.staff = staff;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    staff.upgradePinHash(uow, in.companyId(), in.employeeId(), in.oldHash(), in.newHash());
    return null;
  }
}
