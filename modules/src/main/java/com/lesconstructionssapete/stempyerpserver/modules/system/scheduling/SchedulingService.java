package com.lesconstructionssapete.stempyerpserver.modules.system.scheduling;

import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lesconstructionssapete.stempyerpserver.modules.system.scheduling.dto.JobTypeView;
import com.lesconstructionssapete.stempyerpserver.modules.system.scheduling.dto.PreviewView;
import com.lesconstructionssapete.stempyerpserver.modules.system.scheduling.operations.CreateScheduleOperation;
import com.lesconstructionssapete.stempyerpserver.modules.system.scheduling.operations.DeleteScheduleOperation;
import com.lesconstructionssapete.stempyerpserver.modules.system.scheduling.operations.FindScheduleOperation;
import com.lesconstructionssapete.stempyerpserver.modules.system.scheduling.operations.QueueManualRunOperation;
import com.lesconstructionssapete.stempyerpserver.modules.system.scheduling.operations.UpdateScheduleOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ForbiddenException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.JobType;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.Scheduler;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.schedule.ScheduleSpec;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The scheduling admin API's rules (orchestrator), docs/ARCHITECTURE.md §17.5.
 *
 * Schedules are two resources over scheduled_jobs, read through the generic
 * routes: schedule (the caller's company) and systemSchedule (install-wide,
 * company_id NULL). Each write here names its scope ({@code system}), from
 * the route it came through, never from the body.
 *
 * Who may do what:
 * <ul>
 * <li>company schedules: read with scheduler.schedule.read, change with
 * scheduler.schedule.manage, run with scheduler.schedule.run; another
 * company's schedule is 404;</li>
 * <li>system schedules: read with scheduler.system.read, change and run with
 * scheduler.system.manage; a company schedule's id on a system route (and the
 * reverse) is 404;</li>
 * <li>creating, changing, deleting or running a schedule of a job type that
 * names a permission also needs that permission: scheduled runs act as
 * SYSTEM with every permission, so this is what stops a user from scheduling
 * work they could not do themselves.</li>
 * </ul>
 *
 * As the schedules' RecordRules it says the same per record in _meta: no
 * update, delete or runNow without the job's permission; no runNow for a job
 * this server doesn't have.
 */
public class SchedulingService implements RecordRules {

  public static final String READ = "scheduler.schedule.read";
  public static final String MANAGE = "scheduler.schedule.manage";
  public static final String RUN = "scheduler.schedule.run";
  public static final String SYSTEM_READ = "scheduler.system.read";
  public static final String SYSTEM = "scheduler.system.manage";

  /** The schedules' record action (ResourceAction "runNow"). */
  public static final String RUN_NOW = "runNow";

  private static final ObjectMapper JSON = JsonMapperFactory.newObjectMapper();

  private final UnitOfWorkFactory uowFactory;
  private final Scheduler scheduler;
  private final PermissionChecker permissions;
  private final Clock clock;
  private final FindScheduleOperation findSchedule;
  private final CreateScheduleOperation createSchedule;
  private final UpdateScheduleOperation updateSchedule;
  private final DeleteScheduleOperation deleteSchedule;
  private final QueueManualRunOperation queueManualRun;

  public SchedulingService(UnitOfWorkFactory uowFactory, Scheduler scheduler, PermissionChecker permissions,
      Clock clock, FindScheduleOperation findSchedule, CreateScheduleOperation createSchedule,
      UpdateScheduleOperation updateSchedule, DeleteScheduleOperation deleteSchedule,
      QueueManualRunOperation queueManualRun) {
    this.uowFactory = uowFactory;
    this.scheduler = scheduler;
    this.permissions = permissions;
    this.clock = clock;
    this.findSchedule = findSchedule;
    this.createSchedule = createSchedule;
    this.updateSchedule = updateSchedule;
    this.deleteSchedule = deleteSchedule;
    this.queueManualRun = queueManualRun;
  }

  // ---- job types ----

  public List<JobTypeView> jobTypes(RequestContext rc) {
    requireAny(rc, READ, SYSTEM_READ);
    return scheduler.jobTypes().stream()
        .sorted(Comparator.comparing(JobType::key))
        .map(t -> new JobTypeView(t.key(), t.description(), t.scope(), t.permission(),
            t.timeout() == null ? null : t.timeout().toSeconds(), t.defaultSchedule()))
        .toList();
  }

  /** The keys of the job types a schedule of this scope may run, sorted: the jobKey field's values. */
  public List<String> jobKeys(boolean system) {
    return scheduler.jobTypes().stream()
        .filter(t -> system ? t.scope().allowsSystem() : t.scope().allowsCompany())
        .map(JobType::key).sorted().toList();
  }

  // ---- schedules ----

