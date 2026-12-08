-- The scheduler's schedules and runs become generic resources (docs/ARCHITECTURE.md §17.5): a
-- company's (schedule, scheduleRun) and install-wide ones (systemSchedule, systemScheduleRun, the
-- rows whose company_id is NULL). Nothing changes in scheduled_jobs or scheduled_job_runs.
--
-- 1. Install-wide schedules get a read permission of their own, scheduler.system.read, as every
--    resource has one. Until now scheduler.system.manage was needed to see them at all, so whoever
--    holds it (or is denied it) now holds (or is denied) the read permission too: nobody sees more
--    or less than before. ADMINISTRATOR has every permission already.
-- 2. The audit entries of install-wide schedules move to the entity "systemSchedule", the name of
--    their resource, where its generic history looks (the company's stay "schedule").

-- ---- 1. scheduler.system.read ----

INSERT IGNORE INTO `role_permissions` (`role_id`, `permission`)
SELECT `role_id`, 'scheduler.system.read'
FROM `role_permissions`
WHERE `permission` = 'scheduler.system.manage';

INSERT IGNORE INTO `user_permission_overrides` (`user_id`, `company_id`, `permission`, `effect`, `created_at`,
  `created_by`)
SELECT `user_id`, `company_id`, 'scheduler.system.read', `effect`, `created_at`, `created_by`
FROM `user_permission_overrides`
WHERE `permission` = 'scheduler.system.manage';

-- ---- 2. audit entity of install-wide schedules ----

UPDATE `audit_log`
SET `entity` = 'systemSchedule'
WHERE `entity` = 'schedule' AND `company_id` IS NULL;
