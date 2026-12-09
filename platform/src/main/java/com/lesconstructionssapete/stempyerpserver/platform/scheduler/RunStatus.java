package com.lesconstructionssapete.stempyerpserver.platform.scheduler;

/** State of one run in scheduled_job_runs.status. */
public enum RunStatus {
  /** A manual run waiting for its schedule to be free. */
  QUEUED,
  RUNNING,
  SUCCEEDED,
  /** The job threw. */
  FAILED,
  /** The job ran past its timeout and was interrupted. */
  TIMED_OUT,
  /** A missed fire time dropped by the SKIP misfire policy; the job did not run. */
  SKIPPED,
  /** The instance running it stopped renewing its lease (crash, lost database). */
  ABANDONED;

  /** The status stored under {@code name}; null for null (a schedule that never ran). */
  public static RunStatus orNull(String name) {
    return name == null ? null : valueOf(name);
  }

  /** Whether the run is over; FAILED, TIMED_OUT and ABANDONED count as failures for retries. */
  public boolean isFinished() {
    return this != QUEUED && this != RUNNING;
  }

  public boolean isFailure() {
    return this == FAILED || this == TIMED_OUT || this == ABANDONED;
  }
}
