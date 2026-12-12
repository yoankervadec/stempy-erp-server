package com.lesconstructionssapete.stempyerpserver.modules.devices.operations;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.Workstation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.WorkstationAudit;
import com.lesconstructionssapete.stempyerpserver.modules.devices.WorkstationRepository;
import com.lesconstructionssapete.stempyerpserver.modules.devices.WorkstationRepository.LockedWorkstation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.WorkstationRepository.Pairing;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Pairs a workstation to the computer asking (docs/ARCHITECTURE.md §36.3):
 * the row is locked and its version checked, any other row of the company
 * paired to the same install is unpaired first (one row per install and
 * company), then the row takes the new key, replacing any it had. Audited as
 * PAIRED, and UNPAIRED for each row it took the install from. Returns the
 * rows whose key changed: this one, then those it took the install from.
 */
public class PairWorkstationOperation implements Operation<PairWorkstationOperation.Input, List<Long>> {

  public record Input(long companyId, long id, long expectedVersion, Pairing pairing, long userId,
      String requestId) {
    @Override
    public String toString() {
      return "Input[companyId=" + companyId + ", id=" + id + ", expectedVersion=" + expectedVersion + "]";
    }
  }

  private final WorkstationRepository repository;
  private final AuditLog audit;

  public PairWorkstationOperation(WorkstationRepository repository, AuditLog audit) {
    this.repository = repository;
    this.audit = audit;
  }

  @Override
  public List<Long> execute(UnitOfWork uow, Input in) {
    LockedWorkstation w = repository.findForUpdate(uow, in.companyId(), in.id())
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "Workstation " + in.id() + " not found"));
    if (w.version() != in.expectedVersion()) {
      throw new ConflictException("VERSION_CONFLICT", "workstation was changed by someone else; reload and retry");
    }
    Pairing p = in.pairing();
    List<Long> changed = new ArrayList<>(List.of(w.id()));
    for (LockedWorkstation other : repository.findPairedToInstallForUpdate(uow, in.companyId(), p.installId(),
        w.id())) {
      repository.unpair(uow, in.companyId(), other.id(), p.at(), in.userId());
      changed.add(other.id());
      audit.record(uow, new AuditEntry(Workstation.DEF.name(), other.id(), in.companyId(),
          WorkstationAudit.UNPAIRED, in.userId(), in.requestId(), p.at(), WorkstationAudit.unpaired(other)));
    }
    repository.pair(uow, in.companyId(), w.id(), p, in.userId());

    Map<String, FieldChange> changes = new LinkedHashMap<>();
    put(changes, Workstation.PAIRED.name(), w.paired(), true);
    put(changes, Workstation.PAIRED_AT.name(), w.pairedAt(), p.at());
    put(changes, Workstation.PAIRED_HOST.name(), w.pairedHost(), p.host());
    put(changes, Workstation.PAIRED_PLATFORM.name(), w.pairedPlatform(), p.platform());
    put(changes, Workstation.CLIENT_VERSION.name(), w.clientVersion(), p.clientVersion());
    audit.record(uow, new AuditEntry(Workstation.DEF.name(), w.id(), in.companyId(), WorkstationAudit.PAIRED, in.userId(),
        in.requestId(), p.at(), changes));
    return changed;
  }

  private static void put(Map<String, FieldChange> changes, String field, Object before, Object after) {
    if (!Objects.equals(before, after)) {
      changes.put(field, new FieldChange(before, after));
    }
  }
}
