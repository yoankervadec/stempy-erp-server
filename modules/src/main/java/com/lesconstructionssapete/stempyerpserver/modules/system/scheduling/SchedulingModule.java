package com.lesconstructionssapete.stempyerpserver.modules.system.scheduling;

import java.time.Clock;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.system.scheduling.operations.CreateScheduleOperation;
import com.lesconstructionssapete.stempyerpserver.modules.system.scheduling.operations.DeleteScheduleOperation;
import com.lesconstructionssapete.stempyerpserver.modules.system.scheduling.operations.FindScheduleOperation;
import com.lesconstructionssapete.stempyerpserver.modules.system.scheduling.operations.QueueManualRunOperation;
import com.lesconstructionssapete.stempyerpserver.modules.system.scheduling.operations.UpdateScheduleOperation;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.Scheduler;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * Administration of the scheduler (docs/ARCHITECTURE.md §17.5): schedules
 * (scheduled_jobs) and their runs (scheduled_job_runs) under /scheduler, as
 * the resources schedule and scheduleRun (the request company's; in the
 * SYSTEM company, the install-wide ones): generic lists and record pages, writes and runNow through
 * SchedulingService. The scheduler itself is platform code
 * (platform.scheduler); this module only edits its tables and checks who may.
 *
 * Permissions: scheduler.schedule.read, .manage, .run, held in the request's
 * company (in SYSTEM for the install-wide schedules).
 */
public class SchedulingModule implements ERPModule {

  private final Clock clock;
  private SchedulingService service; // built in registerServices, used by registerRoutes

  public SchedulingModule(Clock clock) {
    this.clock = Timestamps.wholeSeconds(clock);
  }

  @Override
  public String name() {
    return "system.scheduling";
  }

  /** In the SYSTEM company its schedules are the install-wide ones. */
  @Override
  public boolean servesSystemCompany() {
    return true;
  }

  @Override
  public void registerPermissions(PermissionRegistry permissions) {
    permissions
        .declare(SchedulingService.READ, "See the company's schedules, their run history and the job types")
        .declare(SchedulingService.MANAGE, "Create, change and delete the company's schedules, see run stack traces")
        .declare(SchedulingService.RUN, "Run the company's schedules now (the run acts as you)");
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    // read generically, the request company's rows; written by SchedulingService
    entityRegistry.registerAll(Schedule.class, ScheduleRun.class);
  }

  @Override
  public void registerServices(ServiceRegistry serviceRegistry) {
    var repository = new ScheduleAdminRepository();
    var audit = serviceRegistry.get(AuditLog.class);
    service = new SchedulingService(serviceRegistry.get(UnitOfWorkFactory.class),
        serviceRegistry.get(Scheduler.class), serviceRegistry.get(PermissionChecker.class), clock,
        new FindScheduleOperation(repository), new CreateScheduleOperation(repository, audit),
        new UpdateScheduleOperation(repository, audit), new DeleteScheduleOperation(repository, audit),
        new QueueManualRunOperation(repository));
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    // jobs were registered in the phase before, so jobKey can list them all
    oneOf(Schedule.FIELDS.jobKey, service.jobKeys());
    new SchedulingController(service, serviceRegistry.get(EntityEndpoints.class)).register(routes);
  }

  /** No job at all: any key is accepted by the field, and refused by SchedulingService (UNKNOWN_JOB). */
  private static void oneOf(Field<?, String> jobKey,
      List<String> keys) {
    if (keys.isEmpty()) {
      jobKey.anyValue();
    } else {
      jobKey.oneOf(keys);
    }
  }
}
