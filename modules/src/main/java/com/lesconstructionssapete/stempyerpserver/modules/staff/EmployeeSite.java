package com.lesconstructionssapete.stempyerpserver.modules.staff;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.Site;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A line of an employee (employee_sites, docs/ARCHITECTURE.md §37): another
 * store they may work at, besides their home store. A STORE site, each once,
 * never the home store (EmployeeRules).
 */
public final class EmployeeSite extends StandardEntity {

  public static final EntityDefinition<EmployeeSite> DEF = Entities.define("employeeSite", "employee_sites",
      EmployeeSite::new);

  public static final Field<EmployeeSite, Long> EMPLOYEE_ID = DEF.integer("employeeId", "employee_id",
      s -> s.employeeId, (s, v) -> s.employeeId = v).required().immutable();
  public static final Field<EmployeeSite, Long> SITE_ID = DEF.integer("siteId", "site_id", s -> s.siteId,
      (s, v) -> s.siteId = v).required();
  public static final Field<EmployeeSite, Boolean> IS_ENABLED = DEF.enabled(s -> s.isEnabled,
      (s, v) -> s.isEnabled = v);

  public static final Relation<EmployeeSite, Employee> EMPLOYEE_REL = DEF.manyToOne("employee", () -> Employee.DEF,
      "employee_id");
  public static final Relation<EmployeeSite, Site> SITE_REL = DEF.manyToOne("site", () -> Site.DEF, "site_id");

  static {
    DEF.listColumns(SITE_ID, IS_ENABLED);
  }

  private Long employeeId;
  private Long siteId;
  private Boolean isEnabled;
}
