-- Tax admin (docs/ARCHITECTURE.md §19.6): the tax tables become editable through the generic routes, so they gain
-- the standard columns of a table people edit (§35.2). Existing rows (from setup profiles) count as never updated.
--
-- Jurisdictions and categories are disabled, never deleted: no deleted_at, so their code keys stay as they are.
-- tax_categories must keep UNIQUE (company_id, code) whole: products and sales invoice lines reference it by code.
-- Rates, groups and their lines, and rules are soft-deleted (§35.5): their unique keys end with live_key.

-- ---- jurisdictions and categories: version and updated_*, no soft delete ----

ALTER TABLE `tax_jurisdictions`
  ADD COLUMN `version` INT UNSIGNED NULL AFTER `company_id`,
  ADD COLUMN `updated_at` DATETIME NULL AFTER `created_by`,
  ADD COLUMN `updated_by` BIGINT UNSIGNED NULL AFTER `updated_at`;
UPDATE `tax_jurisdictions` SET `version` = 0, `updated_at` = `created_at`, `updated_by` = `created_by`;
ALTER TABLE `tax_jurisdictions`
  MODIFY `version` INT UNSIGNED NOT NULL,
  MODIFY `updated_at` DATETIME NOT NULL,
  MODIFY `updated_by` BIGINT UNSIGNED NOT NULL,
  ADD FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`);

ALTER TABLE `tax_categories`
  ADD COLUMN `version` INT UNSIGNED NULL AFTER `company_id`,
  ADD COLUMN `updated_at` DATETIME NULL AFTER `created_by`,
  ADD COLUMN `updated_by` BIGINT UNSIGNED NULL AFTER `updated_at`;
UPDATE `tax_categories` SET `version` = 0, `updated_at` = `created_at`, `updated_by` = `created_by`;
ALTER TABLE `tax_categories`
  MODIFY `version` INT UNSIGNED NOT NULL,
  MODIFY `updated_at` DATETIME NOT NULL,
  MODIFY `updated_by` BIGINT UNSIGNED NOT NULL,
  ADD FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`);

-- ---- rates, groups, group lines and rules: the standard columns, soft delete included ----

ALTER TABLE `tax_rates`
  ADD COLUMN `version` INT UNSIGNED NULL AFTER `company_id`,
  ADD COLUMN `updated_at` DATETIME NULL AFTER `created_by`,
  ADD COLUMN `updated_by` BIGINT UNSIGNED NULL AFTER `updated_at`,
  ADD COLUMN `deleted_at` DATETIME NULL AFTER `updated_by`,
  ADD COLUMN `live_key` TINYINT NULL AFTER `deleted_at`;
UPDATE `tax_rates` SET `version` = 0, `updated_at` = `created_at`, `updated_by` = `created_by`, `live_key` = 1;
ALTER TABLE `tax_rates`
  MODIFY `version` INT UNSIGNED NOT NULL,
  MODIFY `updated_at` DATETIME NOT NULL,
  MODIFY `updated_by` BIGINT UNSIGNED NOT NULL,
  ADD FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`),
  ADD UNIQUE KEY `uq_tax_rates_live` (`company_id`, `code`, `live_key`),
  DROP INDEX `code`;

ALTER TABLE `tax_groups`
  ADD COLUMN `version` INT UNSIGNED NULL AFTER `company_id`,
  ADD COLUMN `updated_at` DATETIME NULL AFTER `created_by`,
  ADD COLUMN `updated_by` BIGINT UNSIGNED NULL AFTER `updated_at`,
  ADD COLUMN `deleted_at` DATETIME NULL AFTER `updated_by`,
  ADD COLUMN `live_key` TINYINT NULL AFTER `deleted_at`;
UPDATE `tax_groups` SET `version` = 0, `updated_at` = `created_at`, `updated_by` = `created_by`, `live_key` = 1;
ALTER TABLE `tax_groups`
  MODIFY `version` INT UNSIGNED NOT NULL,
  MODIFY `updated_at` DATETIME NOT NULL,
  MODIFY `updated_by` BIGINT UNSIGNED NOT NULL,
  ADD FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`),
  ADD UNIQUE KEY `uq_tax_groups_live` (`company_id`, `code`, `live_key`),
  DROP INDEX `code`;

-- A group's lines are edited with it (a document collection); like commission plan rates they can be disabled.
ALTER TABLE `tax_group_lines`
  ADD COLUMN `version` INT UNSIGNED NULL AFTER `company_id`,
  ADD COLUMN `is_enabled` BOOLEAN NULL AFTER `sort_order`,
  ADD COLUMN `updated_at` DATETIME NULL AFTER `created_by`,
  ADD COLUMN `updated_by` BIGINT UNSIGNED NULL AFTER `updated_at`,
  ADD COLUMN `deleted_at` DATETIME NULL AFTER `updated_by`,
  ADD COLUMN `live_key` TINYINT NULL AFTER `deleted_at`;
UPDATE `tax_group_lines` SET `version` = 0, `is_enabled` = TRUE, `updated_at` = `created_at`,
  `updated_by` = `created_by`, `live_key` = 1;
ALTER TABLE `tax_group_lines`
  MODIFY `version` INT UNSIGNED NOT NULL,
  MODIFY `is_enabled` BOOLEAN NOT NULL,
  MODIFY `updated_at` DATETIME NOT NULL,
  MODIFY `updated_by` BIGINT UNSIGNED NOT NULL,
  ADD FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`),
  ADD UNIQUE KEY `uq_tax_group_lines_live` (`company_id`, `tax_group_id`, `tax_rate_id`, `live_key`),
  DROP INDEX `uq_tax_group_lines`;

ALTER TABLE `tax_rules`
  ADD COLUMN `version` INT UNSIGNED NULL AFTER `company_id`,
  ADD COLUMN `updated_at` DATETIME NULL AFTER `created_by`,
  ADD COLUMN `updated_by` BIGINT UNSIGNED NULL AFTER `updated_at`,
  ADD COLUMN `deleted_at` DATETIME NULL AFTER `updated_by`,
  ADD COLUMN `live_key` TINYINT NULL AFTER `deleted_at`;
UPDATE `tax_rules` SET `version` = 0, `updated_at` = `created_at`, `updated_by` = `created_by`, `live_key` = 1;
-- The old key lacked company_id: two companies' rules never shared ids, but every unique key is per company.
ALTER TABLE `tax_rules`
  MODIFY `version` INT UNSIGNED NOT NULL,
  MODIFY `updated_at` DATETIME NOT NULL,
  MODIFY `updated_by` BIGINT UNSIGNED NOT NULL,
  ADD FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`),
  ADD UNIQUE KEY `uq_tax_rules_live` (`company_id`, `jurisdiction_id`, `tax_category_id`, `valid_from_date`,
    `live_key`),
  DROP INDEX `uq_tax_rules`;
