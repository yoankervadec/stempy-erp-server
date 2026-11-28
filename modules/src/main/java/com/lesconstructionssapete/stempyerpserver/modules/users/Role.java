package com.lesconstructionssapete.stempyerpserver.modules.users;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A named set of permissions (roles, docs/ARCHITECTURE.md §16.2), defined once
 * for the whole install and given to users per company. The permissions
 * themselves are rows of role_permissions, read and written by RoleService,
 * not fields of this entity.
 *
 * The generic routes only read it; writes are RoleService's. Roles are
 * disabled, never deleted: a disabled role gives nothing to anyone.
 */
public class Role extends StandardEntity {

  /** Upper-case letters, digits and '_', starting with a letter: ACCOUNTANT, AP_CLERK. */
  static final String CODE_PATTERN = "[A-Z][A-Z0-9_]{0,49}";

  public static final EntityDefinition<Role> DEF = Entities.defineGlobal("role", "roles", Role::new);

  public static final Field<Role, String> CODE = DEF.string(
      "code", "code", Role::code, Role::setCode)
      .required().unique().immutable().maxLength(50).pattern(CODE_PATTERN).filterable().sortable();

  public static final Field<Role, String> NAME = DEF.string(
      "name", "name", Role::name, Role::setName)
      .required().maxLength(255).filterable().sortable();

  public static final Field<Role, String> DESCRIPTION = DEF.string(
      "description", "description", Role::description, Role::setDescription)
      .maxLength(255).filterable();

  /** Every permission the code declares, including those added by later releases. */
  public static final Field<Role, Boolean> ALL_PERMISSIONS = DEF.bool(
      "allPermissions", "all_permissions", Role::allPermissions, Role::setAllPermissions)
      .filterable();

  public static final Field<Role, Boolean> IS_ENABLED = DEF.bool(
      "isEnabled", "is_enabled", Role::isEnabled, Role::setEnabled)
      .filterable();

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    IS_ENABLED.defaultValue(true);
    ALL_PERMISSIONS.defaultValue(false);
    DEF.subtitleField(NAME).listColumns(CODE, NAME, ALL_PERMISSIONS, IS_ENABLED).defaultSort(SortKey.asc(CODE));
  }

  private String code;
  private String name;
  private String description;
  private boolean allPermissions;
  private boolean enabled = true;

  public String code() {
    return code;
  }

  public void setCode(String code) {
    this.code = code;
  }

  public String name() {
    return name;
  }

  public void setName(String name) {
    this.name = name;
  }

  public String description() {
    return description;
  }

  public void setDescription(String description) {
    this.description = description;
  }

  public boolean allPermissions() {
    return allPermissions;
  }

  public void setAllPermissions(boolean allPermissions) {
    this.allPermissions = allPermissions;
  }

  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled(boolean enabled) {
    this.enabled = enabled;
  }
}
