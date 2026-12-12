package com.lesconstructionssapete.stempyerpserver.modules.staff.operations;

import java.time.Instant;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.Employee;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffAudit;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffRepository;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffRepository.LockedEmployee;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Sets an employee's PIN (already hashed) or clears it (null), §37.2. The
 * version moves. Audited as PIN_SET or PIN_CLEARED (entity "employee") with
 * pinSetAt only: neither the PIN nor its hash is ever written to the audit log.
 * Clearing a PIN they don't have: 409 NO_PIN.
 */
public class SetEmployeePinOperation implements Operation<SetEmployeePinOperation.Input, Void> {

  /** @param pinHash null: clear the PIN */
  public record Input(long companyId, long id, String pinHash, long actingUserId, String requestId, Instant now) {
    @Override
    public String toString() {
      return "Input[companyId=" + companyId + ", id=" + id + ", clear=" + (pinHash == null) + "]";
    }
  }

  private final StaffRepository staff;
  private final AuditLog audit;

  public SetEmployeePinOperation(StaffRepository staff, AuditLog audit) {
    this.staff = staff;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    LockedEmployee e = staff.lockEmployee(uow, in.companyId(), in.id())
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "Employee " + in.id() + " not found"));
    boolean clear = in.pinHash() == null;
    if (clear && e.pinSetAt() == null) {
      throw new ConflictException("NO_PIN", "This employee has no PIN");
    }
    Instant setAt = clear ? null : in.now();
    staff.setPin(uow, in.companyId(), e.id(), in.pinHash(), setAt, in.actingUserId(), in.now());
    audit.record(uow, new AuditEntry(Employee.DEF.name(), e.id(), in.companyId(),
        clear ? StaffAudit.PIN_CLEARED : StaffAudit.PIN_SET, in.actingUserId(), in.requestId(), in.now(),
        Map.of(Employee.PIN_SET_AT.name(), new FieldChange(e.pinSetAt(), setAt))));
    return null;
  }
}