  /**
   * Creates a schedule (POST /scheduler/schedules or /system-schedules): its
   * id. A body without scheduleType, cronExpression and interval takes the
   * job type's default schedule (type, expression, time zone) when it has
   * one; scheduleType is required otherwise.
   */
  public long createSchedule(RequestContext rc, JsonNode body, boolean system) {
    long companyId = system ? SystemActor.COMPANY_ID : rc.companyId();
    permissions.require(rc, system ? SYSTEM : MANAGE);
    Instant now = clock.instant();
    ScheduleForm.Result form = ScheduleForm.apply(body, base(body), true, now);
    checkJob(rc, form.fields(), companyId);
    return uowFactory.execute(uow -> createSchedule.execute(uow,
        new CreateScheduleOperation.Input(companyId, form.fields(), rc.userId(), rc.requestId(), now)));
  }

  /** Changes a schedule (PATCH {path}/{id}, { version, field: value }). */
  public void updateSchedule(RequestContext rc, long id, JsonNode body, boolean system) {
    StoredSchedule current = visibleSchedule(rc, id, system);
    permissions.require(rc, system ? SYSTEM : MANAGE);
    requireJobPermission(rc, current.fields().jobKey()); // may they touch what is there now?
    Instant now = clock.instant();
    ScheduleForm.Result form = ScheduleForm.apply(body, current.fields(), false, now);
    checkJob(rc, form.fields(), current.companyId());
    uowFactory.run(uow -> updateSchedule.execute(uow,
        new UpdateScheduleOperation.Input(current, form.version(), form.fields(), rc.userId(), rc.requestId(),
            now)));
  }

  /** Soft delete if still at {@code version}; its queued runs end SKIPPED. */
  public void deleteSchedule(RequestContext rc, long id, Integer version, boolean system) {
    if (version == null) {
      throw ValidationFailedException.field("version", "REQUIRED", "send ?version= with the version you last read");
    }
    StoredSchedule current = visibleSchedule(rc, id, system);
    permissions.require(rc, system ? SYSTEM : MANAGE);
    requireJobPermission(rc, current.fields().jobKey());
    Instant now = clock.instant();
    uowFactory.run(uow -> deleteSchedule.execute(uow,
        new DeleteScheduleOperation.Input(current, version, rc.userId(), rc.requestId(), now)));
  }

  /** The next fire times of a saved schedule, from now (its page's preview tab). */
  public PreviewView previewSchedule(RequestContext rc, long id, int count, boolean system) {
    StoredSchedule s = visibleSchedule(rc, id, system);
    ScheduleFields f = s.fields();
    ScheduleSpec spec = ScheduleSpec.of(f.scheduleType(), f.cronExpression(), f.interval(), f.timeZone(),
        f.startAt() != null ? f.startAt() : s.createdAt());
    return preview(spec, f.timeZone(), f.startAt(), f.endAt(), count);
  }

  /** The next fire times of a schedule being edited, before it is saved. */
  public PreviewView previewDraft(RequestContext rc, JsonNode body) {
    requireAny(rc, MANAGE, SYSTEM);
    ScheduleForm.Preview p = ScheduleForm.preview(body, clock.instant());
    return preview(p.spec(), p.timeZone(), p.startAt(), p.endAt(), p.count());
  }

  // ---- runs ----

  /**
   * The runNow action: queues a manual run acting as the caller (with their
   * permissions in the company, checked again when it starts). The regular
   * schedule is not affected. Works on a disabled schedule too, to try a job
   * before enabling it. The run is then in the schedule's runs.
   *
   * @param body null, {} or {"parameters": {...}} to override the schedule's
   */
  public void runNow(RequestContext rc, long scheduleId, JsonNode body, boolean system) {
    StoredSchedule s = visibleSchedule(rc, scheduleId, system);
    permissions.require(rc, system ? SYSTEM : RUN);
    JobType type = registeredJob(s.fields().jobKey(), "jobKey");
    requireJobPermission(rc, type);

    String parameters = null;
    if (body != null && !body.isNull()) {
      if (!body.isObject()) {
        throw new ValidationFailedException("The request body must be a JSON object");
      }
      var v = Validation.check();
      body.fieldNames().forEachRemaining(f -> {
        if (!f.equals("parameters")) {
          v.add(f, "UNKNOWN_FIELD", "unknown field '" + f + "'");
        }
      });
      JsonNode p = body.get("parameters");
      if (p != null && !p.isNull() && !p.isObject()) {
        v.add("parameters", "INVALID_TYPE", "must be a JSON object or null");
      }
      v.throwIfInvalid();
      if (p != null && !p.isNull()) {
        type.parameters().validate(p);
        parameters = p.toString();
      }
    }
    Instant now = clock.instant();
    String finalParameters = parameters;
    uowFactory.execute(uow -> queueManualRun.execute(uow,
        new QueueManualRunOperation.Input(s, rc.userId(), finalParameters, now)));
  }

