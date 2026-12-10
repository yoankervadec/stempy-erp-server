-- Platform services: the audit trail, idempotency keys, the outbox, the scheduler and document
-- numbering.

CREATE TABLE `audit_log` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  -- The company the changed row belongs to; SYSTEM (1) for install-wide data
  -- (system schedules, a user's password, ...).
  `company_id` BIGINT UNSIGNED NOT NULL,
  -- What changed: EntityDefinition.name() for generic writes ("product"),
  -- a stable name for the others ("schedule", "user").
  `entity` VARCHAR(100) NOT NULL,
  `entity_id` BIGINT UNSIGNED NOT NULL,
  -- CREATED, UPDATED, DELETED, or a specific action (ROLE_ASSIGNED,
  -- MEMBERSHIP_GRANTED, PASSWORD_CHANGED, ...).
  `action` VARCHAR(50) NOT NULL,
  -- RequestContext.requestId: ties the entry to the request's log lines, a
  -- scheduled run (job-run-N) or an outbox delivery.
  `request_id` VARCHAR(100) NULL,
  -- {"field": {"old": ..., "new": ...}, ...} with API field names; only the
  -- fields whose value changed. NULL when the action carries no values.
  `changes` JSON NULL,
  -- When, and who: the acting user; SYSTEM for scheduled work, outbox deliveries and CLI commands.
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,

  KEY `ix_audit_log_record` (`entity`, `entity_id`, `id`),
  KEY `ix_audit_log_created_at` (`created_at`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `idempotency_keys` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  -- What the key is for, e.g. 'POST /gl/journal-entries': the same key may be
  -- used for two different operations.
  `scope` VARCHAR(100) NOT NULL,
  `idem_key` VARCHAR(100) NOT NULL,
  `request_hash` CHAR(64) NOT NULL,
  `result` VARCHAR(255) NULL,
  -- created_by: the user who sent the key; another user's key never matches.
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_idempotency_keys` (`company_id`, `created_by`, `scope`, `idem_key`),
  KEY `ix_idempotency_keys_created` (`created_at`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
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
  `status` VARCHAR(32) NOT NULL,
  -- Attempts started so far (incremented when a dispatcher claims the row).
  `attempt` INT UNSIGNED NOT NULL,
  -- Not claimed before this time: the retry backoff.
  `available_at` DATETIME NOT NULL,
  -- The lease while PROCESSING: which instance runs it, until when. An
  -- expired lease means that instance died; the row is retried.
  `locked_by` VARCHAR(100) NULL,
  `locked_until` DATETIME NULL,
  -- Message and stack trace of the last failure.
  `last_error` TEXT NULL,
  -- created_by: the user whose transaction published the event.
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  -- When it became SUCCEEDED or DEAD; the prune job uses it.
  `processed_at` DATETIME NULL,

  KEY `ix_outbox_claim` (`status`, `available_at`, `id`),
  KEY `ix_outbox_processed` (`status`, `processed_at`),
  KEY `ix_outbox_company_id` (`company_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `scheduled_jobs` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  -- SYSTEM (1) = install-wide system job; otherwise it runs in that company's context.
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `job_key` VARCHAR(100) NOT NULL,
  `name` VARCHAR(100) NOT NULL,
  `description` VARCHAR(255) NULL,
  -- CRON: cron_expression evaluated in time_zone. INTERVAL: interval_value
  -- (ISO-8601, e.g. PT15M) counted from start_at, else from created_at.
  `schedule_type` VARCHAR(32) NOT NULL,
  `cron_expression` VARCHAR(100) NULL,
  `interval_value` VARCHAR(30) NULL,
  `time_zone` VARCHAR(50) NOT NULL,
  `parameters` JSON NULL,
  `is_enabled` BOOLEAN NOT NULL,
  -- Optional active window: no fire before start_at or after end_at.
  `start_at` DATETIME NULL,
  `end_at` DATETIME NULL,
  `misfire_policy` VARCHAR(32) NOT NULL,
  -- A fire time found later than this is a misfire.
  `misfire_threshold_seconds` INT UNSIGNED NOT NULL,
  -- NULL = the job type's default timeout.
  `timeout_seconds` INT UNSIGNED NULL,
  -- Failed runs are retried after retry_backoff_seconds * 2^attempt (capped at 1 hour).
  `max_retries` INT UNSIGNED NOT NULL,
  `retry_backoff_seconds` INT UNSIGNED NOT NULL,
  -- Runtime state, written by the scheduler only.
  `next_run_at` DATETIME NULL,
  `schedule_fingerprint` CHAR(64) NULL,
  `retry_attempt` INT UNSIGNED NOT NULL,
  `last_run_at` DATETIME NULL,
  `last_status` VARCHAR(32) NULL,
  `locked_by` VARCHAR(100) NULL,
  `locked_until` DATETIME NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_scheduled_jobs_company_name` (`company_id`, `name`, `live_key`),
  KEY `ix_scheduled_jobs_due` (`is_enabled`, `next_run_at`),
  KEY `ix_scheduled_jobs_job_key` (`job_key`),
  UNIQUE KEY `uq_scheduled_jobs_company_id_id` (`company_id`, `id`),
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
  `company_id` BIGINT UNSIGNED NOT NULL,
  `trigger_type` VARCHAR(32) NOT NULL,
  -- The user who started a MANUAL run (the job acts as them); NULL otherwise.
  `requested_by` BIGINT UNSIGNED NULL,
  -- MANUAL only: parameters used instead of the schedule's.
  `parameters_override` JSON NULL,
  `status` VARCHAR(32) NOT NULL,
  `attempt` INT UNSIGNED NOT NULL,
  -- Fire time for SCHEDULE / RETRY; request time for MANUAL.
  `scheduled_for` DATETIME NOT NULL,
  -- "<scheduled_for epoch seconds>:<attempt>" for SCHEDULE / RETRY, NULL for MANUAL:
  -- the database itself refuses to run the same fire twice.
  `fire_key` VARCHAR(40) NULL,
  -- created_by: requested_by for a MANUAL run, SYSTEM otherwise.
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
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
  FOREIGN KEY (`company_id`, `schedule_id`) REFERENCES `scheduled_jobs`(`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`requested_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `number_series` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  -- DocumentType key, e.g. 'sales.customer-order'.
  `document_type` VARCHAR(100) NOT NULL,
  -- Chosen by the caller with NumberRequest.series('WEB'); the default otherwise.
  `code` VARCHAR(50) NOT NULL,
  `description` VARCHAR(255) NULL,
  `pattern` VARCHAR(255) NOT NULL,
  -- GAPLESS: the caller's transaction; a rollback gives the number back.
  -- GAPS_ALLOWED: a transaction of its own; a rollback loses the number.
  `mode` VARCHAR(32) NOT NULL,
  -- The first number of every counter of the series.
  `start_value` BIGINT UNSIGNED NOT NULL,
  `is_default` BOOLEAN NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,
  -- created_by SYSTEM: created by the server (a document type's default series on first use).
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,
  -- document_type while is_default, else NULL, written by the code: at most one default per
  -- (company, document type), since NULLs never collide in a UNIQUE key.
  `default_key` VARCHAR(100) NULL,

  UNIQUE KEY `uq_number_series` (`company_id`, `document_type`, `code`, `live_key`),
  UNIQUE KEY `uq_number_series_default` (`company_id`, `default_key`, `live_key`),
  UNIQUE KEY `uq_number_series_company_id_id` (`company_id`, `id`),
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
  -- created_by SYSTEM: created by the server on first use, like a default series.
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,

  UNIQUE KEY `uq_number_series_counters` (`series_id`, `scope`),
  KEY `ix_number_series_counters_company` (`company_id`, `series_id`),
  CONSTRAINT `fk_number_series_counters_company` FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `series_id`) REFERENCES `number_series`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);
