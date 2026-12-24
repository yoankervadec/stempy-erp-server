package com.lesconstructionssapete.stempyerpserver.modules.devices;

import java.time.Clock;

import com.lesconstructionssapete.stempyerpserver.modules.devices.operations.FindStoreAccountOperation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.operations.FindWorkstationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.operations.FindWorkstationByKeyOperation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.operations.ListStoreAccountSitesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.operations.PairWorkstationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.operations.UnpairWorkstationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.WorkstationKeys;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * The company's computers (docs/ARCHITECTURE.md §36): workstations, their
 * peripherals, their store and their pairing; and store accounts
 * (/devices/store-accounts, §36.6), the user accounts that belong to one
 * store. Publishes DevicesApi, which the POS sign-in uses to require a paired,
 * enabled workstation of the account's store, and WorkstationKeys, for the
 * AuthFilter.
 *
 * <p>
 * After inventory among the modules (a workstation's and a store account's
 * site is a store, InventoryApi.sites); uses users (UsersApi.isActiveMember,
 * and endPosSessionsAt when a workstation's key changes).
 */
public class DevicesModule implements ERPModule {

  static final String STORE_ACCOUNT = "devices.storeAccount";
  public static final String STORE_ACCOUNTS_PATH = "/devices/store-accounts";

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
        .declare(WorkstationService.PAIR, "Pair a computer to a workstation, or unpair it")
        .declareEntity(STORE_ACCOUNT, "store accounts (the user accounts that belong to one store)");
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    entityRegistry.registerAll(Workstation.class, StoreAccount.class);
  }

  @Override
  public void registerServices(ServiceRegistry serviceRegistry) {
    var repository = new WorkstationRepository();
    var storeAccounts = new StoreAccountRepository();
    AuditLog audit = serviceRegistry.get(AuditLog.class);
    service = new WorkstationService(serviceRegistry.get(UnitOfWorkFactory.class),
        serviceRegistry.get(PermissionChecker.class), clock, new PairWorkstationOperation(repository, audit),
        new UnpairWorkstationOperation(repository, audit), new FindWorkstationByKeyOperation(repository),
        new FindStoreAccountOperation(storeAccounts), new FindWorkstationOperation(repository),
        serviceRegistry.get(InventoryApi.class), serviceRegistry.get(UsersApi.class),
        serviceRegistry.get(Messages.class));
    serviceRegistry.register(DevicesApi.class, service);
    serviceRegistry.register(WorkstationKeys.class, service);
    var sites = new ListStoreAccountSitesOperation(storeAccounts);
    serviceRegistry.get(UsersApi.class).storeAccounts((uow, userId) ->
        sites.execute(uow, new ListStoreAccountSitesOperation.Input(userId)));
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    EntityEndpoints entities = serviceRegistry.get(EntityEndpoints.class);
    new WorkstationController(service, entities).register(routes);

    entities.register(routes, STORE_ACCOUNTS_PATH, StoreAccount.DEF, STORE_ACCOUNT);
    entities.rules(StoreAccount.DEF, new StoreAccountRules(serviceRegistry.get(UsersApi.class),
        serviceRegistry.get(InventoryApi.class)));
    entities.layout(StoreAccount.DEF, RecordLayout.of(StoreAccount.DEF)
        .section("general", 2, StoreAccount.USER_ID, StoreAccount.SITE_ID, StoreAccount.IS_ENABLED));
  }
}
