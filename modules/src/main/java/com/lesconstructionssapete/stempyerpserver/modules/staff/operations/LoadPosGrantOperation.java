package com.lesconstructionssapete.stempyerpserver.modules.staff.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffRepository;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffRepository.PosGrant;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * What an employee's POS role gives at a store (§37.2, §37.6); empty when the
 * employee or the role is disabled, there is none, or they may not work there.
 */
public class LoadPosGrantOperation implements Operation<LoadPosGrantOperation.Input, Optional<PosGrant>> {

  public record Input(long companyId, long employeeId, long siteId) {
  }

  private final StaffRepository staff;

  public LoadPosGrantOperation(StaffRepository staff) {
    this.staff = staff;
  }

  @Override
  public Optional<PosGrant> execute(UnitOfWork uow, Input in) {
    return staff.posGrant(uow, in.companyId(), in.employeeId(), in.siteId());
  }
}
