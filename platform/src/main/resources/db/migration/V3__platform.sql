-- Platform services: the audit trail, idempotency keys, the outbox, the scheduler and document
-- numbering.

CREATE TABLE `audit_log` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  -- The company the changed row belongs to; NULL for install-wide data
  -- (system schedules, a user's password, ...).
  `company_id` BIGINT UNSIGNED NULL,
  -- What changed: EntityDefinition.name() for generic writes ("product"),
  -- a stable name for the others ("schedule", "user").
  `entity` VARCHAR(100) NOT NULL,
  `entity_id` BIGINT UNSIGNED NOT NULL,
  -- CREATED, UPDATED, DELETED, or a specific action (ROLE_ASSIGNED,
  -- MEMBERSHIP_GRANTED, PASSWORD_CHANGED, ...).
  `action` VARCHAR(50) NOT NULL,
  -- Who: the acting user (users.id); NULL when nobody was (a CLI command).
  `user_id` BIGINT UNSIGNED NULL,
  -- RequestContext.requestId: ties the entry to the request's log lines, a
  -- scheduled run (job-run-N) or an outbox delivery.
  `request_id` VARCHAR(100) NULL,
  -- {"field": {"old": ..., "new": ...}, ...} with API field names; only the
  -- fields whose value changed. NULL when the action carries no values.
  `changes` JSON NULL,
  `occurred_at` DATETIME NOT NULL,

  KEY `ix_audit_log_record` (`entity`, `entity_id`, `id`),
  KEY `ix_audit_log_occurred_at` (`occurred_at`)
);

CREATE TABLE `idempotency_keys` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `user_id` BIGINT UNSIGNED NOT NULL,
  -- What the key is for, e.g. 'POST /gl/journal-entries': the same key may be
  -- used for two different operations.
  `scope` VARCHAR(100) NOT NULL,
  `idem_key` VARCHAR(100) NOT NULL,
  `request_hash` CHAR(64) NOT NULL,
  `result` VARCHAR(255) NULL,
  `created_at` DATETIME NOT NULL,

  UNIQUE KEY `uq_idempotency_keys` (`company_id`, `user_id`, `scope`, `idem_key`),
  KEY `ix_idempotency_keys_created` (`created_at`)
);

CREATE TABLE `outbox` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  -- AsyncSubscription.key(): which handler this row is for.
  `subscription_key` VARCHAR(100) NOT NULL,
  -- Fully-qualified class of the event; payload is deserialized into it.
  -- Renaming or moving an event class strands its pending rows (they go DEAD).
  `event_type` VARCHAR(255) NOT NULL,
  `payload` JSON NOT NULL,
  -- DomainEvent.companyId(); the handler acts as SYSTEM in this company.
  `company_id` BIGINT UNSIGNED NOT NULL,
  `status` ENUM('PENDING', 'PROCESSING', 'SUCCEEDED', 'DEAD') NOT NULL DEFAULT 'PENDING',
  -- Attempts started so far (incremented when a dispatcher claims the row).
  `attempt` INT UNSIGNED NOT NULL DEFAULT 0,
  -- Not claimed before this time: the retry backoff.
  `available_at` DATETIME NOT NULL,
  -- The lease while PROCESSING: which instance runs it, until when. An
  -- expired lease means that instance died; the row is retried.
  `locked_by` VARCHAR(100) NULL,
  `locked_until` DATETIME NULL,
  -- Message and stack trace of the last failure.
  `last_error` TEXT NULL,
  `created_at` DATETIME NOT NULL,
  -- When it became SUCCEEDED or DEAD; the prune job uses it.
  `processed_at` DATETIME NULL,

  KEY `ix_outbox_claim` (`status`, `available_at`, `id`),
  KEY `ix_outbox_processed` (`status`, `processed_at`)
);

