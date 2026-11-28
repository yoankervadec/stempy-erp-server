package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;
import com.lesconstructionssapete.stempyerpserver.platform.write.FieldChanges;

/**
 * The columns of a user account an administrator may set. Component names are
 * the API field names (User.DEF), so audit changes read like the generic
 * entity's.
 */
public record UserFields(String userNo, String name, boolean isEnabled) {

  /** The changes between two versions, for the audit log. {@code before} null: a creation. */
  public static Map<String, FieldChange> changes(UserFields before, UserFields after) {
    return FieldChanges.records(before, after);
  }
}
