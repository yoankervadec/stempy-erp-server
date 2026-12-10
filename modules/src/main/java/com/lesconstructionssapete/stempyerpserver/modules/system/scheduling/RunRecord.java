package com.lesconstructionssapete.stempyerpserver.modules.system.scheduling;

import java.time.Instant;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.RunStatus;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.TriggerType;

/**
 * A scheduled_job_runs row, as the run resource (ScheduleRun) reads it;
 * its fields are declared by RunColumns.
 */
public abstract class RunRecord {

  Long id;
  Long companyId;
  Long scheduleId;
  String jobKey;
  TriggerType trigger;
  Long requestedBy;
  JsonNode parametersOverride;
  RunStatus status;
  Long attempt;
  Instant scheduledFor;
  Instant createdAt;
  Instant startedAt;
  Instant finishedAt;
  Long durationMs;
  String instanceId;
  String resultSummary;
  String errorMessage;
  String errorDetail;
}
