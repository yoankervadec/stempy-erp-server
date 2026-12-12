package com.lesconstructionssapete.stempyerpserver.modules.staff;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * What an employee may do in the POS (docs/ARCHITECTURE.md §37.2): a named set
 * of POS permissions (pos.*), each company's own. An employee holds at most
 * one. Not a user role: user roles grant back-office permissions only, POS
 * roles POS ones only. The permissions are rows of pos_role_permissions,
 * written by PosRoleService, not fields of this entity.
 *
 * The generic routes only read it; writes are PosRoleService's. Disabled,
 * never deleted: a disabled POS role gives nothing.
 */
public class PosRole extends StandardEntity {

  /** As a user role's: CASHIER, SALES_PERSON. */
  static final String CODE_PATTERN = "[A-Z][A-Z0-9_]{0,49}";

  public static final EntityDefinition<PosRole> DEF = Entities.define("posRole", "pos_roles", PosRole::new);

  public static final Field<PosRole, String> CODE = DEF.string("code", "code", r -> r.code, (r, v) -> r.code = v)
      .required().unique().immutable().maxLength(50).pattern(CODE_PATTERN);
  public static final Field<PosRole, String> NAME = DEF.string("name", "name", r -> r.name, (r, v) -> r.name = v)
      .required().maxLength(255);
  /** Every POS permission the code declares, including those added by later releases. */
  public static final Field<PosRole, Boolean> ALL_PERMISSIONS = DEF.bool("allPermissions", "all_permissions",
      r -> r.allPermissions, (r, v) -> r.allPermissions = v);
  public static final Field<PosRole, Boolean> IS_ENABLED = DEF.enabled(r -> r.isEnabled,
      (r, v) -> r.isEnabled = v);

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    ALL_PERMISSIONS.defaultValue(false);
    DEF.subtitleField(NAME).listColumns(CODE, NAME, ALL_PERMISSIONS, IS_ENABLED).defaultSort(SortKey.asc(CODE));
  }

  private String code;
  private String name;
  private boolean allPermissions;
  private boolean isEnabled = true;
}
