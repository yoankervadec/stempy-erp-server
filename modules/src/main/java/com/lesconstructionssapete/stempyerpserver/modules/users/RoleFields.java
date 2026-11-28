package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;
import com.lesconstructionssapete.stempyerpserver.platform.write.FieldChanges;

/**
 * The columns of a role an administrator may set (Role.DEF field names). Its
 * permissions are kept apart: they are rows, not columns.
 *
 * @param description null: none
 */
public record RoleFields(String code, String name, String description, boolean allPermissions, boolean isEnabled) {

  /** The changes between two versions, for the audit log. {@code before} null: a creation. */
  public static Map<String, FieldChange> changes(RoleFields before, RoleFields after) {
    return FieldChanges.records(before, after);
  }
}
