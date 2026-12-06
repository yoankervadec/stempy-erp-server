-- Fixes from the schema audit of 2026-12-05 (docs/ARCHITECTURE.md Status).
--
-- 1. created_by / updated_by left NULL on install-wide and seeded rows (the ADMINISTRATOR role of
--    V4, the first company, early currencies and units, lazily created default number series) are
--    filled with the SYSTEM user. The columns stay nullable: on a fresh install V4 seeds a role
--    and the first company is inserted before any user exists, so NULL keeps meaning "created by
--    the migrations or the install". Nothing happens where SYSTEM doesn't exist yet (the server
--    creates it on its first start).
-- 2. user_credentials: at most one live credential per user, enforced by the database (the code
--    already reads only the newest one).
-- 3. companies.base_currency_code must name a currency (foreign key to currencies.code).
-- 4. number_series gets a soft delete (an unused, non-default series can be deleted, §21.7).

-- ---- 1. audit columns ----

-- 3 needs every company's base currency to exist: add any that is missing (named by its code)
-- before the backfill below, so it gets SYSTEM too.
INSERT INTO `currencies` (`code`, `name`)
SELECT DISTINCT c.`base_currency_code`, c.`base_currency_code`
FROM `companies` c
WHERE NOT EXISTS (SELECT 1 FROM `currencies` cu WHERE cu.`code` = c.`base_currency_code`);

SET @system_user = (SELECT `id` FROM `users` WHERE `user_no` = 'SYSTEM');

-- updated_at = updated_at: some of these columns have ON UPDATE CURRENT_TIMESTAMP, and filling in
-- who created a row is not a change to it.
UPDATE `companies`
SET `created_by` = COALESCE(`created_by`, @system_user), `updated_by` = COALESCE(`updated_by`, @system_user),
    `updated_at` = `updated_at`
WHERE @system_user IS NOT NULL AND (`created_by` IS NULL OR `updated_by` IS NULL);

UPDATE `currencies`
SET `created_by` = COALESCE(`created_by`, @system_user), `updated_by` = COALESCE(`updated_by`, @system_user),
    `updated_at` = `updated_at`
WHERE @system_user IS NOT NULL AND (`created_by` IS NULL OR `updated_by` IS NULL);

UPDATE `units_of_measure`
SET `created_by` = COALESCE(`created_by`, @system_user), `updated_by` = COALESCE(`updated_by`, @system_user),
    `updated_at` = `updated_at`
WHERE @system_user IS NOT NULL AND (`created_by` IS NULL OR `updated_by` IS NULL);

UPDATE `roles`
SET `created_by` = COALESCE(`created_by`, @system_user), `updated_by` = COALESCE(`updated_by`, @system_user),
    `updated_at` = `updated_at`
WHERE @system_user IS NOT NULL AND (`created_by` IS NULL OR `updated_by` IS NULL);

UPDATE `number_series`
SET `created_by` = COALESCE(`created_by`, @system_user), `updated_by` = COALESCE(`updated_by`, @system_user),
    `updated_at` = `updated_at`
WHERE @system_user IS NOT NULL AND (`created_by` IS NULL OR `updated_by` IS NULL);

UPDATE `scheduled_jobs`
SET `created_by` = COALESCE(`created_by`, @system_user), `updated_by` = COALESCE(`updated_by`, @system_user),
    `updated_at` = `updated_at`
WHERE @system_user IS NOT NULL AND (`created_by` IS NULL OR `updated_by` IS NULL);

-- ---- 2. one live credential per user ----

-- Keep the newest live one, as the login does (ORDER BY id DESC), and retire the others.
UPDATE `user_credentials` c
JOIN (SELECT `user_id`, MAX(`id`) AS `keep_id`
      FROM `user_credentials`
      WHERE `deleted_at` IS NULL
      GROUP BY `user_id`
      HAVING COUNT(*) > 1) d ON d.`user_id` = c.`user_id`
SET c.`deleted_at` = UTC_TIMESTAMP()
WHERE c.`deleted_at` IS NULL AND c.`id` <> d.`keep_id`;

ALTER TABLE `user_credentials`
  ADD COLUMN `live_key` TINYINT GENERATED ALWAYS AS (CASE WHEN `deleted_at` IS NULL THEN 1 END) STORED,
  ADD UNIQUE KEY `uq_user_credentials_live` (`user_id`, `live_key`);

-- ---- 3. a company's base currency is a currency ----

ALTER TABLE `companies`
  ADD CONSTRAINT `fk_companies_base_currency` FOREIGN KEY (`base_currency_code`) REFERENCES `currencies` (`code`);

-- ---- 4. number series soft delete ----

-- Codes stay unique among deleted series too (uq_number_series), like every other code. The
-- default can't be deleted, so uq_number_series_default needs no change.
ALTER TABLE `number_series`
  ADD COLUMN `deleted_at` DATETIME NULL DEFAULT NULL AFTER `updated_by`;
