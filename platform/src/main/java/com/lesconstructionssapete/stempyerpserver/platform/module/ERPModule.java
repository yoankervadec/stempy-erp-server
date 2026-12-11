package com.lesconstructionssapete.stempyerpserver.platform.module;

import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.events.EventBus;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentTypes;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.Scheduler;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.setup.CompanySetupSteps;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * A business module. ModuleHost calls every module through each phase, in order:
 * permissions, entities, document types, services, setup steps, event handlers, jobs (registered in every
 * mode, run only in server mode), routes. Override only the phases the module takes part in; the others do
 * nothing.
 */
public interface ERPModule {

  String name();

  /**
   * Whether the module's routes also serve requests in the SYSTEM company
   * (docs/ARCHITECTURE.md §16.7): users and access, the install-wide schedules. A
   * request there reaches only these modules' routes, and holds only the
   * permissions they and the platform declare. The others keep a company's
   * books, which the SYSTEM company never has.
   */
  default boolean servesSystemCompany() {
    return false;
  }

  /**
   * Declares every permission the module checks, field permissions included.
   * Runs first, so entity field permissions can be validated against it.
   */
  default void registerPermissions(PermissionRegistry permissions) {
  }

  void registerEntities(EntityRegistry entityRegistry);

  /**
   * Declares the kinds of document the module numbers (docs/ARCHITECTURE.md
   * §21.4). Runs before services, with no database.
   */
  default void registerDocumentTypes(DocumentTypes documentTypes) {
  }

  default void registerServices(ServiceRegistry serviceRegistry) {
  }

  /**
   * Declares how a setup profile writes each resource the module owns
   * (docs/ARCHITECTURE.md §34): one SetupStep per file name a profile may hold.
   * Runs after every module's services, in module order, which is the order
   * the steps run in.
   */
  default void registerSetupSteps(CompanySetupSteps steps, ServiceRegistry serviceRegistry) {
  }

  default void registerEventHandlers(EventBus eventBus, ServiceRegistry serviceRegistry) {
  }

  default void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
  }

  default void registerJobs(Scheduler scheduler, ServiceRegistry serviceRegistry) {
  }

}