  // ---- what a schedule allows this caller (RecordRules) ----

  @Override
  public boolean canUpdate(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return jobPermitted(rc, row);
  }

  @Override
  public boolean canDelete(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return jobPermitted(rc, row);
  }

  @Override
  public boolean canAct(UnitOfWork uow, RequestContext rc, Map<String, Object> row, String action) {
    if (!RUN_NOW.equals(action)) {
      return true;
    }
    return jobKey(row).flatMap(scheduler::jobType).isPresent() && jobPermitted(rc, row);
  }

  /** The row's job names no permission, or the caller holds it; a job not on this server names none. */
  private boolean jobPermitted(RequestContext rc, Map<String, Object> row) {
    return jobKey(row).flatMap(scheduler::jobType)
        .map(t -> t.permission() == null || permissions.has(rc, t.permission())).orElse(true);
  }

  private static Optional<String> jobKey(Map<String, Object> row) {
    return row.get("jobKey") instanceof String key ? Optional.of(key) : Optional.empty();
  }

  // ---- rules ----

  /**
   * The schedule as a route of this scope may see it. System: needs
   * scheduler.system.read (403), and a company schedule's id is 404. Company:
   * another company's or a system schedule's id is 404 (their existence is
   * not revealed), the caller's own without scheduler.schedule.read is 403.
   */
  private StoredSchedule visibleSchedule(RequestContext rc, long id, boolean system) {
    if (system) {
      permissions.require(rc, SYSTEM_READ);
    }
    StoredSchedule s = uowFactory.executeReadOnly(uow -> findSchedule.execute(uow, id))
        .filter(found -> system ? found.isSystem() : rc.companyId() == found.companyId())
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "Schedule " + id + " not found"));
    if (!system) {
      permissions.require(rc, READ);
    }
    return s;
  }

  /**
   * The job must exist here, allow this scope, accept the parameters, and the
   * caller must hold its permission.
   */
  private void checkJob(RequestContext rc, ScheduleFields f, long companyId) {
    JobType type = registeredJob(f.jobKey(), "jobKey");
    if (!type.allows(companyId)) {
      throw ValidationFailedException.field("jobKey", "NOT_ALLOWED_FOR_JOB", "job " + type.key() + " can only be "
          + (type.scope() == JobType.Scope.SYSTEM ? "scheduled install-wide (a system schedule)"
              : "scheduled for a company"));
    }
    requireJobPermission(rc, type);
    type.parameters().validate(f.parameters() == null ? JSON.createObjectNode() : parse(f.parameters()));
  }

  /**
   * What a new schedule starts from: the defaults, with the job type's default
   * timing when the body names a job that has one and gives no timing itself.
   */
  private ScheduleFields base(JsonNode body) {
    ScheduleFields base = ScheduleFields.defaults();
    if (body == null || !body.isObject() || body.has("scheduleType") || body.has("cronExpression")
        || body.has("interval") || !(body.get("jobKey") instanceof JsonNode key) || !key.isTextual()) {
      return base;
    }
    return scheduler.jobType(key.textValue().strip()).map(JobType::defaultSchedule).map(base::withTiming)
        .orElse(base);
  }

  private JobType registeredJob(String key, String field) {
    return scheduler.jobType(key).orElseThrow(() -> ValidationFailedException.field(field, "UNKNOWN_JOB",
        "no job type '" + key + "' on this server (see GET /scheduler/job-types)", Validation.params("job", key)));
  }

  private void requireJobPermission(RequestContext rc, String jobKey) {
    scheduler.jobType(jobKey).ifPresent(type -> requireJobPermission(rc, type));
  }

  private void requireJobPermission(RequestContext rc, JobType type) {
    if (type.permission() != null) {
      permissions.require(rc, type.permission());
    }
  }

  private void requireAny(RequestContext rc, String... names) {
    for (String name : names) {
      if (permissions.has(rc, name)) {
        return;
      }
    }
    throw ForbiddenException.missingPermission(names[0]);
  }

  // ---- views ----

  private PreviewView preview(ScheduleSpec spec, String timeZone, Instant startAt, Instant endAt, int count) {
    ZoneId zone = ZoneId.of(timeZone);
    var times = spec.preview(startAt, endAt, clock.instant(), Math.clamp(count, 1, 50)).stream()
        .map(at -> new PreviewView.FireTime(at, at.atZone(zone).toOffsetDateTime().toString()))
        .toList();
    return new PreviewView(timeZone, times);
  }

  /** Stored JSON; text edited by hand that no longer parses is checked as a string (and refused). */
  private static JsonNode parse(String json) {
    try {
      return JSON.readTree(json);
    } catch (JsonProcessingException e) {
      return JSON.getNodeFactory().textNode(json);
    }
  }
}
