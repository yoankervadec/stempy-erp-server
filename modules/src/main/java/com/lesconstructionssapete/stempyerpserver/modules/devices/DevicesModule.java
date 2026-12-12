package com.lesconstructionssapete.stempyerpserver.modules.devices;

import java.time.Clock;

import com.lesconstructionssapete.stempyerpserver.modules.devices.operations.FindWorkstationByKeyOperation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.operations.PairWorkstationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.operations.UnpairWorkstationOperation;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * The company's computers (docs/ARCHITECTURE.md §36): workstations, their
 * peripherals and their pairing. Publishes DevicesApi, which PIN sign-in and
 * the POS use to require a paired, enabled workstation.
 */
public class DevicesModule implements ERPModule {

  private final Clock clock;
  private WorkstationService service;

  public DevicesModule(Clock clock) {
    this.clock = Timestamps.wholeSeconds(clock);
  }

  @Override
  public String name() {
    return "devices";
  }

  @Override
  public void registerPermissions(PermissionRegistry permissions) {
    permissions
        .declareEntity(WorkstationService.PERMISSION, "workstations (the company's computers and their peripherals)")
        .declare(WorkstationService.PAIR, "Pair a computer to a workstation, or unpair it");
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    entityRegistry.registerAll(Workstation.class);
  }

  @Override
  public void registerServices(ServiceRegistry serviceRegistry) {
    var repository = new WorkstationRepository();
    AuditLog audit = serviceRegistry.get(AuditLog.class);
    service = new WorkstationService(serviceRegistry.get(UnitOfWorkFactory.class),
        serviceRegistry.get(PermissionChecker.class), clock, new PairWorkstationOperation(repository, audit),
        new UnpairWorkstationOperation(repository, audit), new FindWorkstationByKeyOperation(repository));
    serviceRegistry.register(DevicesApi.class, service);
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    new WorkstationController(service, serviceRegistry.get(EntityEndpoints.class)).register(routes);
  }
}