CREATE TABLE `scheduled_jobs` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  -- NULL = install-wide system job; otherwise it runs in that company's context.
  `company_id` BIGINT UNSIGNED NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,
  `job_key` VARCHAR(100) NOT NULL,
  `name` VARCHAR(100) NOT NULL,
  `description` VARCHAR(255) NULL,
  -- CRON: cron_expression evaluated in time_zone. INTERVAL: interval_value
  -- (ISO-8601, e.g. PT15M) counted from start_at, else from created_at.
  `schedule_type` ENUM('CRON', 'INTERVAL') NOT NULL,
  `cron_expression` VARCHAR(100) NULL,
  `interval_value` VARCHAR(30) NULL,
  `time_zone` VARCHAR(50) NOT NULL DEFAULT 'America/Toronto',
  `parameters` JSON NULL,
  `is_enabled` BOOLEAN NOT NULL DEFAULT TRUE,
  -- Optional active window: no fire before start_at or after end_at.
  `start_at` DATETIME NULL,
  `end_at` DATETIME NULL,
  `misfire_policy` ENUM('FIRE_ONCE', 'SKIP') NOT NULL DEFAULT 'FIRE_ONCE',
  -- A fire time found later than this is a misfire.
  `misfire_threshold_seconds` INT UNSIGNED NOT NULL DEFAULT 300,
  -- NULL = the job type's default timeout.
  `timeout_seconds` INT UNSIGNED NULL,
  -- Failed runs are retried after retry_backoff_seconds * 2^attempt (capped at 1 hour).
  `max_retries` INT UNSIGNED NOT NULL DEFAULT 0,
  `retry_backoff_seconds` INT UNSIGNED NOT NULL DEFAULT 60,
  -- Runtime state, written by the scheduler only.
  `next_run_at` DATETIME NULL,
  `schedule_fingerprint` CHAR(64) NULL,
  `retry_attempt` INT UNSIGNED NOT NULL DEFAULT 0,
  `last_run_at` DATETIME NULL,
  `last_status` VARCHAR(20) NULL,
  `locked_by` VARCHAR(100) NULL,
  `locked_until` DATETIME NULL,
  -- updated_at has no ON UPDATE: the scheduler's own writes are not edits.
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NULL,
  `deleted_at` DATETIME NULL,
  -- Names are unique per company, and among system jobs (NULLs never collide in a UNIQUE key).
  `company_key` BIGINT UNSIGNED GENERATED ALWAYS AS (coalesce(`company_id`,0)) STORED,
  `name_key` VARCHAR(100) GENERATED ALWAYS AS (if((`deleted_at` is null),`name`,NULL)) STORED,

  UNIQUE KEY `uq_scheduled_jobs_company_name` (`company_key`, `name_key`),
  KEY `ix_scheduled_jobs_due` (`is_enabled`, `next_run_at`),
  KEY `ix_scheduled_jobs_job_key` (`job_key`),
  CONSTRAINT `chk_scheduled_jobs_cron` CHECK (`schedule_type` <> 'CRON' OR `cron_expression` IS NOT NULL),
  CONSTRAINT `chk_scheduled_jobs_interval` CHECK (`schedule_type` <> 'INTERVAL' OR `interval_value` IS NOT NULL),
  CONSTRAINT `chk_scheduled_jobs_window` CHECK (`start_at` IS NULL OR `end_at` IS NULL OR `end_at` > `start_at`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- One row per attempt (and per skipped fire). Pruned by the scheduler.prune-runs job.
CREATE TABLE `scheduled_job_runs` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `schedule_id` BIGINT UNSIGNED NOT NULL,
  -- Copied from the schedule at the time of the run, so history survives edits.
  `job_key` VARCHAR(100) NOT NULL,
  `company_id` BIGINT UNSIGNED NULL,
  `trigger_type` ENUM('SCHEDULE', 'RETRY', 'MANUAL') NOT NULL,
  -- The user who started a MANUAL run (the job acts as them); NULL otherwise.
  `requested_by` BIGINT UNSIGNED NULL,
  -- MANUAL only: parameters used instead of the schedule's.
  `parameters_override` JSON NULL,
  `status` ENUM('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'TIMED_OUT', 'SKIPPED', 'ABANDONED') NOT NULL,
  `attempt` INT UNSIGNED NOT NULL DEFAULT 1,
  -- Fire time for SCHEDULE / RETRY; request time for MANUAL.
  `scheduled_for` DATETIME NOT NULL,
  -- "<scheduled_for epoch seconds>:<attempt>" for SCHEDULE / RETRY, NULL for MANUAL:
  -- the database itself refuses to run the same fire twice.
  `fire_key` VARCHAR(40) NULL,
  `created_at` DATETIME NOT NULL,
  `started_at` DATETIME NULL,
  `finished_at` DATETIME NULL,
  `duration_ms` BIGINT UNSIGNED NULL,
  `instance_id` VARCHAR(100) NULL,
  `result_summary` VARCHAR(1000) NULL,
  `error_message` VARCHAR(1000) NULL,
  `error_detail` TEXT NULL,

  UNIQUE KEY `uq_scheduled_job_runs_fire` (`schedule_id`, `fire_key`),
  KEY `ix_scheduled_job_runs_schedule` (`schedule_id`, `id`),
  KEY `ix_scheduled_job_runs_status` (`status`),
  KEY `ix_scheduled_job_runs_finished_at` (`finished_at`),
  FOREIGN KEY (`schedule_id`) REFERENCES `scheduled_jobs`(`id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`requested_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `number_series` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,
  -- DocumentType key, e.g. 'sales.customer-order'.
  `document_type` VARCHAR(100) NOT NULL,
  -- Chosen by the caller with NumberRequest.series('WEB'); the default otherwise.
  `code` VARCHAR(50) NOT NULL,
  `description` VARCHAR(255) NULL,
  `pattern` VARCHAR(255) NOT NULL,
  -- GAPLESS: the caller's transaction; a rollback gives the number back.
  -- GAPS_ALLOWED: a transaction of its own; a rollback loses the number.
  `mode` ENUM('GAPLESS', 'GAPS_ALLOWED') NOT NULL,
  -- The first number of every counter of the series.
  `start_value` BIGINT UNSIGNED NOT NULL DEFAULT 1,
  `is_default` BOOLEAN NOT NULL DEFAULT FALSE,
  `is_enabled` BOOLEAN NOT NULL DEFAULT TRUE,
  -- created_by NULL: created by the server (a document type's default series on first use).
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NULL,
  `deleted_at` DATETIME NULL,
  -- At most one default per (company, document type): NULLs never collide in a UNIQUE key.
  `default_key` VARCHAR(100) GENERATED ALWAYS AS (if(`is_default`,`document_type`,NULL)) STORED,

  UNIQUE KEY `uq_number_series` (`company_id`, `document_type`, `code`),
  UNIQUE KEY `uq_number_series_default` (`company_id`, `default_key`),
  CONSTRAINT `chk_number_series_start` CHECK (`start_value` >= 1),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- A counter is created with last_number = start_value - 1 in a short
-- transaction of its own, then incremented with an UPDATE: in the caller's
-- transaction for GAPLESS (the row stays locked until it commits), in a
-- transaction of its own for GAPS_ALLOWED.
CREATE TABLE `number_series_counters` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `series_id` BIGINT UNSIGNED NOT NULL,
  -- 'STORE_NO=012;TERMINAL_NO=03' (padded values, sorted by name), '' without parameters.
  `scope` VARCHAR(255) NOT NULL,
  -- The last number issued; start_value - 1 before the first.
  `last_number` BIGINT UNSIGNED NOT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,

  UNIQUE KEY `uq_number_series_counters` (`series_id`, `scope`),
  KEY `ix_number_series_counters_company` (`company_id`, `series_id`),
  CONSTRAINT `fk_number_series_counters_company` FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`series_id`) REFERENCES `number_series`(`id`)
);
