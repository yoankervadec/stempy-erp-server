package com.lesconstructionssapete.stempyerpserver.modules.system.scheduling;

import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.platform.scheduler.DefaultSchedule;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.MisfirePolicy;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.schedule.ScheduleType;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;
import com.lesconstructionssapete.stempyerpserver.platform.write.FieldChanges;

/**
 * The columns of a schedule a user may set. {@code parameters} is JSON text
 * (an object) or null.
 */
public record ScheduleFields(
    String name,
    String description,
    String jobKey,
    ScheduleType scheduleType,
    String cronExpression,
    String interval,
    String timeZone,
    String parameters,
    boolean enabled,
    Instant startAt,
    Instant endAt,
    MisfirePolicy misfirePolicy,
    int misfireThresholdSeconds,
    Integer timeoutSeconds,
    int maxRetries,
    int retryBackoffSeconds) {

  public static final String DEFAULT_TIME_ZONE = "America/Toronto";

  /**
   * The changes between two versions, for the audit log, by API field name
   * ({@code isEnabled}, as clients send it, not the component's
   * {@code enabled}).
   *
   * @param before null for a creation
   */
  public static Map<String, FieldChange> changes(ScheduleFields before, ScheduleFields after) {
    Map<String, FieldChange> out = new LinkedHashMap<>();
    FieldChanges.records(before, after).forEach((field, change) ->
        out.put(field.equals("enabled") ? "isEnabled" : field, change));
    return out;
  }

  /**
   * The audit log's entity of a schedule: its resource's name, "schedule"
   * for a company's, "systemSchedule" for an install-wide one (so the generic
   * history of each resource finds it).
   */
  public static String auditEntity(long companyId) {
    return companyId == SystemActor.COMPANY_ID ? SystemSchedule.DEF.name() : Schedule.DEF.name();
  }

  /** These fields with a job type's default timing: its type, expression and time zone. */
  ScheduleFields withTiming(DefaultSchedule d) {
    boolean cron = d.type() == ScheduleType.CRON;
    return new ScheduleFields(name, description, jobKey, d.type(), cron ? d.expression() : null,
        cron ? null : d.expression(), d.timeZone(), parameters, enabled, startAt, endAt, misfirePolicy,
        misfireThresholdSeconds, timeoutSeconds, maxRetries, retryBackoffSeconds);
  }

  /** What a new schedule starts from before the request body is applied. */
  static ScheduleFields defaults() {
    return new ScheduleFields(null, null, null, null, null, null, DEFAULT_TIME_ZONE, null, true, null, null,
        DefaultSchedule.MISFIRE_POLICY, DefaultSchedule.MISFIRE_THRESHOLD_SECONDS, null, DefaultSchedule.MAX_RETRIES,
        DefaultSchedule.RETRY_BACKOFF_SECONDS);
  }
}
