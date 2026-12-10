package com.lesconstructionssapete.stempyerpserver.modules.system.scheduling;

import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;

/**
 * A run of a schedule (scheduled_job_runs with the request's company_id;
 * install-wide runs in the SYSTEM company), read only: listed on its schedule's page and on its own with
 * the generic QUERY; GET one to follow a run started with runNow.
 */
public final class ScheduleRun extends RunRecord {

  public static final EntityDefinition<ScheduleRun> DEF = EntityDefinition.of("scheduleRun", "scheduled_job_runs",
      ScheduleRun::new);

  public static final RunColumns<ScheduleRun> FIELDS = new RunColumns<>(DEF, () -> Schedule.DEF);
  public static final Field<ScheduleRun, Long> COMPANY_ID = DEF.companyId(r -> r.companyId,
      (r, v) -> r.companyId = v);

  public static final Relation<ScheduleRun, Schedule> SCHEDULE_REL = DEF.manyToOne("schedule", () -> Schedule.DEF,
      "schedule_id");
}
