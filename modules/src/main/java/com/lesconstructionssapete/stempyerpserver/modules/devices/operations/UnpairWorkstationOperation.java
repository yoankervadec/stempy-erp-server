package com.lesconstructionssapete.stempyerpserver.modules.devices.operations;

import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.Workstation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.WorkstationAudit;
import com.lesconstructionssapete.stempyerpserver.modules.devices.WorkstationRepository;
import com.lesconstructionssapete.stempyerpserver.modules.devices.WorkstationRepository.LockedWorkstation;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;

/**
 * Drops a workstation's key (docs/ARCHITECTURE.md §36.3): the computer that
 * held it is no longer recognized. 409 NOT_PAIRED when it holds none.
 * Audited as UNPAIRED.
 */
public class UnpairWorkstationOperation implements Operation<UnpairWorkstationOperation.Input, Void> {

  public record Input(long companyId, long id, long userId, String requestId, Instant now) {
  }

  private final WorkstationRepository repository;
  private final AuditLog audit;

  public UnpairWorkstationOperation(WorkstationRepository repository, AuditLog audit) {
    this.repository = repository;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    LockedWorkstation w = repository.findForUpdate(uow, in.companyId(), in.id())
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "Workstation " + in.id() + " not found"));
    if (!w.paired()) {
      throw new ConflictException("NOT_PAIRED", "This workstation is not paired");
    }
    repository.unpair(uow, in.companyId(), w.id(), in.now(), in.userId());
    audit.record(uow, new AuditEntry(Workstation.DEF.name(), w.id(), in.companyId(), WorkstationAudit.UNPAIRED,
        in.userId(), in.requestId(), in.now(), WorkstationAudit.unpaired(w)));
    return null;
  }
}
