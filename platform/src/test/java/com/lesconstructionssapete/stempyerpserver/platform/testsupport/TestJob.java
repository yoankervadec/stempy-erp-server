package com.lesconstructionssapete.stempyerpserver.platform.testsupport;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;

/**
 * An install-wide job: the NULL-company rows of a table that also holds
 * companies' rows (onlyWhereNull), with an enum, a oneOf and a JSON field.
 */
public final class TestJob {

  public enum Kind {
    CRON, INTERVAL
  }

  public static final EntityDefinition<TestJob> DEF = EntityDefinition.of("systemJob", "jobs", TestJob::new)
      .globalTable().onlyWhereNull("company_id").softDelete("deleted_at", "live_key");

  public static final Field<TestJob, Long> ID = DEF.id("id", j -> j.id, (j, v) -> j.id = v);
  public static final Field<TestJob, String> NAME = DEF.string("name", "name", j -> j.name, (j, v) -> j.name = v)
      .required();
  public static final Field<TestJob, String> JOB_KEY = DEF.string("jobKey", "job_key", j -> j.jobKey,
      (j, v) -> j.jobKey = v).oneOf(List.of("purge", "report"));
  public static final Field<TestJob, Kind> KIND = DEF.enumeration("kind", "kind", Kind.class, j -> j.kind,
      (j, v) -> j.kind = v);
  public static final Field<TestJob, String> CRON = DEF.string("cron", "cron", j -> j.cron, (j, v) -> j.cron = v);
  public static final Field<TestJob, JsonNode> PARAMETERS = DEF.json("parameters", "parameters", j -> j.parameters,
      (j, v) -> j.parameters = v);

  static {
    DEF.titleField(NAME);
  }

  public Long id;
  public String name;
  public String jobKey;
  public Kind kind;
  public String cron;
  public JsonNode parameters;
}
