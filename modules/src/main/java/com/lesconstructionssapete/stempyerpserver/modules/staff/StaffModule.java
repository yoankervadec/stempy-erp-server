package com.lesconstructionssapete.stempyerpserver.modules.staff;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.FindEmployeesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.FindOwnEmployeeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.LoadCommissionPlansOperation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * Staff (docs/ARCHITECTURE.md §37): employees at /staff/employees, a document
 * whose lines are the other stores they may work at, and commission plans at
 * /staff/commission-plans, whose lines are their rates. Publishes StaffApi,
 * which sales reads employees (its sales staff, §33.11) and plans through.
 *
 * <p>
 * Depends on users (the User relation), inventory (InventoryApi: a store is a
 * STORE site) and items (a rate's product or category); sales depends on it.
 */
public class StaffModule implements ERPModule {

  static final String EMPLOYEE = "staff.employee";
  public static final String EMPLOYEES_PATH = "/staff/employees";
  static final String COMMISSION_PLAN = "staff.commissionPlan";
  public static final String COMMISSION_PLANS_PATH = "/staff/commission-plans";

  private final StaffRepository repository = new StaffRepository();

  @Override
  public String name() {
    return "staff";
  }

  @Override
  public void registerPermissions(PermissionRegistry permissions) {
    permissions.declareEntity(EMPLOYEE, "employees (sales staff, and who works at which store)");
    permissions.declareEntity(COMMISSION_PLAN, "commission plans and their rates");
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    entityRegistry.registerAll(Employee.class, EmployeeSite.class, CommissionPlan.class, CommissionPlanRate.class);
  }

  @Override
  public void registerServices(ServiceRegistry serviceRegistry) {
    serviceRegistry.register(StaffApi.class, new StaffApiService(new FindEmployeesOperation(repository),
        new FindOwnEmployeeOperation(repository), new LoadCommissionPlansOperation(repository)));
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    DocumentEndpoints documents = serviceRegistry.get(DocumentEndpoints.class);
    EntityEndpoints entities = serviceRegistry.get(EntityEndpoints.class);

    documents.register(routes, EMPLOYEES_PATH, Document.of(Employee.DEF).collection(Employee.STORES_REL)
        .rules(new EmployeeRules(serviceRegistry.get(InventoryApi.class))), EMPLOYEE);
    entities.layout(Employee.DEF, RecordLayout.of(Employee.DEF)
        .section("general", 2, Employee.EMPLOYEE_NO, Employee.NAME, Employee.USER_ID, Employee.HOME_SITE_ID,
            Employee.COMMISSION_PLAN_ID)
        .collection(Employee.STORES_REL, c -> c.columns(EmployeeSite.SITE_ID).editable()));

    documents.register(routes, COMMISSION_PLANS_PATH, Document.of(CommissionPlan.DEF)
        .collection(CommissionPlan.RATES_REL).rules(new CommissionPlanRules()), COMMISSION_PLAN);
    entities.layout(CommissionPlan.DEF, RecordLayout.of(CommissionPlan.DEF)
        .section("general", 2, CommissionPlan.CODE, CommissionPlan.NAME, CommissionPlan.BASIS,
            CommissionPlan.EARNED_ON, CommissionPlan.DEFAULT_RATE_PERCENT)
        .collection(CommissionPlan.RATES_REL, c -> c
            .columns(CommissionPlanRate.PRODUCT_CATEGORY_ID, CommissionPlanRate.PRODUCT_ID,
                CommissionPlanRate.RATE_PERCENT).editable()));
  }
}
