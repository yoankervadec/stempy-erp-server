package com.lesconstructionssapete.stempyerpserver.modules.system.scheduling;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;

/**
 * An install-wide schedule: the scheduled_jobs rows whose company_id is NULL
 * (onlyWhereNull), which run outside any company (housekeeping, and the job
 * types' default schedules). Read with scheduler.system.read, written and run
 * with scheduler.system.manage. Same fields as Schedule (ScheduleColumns);
 * audited as "systemSchedule".
 */
public final class SystemSchedule extends ScheduleRecord {

  public static final EntityDefinition<SystemSchedule> DEF = Entities.defineGlobal("systemSchedule",
      "scheduled_jobs", SystemSchedule::new).onlyWhereNull("company_id");

  public static final ScheduleColumns<SystemSchedule> FIELDS = new ScheduleColumns<>(DEF);

  public static final Relation<SystemSchedule, SystemScheduleRun> RUNS_REL = DEF.oneToMany("runs",
      () -> SystemScheduleRun.DEF, "schedule_id");
}
