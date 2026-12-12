package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.time.Clock;
import java.util.Objects;

import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.EmployeeAccess;
import com.lesconstructionssapete.stempyerpserver.platform.security.LoginThrottle;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * The POS (docs/ARCHITECTURE.md §33, §37.6). For now, its sign-in: an
 * employee's staff ID and PIN open a POS session on a store's workstation,
 * under the store account's session.
 *
 * Publishes EmployeeAccess, used by the platform's AuthFilter on each request
 * made with a POS session.
 *
 * Uses users (POS sessions), devices (the workstation, the store account),
 * inventory (the store) and staff (the PIN, POS permissions), so it comes
 * after them in AllModules.
 */
public class PosModule implements ERPModule {

  /** A till locks after this many failed sign-ins in the lockout window, whoever they were for. */
  public static final int TILL_MAX_FAILURES = 20;

  private final LoginThrottle tillThrottle;
  private final Clock clock;
  private PosService service; // built in registerServices, used by registerRoutes

  /**
   * @param tillThrottle failed sign-ins per workstation (TILL_MAX_FAILURES in
   *                     the login lockout window); each staff ID is also
   *                     throttled by StaffApi.checkPin
   */
  public PosModule(LoginThrottle tillThrottle, Clock clock) {
    this.tillThrottle = Objects.requireNonNull(tillThrottle, "tillThrottle");
    this.clock = Timestamps.wholeSeconds(clock);
  }

  @Override
  public String name() {
    return "pos";
  }

  @Override
  public void registerPermissions(PermissionRegistry permissions) {
    permissions.declare(PosService.SIGN_IN, "Sell at the POS: sign in to a till with a staff ID and PIN");
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    // none yet
  }

  @Override
  public void registerServices(ServiceRegistry serviceRegistry) {
    service = new PosService(serviceRegistry.get(UnitOfWorkFactory.class), serviceRegistry.get(UsersApi.class),
        serviceRegistry.get(DevicesApi.class), serviceRegistry.get(InventoryApi.class),
        serviceRegistry.get(StaffApi.class), tillThrottle, clock);
    serviceRegistry.register(EmployeeAccess.class, service);
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    new PosController(service).register(routes);
  }
}
