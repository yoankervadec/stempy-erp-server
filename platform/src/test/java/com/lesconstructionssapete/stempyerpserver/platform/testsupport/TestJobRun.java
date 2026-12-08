package com.lesconstructionssapete.stempyerpserver.platform.testsupport;

import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;

/** A run of a TestJob: joins to an onlyWhereNull entity through a many-to-one. */
public final class TestJobRun {

  public static final EntityDefinition<TestJobRun> DEF = EntityDefinition.of("systemJobRun", "job_runs",
      TestJobRun::new).globalTable().onlyWhereNull("company_id");

  public static final Field<TestJobRun, Long> ID = DEF.id("id", r -> r.id, (r, v) -> r.id = v);
  public static final Field<TestJobRun, Long> JOB_ID = DEF.integer("jobId", "job_id", r -> r.jobId,
      (r, v) -> r.jobId = v).references(() -> TestJob.DEF);
  public static final Relation<TestJobRun, TestJob> JOB_REL = DEF.manyToOne("job", () -> TestJob.DEF, "job_id");

  public Long id;
  public Long jobId;
}
