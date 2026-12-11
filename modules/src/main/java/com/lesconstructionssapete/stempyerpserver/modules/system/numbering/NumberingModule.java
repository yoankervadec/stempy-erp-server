package com.lesconstructionssapete.stempyerpserver.modules.system.numbering;

import java.time.Clock;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.operations.CheckSeriesCodeTakenOperation;
import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.operations.CreateSeriesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.operations.DeleteSeriesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.operations.FindSeriesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.operations.ListCountersOperation;
import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.operations.SetNextNumberOperation;
import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.operations.UpdateSeriesOperation;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentType;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentTypes;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.setup.CompanySetupSteps;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupStep;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * Administration of document numbering (docs/ARCHITECTURE.md §21.7): number
 * series and their counters, under /numbering, as the resources numberSeries
 * and numberSeriesCounter (generic lists and record page). Numbers themselves are handed
 * out by platform.numbering (DocumentNumbers); this module only edits its
 * tables and checks who may.
 *
 * Permissions: numbering.series.read, numbering.series.manage, for the
 * caller's company.
 */
public class NumberingModule implements ERPModule {

  public static final String NUMBER_SERIES_SETUP = "number-series";

  private final Clock clock;
  private NumberingService service; // built in registerServices, used by registerRoutes

  public NumberingModule(Clock clock) {
    this.clock = Timestamps.wholeSeconds(clock);
  }

  @Override
  public String name() {
    return "system.numbering";
  }

  @Override
  public void registerPermissions(PermissionRegistry permissions) {
    permissions
        .declare(NumberingService.READ, "See the company's number series, their counters and the document types")
        .declare(NumberingService.MANAGE,
            "Create and change the company's number series, and move their counters up");
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    // read generically; written by NumberingService (rules on patterns, defaults and counters)
    entityRegistry.registerAll(NumberSeries.class, NumberSeriesCounter.class);
  }

  @Override
  public void registerServices(ServiceRegistry serviceRegistry) {
    var repository = new NumberSeriesAdminRepository();
    var audit = serviceRegistry.get(AuditLog.class);
    service = new NumberingService(serviceRegistry.get(UnitOfWorkFactory.class),
        serviceRegistry.get(DocumentTypes.class), serviceRegistry.get(PermissionChecker.class), clock,
        new FindSeriesOperation(repository),
        new CreateSeriesOperation(repository, audit), new UpdateSeriesOperation(repository, audit),
        new DeleteSeriesOperation(repository, audit), new ListCountersOperation(repository),
        new SetNextNumberOperation(repository, audit), new CheckSeriesCodeTakenOperation(repository));
  }

  /** Number series a setup profile defines (number-series.json); without one, a type's default comes on first use. */
  @Override
  public void registerSetupSteps(CompanySetupSteps steps, ServiceRegistry serviceRegistry) {
    steps.register(SetupStep.of(NUMBER_SERIES_SETUP, service::existingSeriesForSetup, service::createSeriesForSetup));
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    // document types were declared in phase 1b, so the field can list them all
    List<String> types = serviceRegistry.get(DocumentTypes.class).all().stream().map(DocumentType::key).sorted()
        .toList();
    if (!types.isEmpty()) {
      NumberSeries.DOCUMENT_TYPE.oneOf(types);
    }
    new NumberingController(service, serviceRegistry.get(EntityEndpoints.class)).register(routes);
  }
}
