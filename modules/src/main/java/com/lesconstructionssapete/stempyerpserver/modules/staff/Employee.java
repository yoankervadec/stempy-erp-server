package com.lesconstructionssapete.stempyerpserver.modules.staff;

import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.Site;
import com.lesconstructionssapete.stempyerpserver.modules.users.User;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A person who works for the company (employees, docs/ARCHITECTURE.md §37):
 * a staff ID, a home store and the other stores they may work at (its lines,
 * EmployeeSite), the commission plan of what they sell, and optionally the
 * user account of the same person (at most one live employee per user in a
 * company). Sales are allocated to employees (salesStaffId, §33.11). In the
 * POS, an employee signs in with their staff ID and PIN and may do what their
 * POS role gives (§37.2, StaffApi.checkPin).
 */
public final class Employee extends StandardEntity {

  public static final EntityDefinition<Employee> DEF = Entities.define("employee", "employees", Employee::new);

  /** Typed or scanned at the till (a badge): upper-case letters, digits, '_' and '-'. */
  public static final Field<Employee, String> EMPLOYEE_NO = DEF.string("employeeNo", "employee_no",
      e -> e.employeeNo, (e, v) -> e.employeeNo = v).required().unique().immutable().maxLength(20)
      .pattern("[A-Z0-9][A-Z0-9_-]{0,19}");
  public static final Field<Employee, String> NAME = DEF.string("name", "name", e -> e.name, (e, v) -> e.name = v)
      .required().maxLength(255);
  public static final Field<Employee, Long> USER_ID = DEF.integer("userId", "user_id", e -> e.userId,
      (e, v) -> e.userId = v).unique();
  /** A STORE site (EmployeeRules). */
  public static final Field<Employee, Long> HOME_SITE_ID = DEF.integer("homeSiteId", "home_site_id",
      e -> e.homeSiteId, (e, v) -> e.homeSiteId = v).required();
  /** Without one, no POS. A disabled role is refused when newly named (References.DISABLED). */
  public static final Field<Employee, Long> POS_ROLE_ID = DEF.integer("posRoleId", "pos_role_id",
      e -> e.posRoleId, (e, v) -> e.posRoleId = v);
  /** When the PIN was last set; null: no PIN. Written only by the PIN actions; the hash never leaves the server. */
  public static final Field<Employee, Instant> PIN_SET_AT = DEF.instant("pinSetAt", "pin_set_at",
      e -> e.pinSetAt, (e, v) -> e.pinSetAt = v).readOnly();
  public static final Field<Employee, Long> COMMISSION_PLAN_ID = DEF.integer("commissionPlanId",
      "commission_plan_id", e -> e.commissionPlanId, (e, v) -> e.commissionPlanId = v);
  public static final Field<Employee, Boolean> IS_ENABLED = DEF.enabled(e -> e.isEnabled,
      (e, v) -> e.isEnabled = v);

  public static final Relation<Employee, User> USER_REL = DEF.manyToOne("user", () -> User.DEF, "user_id");
  public static final Relation<Employee, Site> HOME_SITE_REL = DEF.manyToOne("homeSite", () -> Site.DEF,
      "home_site_id");
  public static final Relation<Employee, PosRole> POS_ROLE_REL = DEF.manyToOne("posRole", () -> PosRole.DEF,
      "pos_role_id");
  public static final Relation<Employee, CommissionPlan> COMMISSION_PLAN_REL = DEF.manyToOne("commissionPlan",
      () -> CommissionPlan.DEF, "commission_plan_id");
  /** The other stores they may work at. */
  public static final Relation<Employee, EmployeeSite> STORES_REL = DEF.oneToMany("stores",
      () -> EmployeeSite.DEF, "employee_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    DEF.subtitleField(NAME).listColumns(EMPLOYEE_NO, NAME, HOME_SITE_ID, POS_ROLE_ID, USER_ID, PIN_SET_AT, IS_ENABLED)
        .defaultSort(SortKey.asc(EMPLOYEE_NO));
  }

  private String employeeNo;
  private String name;
  private Long userId;
  private Long posRoleId;
  private Instant pinSetAt;
  private Long homeSiteId;
  private Long commissionPlanId;
  private Boolean isEnabled;
}
