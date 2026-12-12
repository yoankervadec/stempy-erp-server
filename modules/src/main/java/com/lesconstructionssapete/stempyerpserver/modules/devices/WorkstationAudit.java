package com.lesconstructionssapete.stempyerpserver.modules.devices;

import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.devices.WorkstationRepository.LockedWorkstation;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/** The audit actions of pairing (docs/ARCHITECTURE.md §36.3), on entity "workstation", with what they change. */
public final class WorkstationAudit {

  public static final String PAIRED = "PAIRED";
  public static final String UNPAIRED = "UNPAIRED";

  private WorkstationAudit() {
  }

  /** What unpairing a row clears. */
  public static Map<String, FieldChange> unpaired(LockedWorkstation w) {
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put(Workstation.PAIRED.name(), new FieldChange(true, false));
    if (w.pairedHost() != null) {
      changes.put(Workstation.PAIRED_HOST.name(), new FieldChange(w.pairedHost(), null));
    }
    return changes;
  }
}
