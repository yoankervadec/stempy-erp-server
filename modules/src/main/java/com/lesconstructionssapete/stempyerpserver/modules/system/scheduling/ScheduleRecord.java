package com.lesconstructionssapete.stempyerpserver.modules.system.scheduling;

import java.time.Instant;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.MisfirePolicy;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.RunStatus;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.schedule.ScheduleType;

/**
 * A scheduled_jobs row, as both schedule resources read it: Schedule (a
 * company's) and SystemSchedule (install-wide, company_id NULL). Their
 * fields are declared once, by ScheduleColumns.
 */
public abstract class ScheduleRecord extends StandardEntity {

  String name;
  String description;
  String jobKey;
  ScheduleType scheduleType;
  String cronExpression;
  String interval;
  String timeZone;
  JsonNode parameters;
  Boolean isEnabled;
  Instant startAt;
  Instant endAt;
  MisfirePolicy misfirePolicy;
  Long misfireThresholdSeconds;
  Long timeoutSeconds;
  Long maxRetries;
  Long retryBackoffSeconds;
  Instant nextRunAt;
  Instant lastRunAt;
  RunStatus lastStatus;
  Long retryAttempt;
  String runningOn;
  Instant runningUntil;
}
