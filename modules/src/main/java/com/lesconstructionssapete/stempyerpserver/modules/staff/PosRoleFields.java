package com.lesconstructionssapete.stempyerpserver.modules.staff;

import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;
import com.lesconstructionssapete.stempyerpserver.platform.write.FieldChanges;

/** The columns of a POS role an administrator may set (PosRole.DEF field names); its permissions are rows. */
public record PosRoleFields(String code, String name, boolean allPermissions, boolean isEnabled) {

  /** The changes between two versions, for the audit log. {@code before} null: a creation. */
  public static Map<String, FieldChange> changes(PosRoleFields before, PosRoleFields after) {
    return FieldChanges.records(before, after);
  }
}
