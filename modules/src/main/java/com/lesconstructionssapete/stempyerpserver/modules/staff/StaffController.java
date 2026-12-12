package com.lesconstructionssapete.stempyerpserver.modules.staff;

import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.web.ActionParam;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonBodies;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceAction;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * The staff module's hand-written HTTP (docs/API_GUIDE.md §13f,
 * docs/ARCHITECTURE.md §37.2); the generic document and entity routes are
 * StaffModule's:
 *
 * <pre>
 * POST /staff/employees/{id}/pin  {pin}    set an employee's PIN  -&gt; the employee   staff.employee.pin
 * POST /staff/employees/{id}/clear-pin     clear it               -&gt; the employee   staff.employee.pin
 * GET  /staff/pos-roles/{id}/permissions   what a POS role gives                     staff.posRole.read
 * GET  /staff/pos-permissions              every POS permission a POS role can name  staff.posRole.read
 * </pre>
 */
public class StaffController {

  static final ResourceAction SET_PIN = ResourceAction.onRecord("setPin").post("/pin")
      .permission(EmployeePinService.PIN)
      .param(ActionParam.string("pin").required().secret().maxLength(8));
  static final ResourceAction CLEAR_PIN = ResourceAction.onRecord("clearPin").post("/clear-pin")
      .permission(EmployeePinService.PIN).confirm()
      .when(row -> row.get(Employee.PIN_SET_AT.name()) != null);

  private final EmployeePinService pins;
  private final PosRoleService posRoles;
  private final DocumentEndpoints documents;
  private final Document employees;

  public StaffController(EmployeePinService pins, PosRoleService posRoles, DocumentEndpoints documents,
      Document employees) {
    this.pins = pins;
    this.posRoles = posRoles;
    this.documents = documents;
    this.employees = employees;
  }

  public void register(Routes routes) {
    String employee = StaffModule.EMPLOYEES_PATH + "/{id}";
    routes.post(employee + SET_PIN.suffix(), ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = RequestParams.id(ctx, "Employee");
      pins.setPin(rc, id, JsonBodies.read(ctx, JsonNode.class));
      ctx.header("Cache-Control", "no-store"); // the request held a PIN
      ctx.json(documents.read(rc, employees, id));
    });
    routes.post(employee + CLEAR_PIN.suffix(), ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = RequestParams.id(ctx, "Employee");
      pins.clearPin(rc, id);
      ctx.json(documents.read(rc, employees, id));
    });

    routes.get(StaffModule.POS_PERMISSIONS_PATH, ctx -> ctx.json(Map.of("data",
        posRoles.declaredPermissions(RequestContexts.require(ctx)))));
    routes.get(StaffModule.POS_ROLES_PATH + "/{id}/permissions", ctx -> ctx.json(posRoles.rolePermissions(
        RequestContexts.require(ctx), RequestParams.id(ctx, "POS role"))));
  }
}
