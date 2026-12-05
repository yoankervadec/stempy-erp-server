package com.lesconstructionssapete.stempyerpserver.modules.system.scheduling.dto;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.system.scheduling.ScheduleScope;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.MisfirePolicy;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.schedule.ScheduleType;
import com.lesconstructionssapete.stempyerpserver.platform.web.RowMeta;

/**
 * A schedule as the API returns it.
 *
 * @param jobRegistered false: no job type with this key on this server (an
 *                      older or newer version may have it); it won't run here
 * @param lastFailed    whether the last run ended badly (RunStatus.isFailure)
 * @param runningOn     the instance running it right now, or null
 * @param meta          "_meta": what the caller may do with it: can {update,
 *                      delete, run, history}; locked: none
 */
public record ScheduleView(
    long id,
    int version,
    ScheduleScope scope,
    String jobKey,
    boolean jobRegistered,
    String name,
    String description,
    ScheduleType scheduleType,
    String cronExpression,
    String interval,
    String timeZone,
    JsonNode parameters,
    boolean isEnabled,
    Instant startAt,
    Instant endAt,
    MisfirePolicy misfirePolicy,
    int misfireThresholdSeconds,
    Integer timeoutSeconds,
    int maxRetries,
    int retryBackoffSeconds,
    Instant nextRunAt,
    Instant lastRunAt,
    String lastStatus,
    boolean lastFailed,
    int retryAttempt,
    String runningOn,
    Instant createdAt,
    Long createdBy,
    Instant updatedAt,
    Long updatedBy,
    @JsonProperty("_meta") RowMeta meta) {
}
