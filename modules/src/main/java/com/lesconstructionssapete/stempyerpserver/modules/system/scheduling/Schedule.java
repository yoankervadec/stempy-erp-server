package com.lesconstructionssapete.stempyerpserver.modules.system.scheduling;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;

/**
 * A company's schedule (scheduled_jobs with the caller's company_id,
 * docs/ARCHITECTURE.md §17.5), for the generic reads: list, record, new
 * record and history. Written by SchedulingService (ScheduleForm's rules, the
 * job type's), which is also its RecordRules. Install-wide schedules are
 * SystemSchedule, over the same table.
 */
public final class Schedule extends ScheduleRecord {

  /** The entity name: generic routes and the audit log both use it. */
  public static final EntityDefinition<Schedule> DEF = Entities.define("schedule", "scheduled_jobs", Schedule::new);

  public static final ScheduleColumns<Schedule> FIELDS = new ScheduleColumns<>(DEF);

  /** Its runs, newest first (its page's table). */
  public static final Relation<Schedule, ScheduleRun> RUNS_REL = DEF.oneToMany("runs", () -> ScheduleRun.DEF,
      "schedule_id");
}
