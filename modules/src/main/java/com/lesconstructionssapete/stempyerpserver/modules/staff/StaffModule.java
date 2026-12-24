package com.lesconstructionssapete.stempyerpserver.modules.staff;

import java.time.Clock;
import java.util.Objects;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.CreatePosRoleOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.FindEmployeesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.FindOwnEmployeeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.FindPinCandidateOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.ListSiteEmployeesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.FindPosRoleOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.LoadCommissionPlansOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.LoadPosGrantOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.SetEmployeePinOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.UpdatePosRoleOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.UpgradePinHashOperation;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.LoginThrottle;
import com.lesconstructionssapete.stempyerpserver.platform.security.PasswordHasher;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.setup.CompanySetupSteps;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupStep;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * Staff (docs/ARCHITECTURE.md §37):
 *
 * <pre>
 * /staff/employees                 a document whose lines are the other stores they may work at
 * POST {..}/{id}/pin  {pin}        set an employee's PIN                     staff.employee.pin
 * POST {..}/{id}/clear-pin         clear it                                  staff.employee.pin
 * /staff/pos-roles                 generic reads; hand-written POST, PATCH   staff.posRole.read / .manage
 * GET  {..}/{id}/permissions       what a POS role gives                     staff.posRole.read
 * GET  /staff/pos-permissions      every POS permission a POS role can name  staff.posRole.read
 * /staff/commission-plans          a document whose lines are its rates
 * </pre>
 *
 * Publishes StaffApi, which sales reads employees (its sales staff, §33.11)
 * and plans through, and the POS sign-in checks a PIN through (§37.2).
 *
 * <p>
 * Depends on users (the User relation), inventory (InventoryApi: a store is a
 * STORE site) and items (a rate's product or category); sales depends on it.
 */
public class StaffModule implements ERPModule {

  static final String EMPLOYEE = "staff.employee";
  public static final String EMPLOYEES_PATH = "/staff/employees";
  static final String POS_ROLE = "staff.posRole";
  public static final String POS_ROLES_PATH = "/staff/pos-roles";
  public static final String POS_PERMISSIONS_PATH = "/staff/pos-permissions";
  static final String COMMISSION_PLAN = "staff.commissionPlan";
  public static final String COMMISSION_PLANS_PATH = "/staff/commission-plans";
  static final String POS_ROLES_SETUP = "pos-roles";

  private final StaffRepository repository = new StaffRepository();
  private final PosRoleRepository posRoles = new PosRoleRepository();
  private final PasswordHasher hasher;
  private final LoginThrottle pinThrottle;
  private final Clock clock;
  private PosRoleService posRoleService;
  private EmployeePinService pinService;

  /**
   * @param hasher      hashes PINs as passwords are
   * @param pinThrottle limits PIN checks per company and staff ID
   */
  public StaffModule(PasswordHasher hasher, LoginThrottle pinThrottle, Clock clock) {
    this.hasher = Objects.requireNonNull(hasher, "hasher");
    this.pinThrottle = Objects.requireNonNull(pinThrottle, "pinThrottle");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  @Override
  public String name() {
    return "staff";
  }

  @Override
  public void registerPermissions(PermissionRegistry permissions) {
    permissions.declareEntity(EMPLOYEE, "employees (sales staff, and who works at which store)")
        .declare(EmployeePinService.PIN, "Set and clear an employee's PIN, which signs them in to the POS")
        .declare(PosRoleService.READ, "View POS roles and the POS permissions they give")
        .declare(PosRoleService.MANAGE, "Create and change POS roles and the POS permissions they give");
    permissions.declareEntity(COMMISSION_PLAN, "commission plans and their rates");
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    entityRegistry.registerAll(Employee.class, EmployeeSite.class, PosRole.class, CommissionPlan.class,
        CommissionPlanRate.class);
  }

  @Override
  public void registerServices(ServiceRegistry serviceRegistry) {
    UnitOfWorkFactory uowFactory = serviceRegistry.get(UnitOfWorkFactory.class);
    PermissionChecker checker = serviceRegistry.get(PermissionChecker.class);
    PermissionRegistry permissions = serviceRegistry.get(PermissionRegistry.class);
    AuditLog audit = serviceRegistry.get(AuditLog.class);
    posRoleService = new PosRoleService(uowFactory, checker, permissions, clock, new FindPosRoleOperation(posRoles),
        new CreatePosRoleOperation(posRoles, audit), new UpdatePosRoleOperation(posRoles, audit));
    pinService = new EmployeePinService(uowFactory, checker, hasher, clock,
        new SetEmployeePinOperation(repository, audit));
    serviceRegistry.register(StaffApi.class, new StaffApiService(new FindEmployeesOperation(repository),
        new FindOwnEmployeeOperation(repository), new LoadCommissionPlansOperation(repository),
        new FindPinCandidateOperation(repository), new UpgradePinHashOperation(repository),
        new LoadPosGrantOperation(repository), permissions, hasher, pinThrottle, audit,
        new ListSiteEmployeesOperation(repository)));
  }

  /** A profile's pos-roles.json: POS roles with their POS permissions, by code. */
  @Override
  public void registerSetupSteps(CompanySetupSteps steps, ServiceRegistry serviceRegistry) {
    steps.register(SetupStep.of(POS_ROLES_SETUP, posRoleService::existingForSetup, posRoleService::createForSetup));
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    DocumentEndpoints documents = serviceRegistry.get(DocumentEndpoints.class);
    EntityEndpoints entities = serviceRegistry.get(EntityEndpoints.class);

    // ---- employees ----
    Document employees = Document.of(Employee.DEF).collection(Employee.STORES_REL)
        .rules(new EmployeeRules(serviceRegistry.get(InventoryApi.class)));
    documents.register(routes, EMPLOYEES_PATH, employees, EMPLOYEE);
    entities.layout(Employee.DEF, RecordLayout.of(Employee.DEF)
        .section("general", 2, Employee.EMPLOYEE_NO, Employee.NAME, Employee.USER_ID, Employee.HOME_SITE_ID,
            Employee.COMMISSION_PLAN_ID)
        .section("pos", 2, Employee.POS_ROLE_ID, Employee.PIN_SET_AT)
        .collection(Employee.STORES_REL, c -> c.columns(EmployeeSite.SITE_ID).editable()));
    entities.action(Employee.DEF, StaffController.SET_PIN);
    entities.action(Employee.DEF, StaffController.CLEAR_PIN);

    // ---- POS roles ----
    entities.register(routes, POS_ROLES_PATH, PosRole.DEF, POS_ROLE, EntityEndpoints.Action.READ);
    entities.writes(routes, POS_ROLES_PATH, PosRole.DEF, PosRoleService.MANAGE, posRoleService::create,
        posRoleService::update);
    entities.layout(PosRole.DEF, RecordLayout.of(PosRole.DEF)
        .section("general", 2, PosRole.CODE, PosRole.NAME, PosRole.ALL_PERMISSIONS, PosRole.IS_ENABLED)
        .section("limits", 2, PosRole.MAX_LINE_DISCOUNT_PERCENT, PosRole.MAX_DOCUMENT_DISCOUNT_PERCENT,
            PosRole.MAY_OVERRIDE_PRICE, PosRole.MAX_PRICE_OVERRIDE_PERCENT, PosRole.MAY_SELL_BELOW_COST)
        // the client's: GET / PATCH {permissions} on the POS role (GET /staff/pos-roles/{id}/permissions)
        .customTab("permissions", "permission", "description"));
    new StaffController(pinService, posRoleService, documents, employees).register(routes);

    // ---- commission plans ----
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
