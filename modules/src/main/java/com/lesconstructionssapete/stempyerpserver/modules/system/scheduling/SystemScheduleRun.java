package com.lesconstructionssapete.stempyerpserver.modules.system.scheduling;

import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;

/**
 * A run of an install-wide schedule: the scheduled_job_runs rows whose
 * company_id is NULL (onlyWhereNull), read only, with scheduler.system.read.
 */
public final class SystemScheduleRun extends RunRecord {

  public static final EntityDefinition<SystemScheduleRun> DEF = EntityDefinition.of("systemScheduleRun",
      "scheduled_job_runs", SystemScheduleRun::new).globalTable().onlyWhereNull("company_id");

  public static final RunColumns<SystemScheduleRun> FIELDS = new RunColumns<>(DEF, () -> SystemSchedule.DEF);

  public static final Relation<SystemScheduleRun, SystemSchedule> SCHEDULE_REL = DEF.manyToOne("schedule",
      () -> SystemSchedule.DEF, "schedule_id");
}
