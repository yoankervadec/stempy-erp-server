-- Users, companies and currencies: who signs in, and the companies they work in.
-- users and companies refer to each other, so the foreign keys from users to companies are added last.
--
-- Every table has company_id NOT NULL with a foreign key to companies (docs/ARCHITECTURE.md §35.3). What is
-- install-wide (users, their credentials, sessions and preferences, the companies themselves) belongs to
-- the SYSTEM company, id 1; currencies are each company's own rows.
--
-- The SYSTEM user and the SYSTEM company (docs/ARCHITECTURE.md §35.2) are seeded at the end, both at id 1:
-- every row has a creator (created_by NOT NULL), and what nobody asked for in person (scheduled jobs,
-- outbox deliveries, CLI commands, seeds) is done as SYSTEM. The code knows them as SystemActor.USER_ID
-- and SystemActor.COMPANY_ID.
--
-- Soft delete (docs/ARCHITECTURE.md §35.5): a table with deleted_at has live_key, 1 while the row is live and
-- NULL once deleted, written by the code. Every unique key ends with it, so a deleted row's code is free
-- again: MySQL has no partial index, but ignores rows with a NULL in a unique key.

CREATE TABLE `users` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  -- Always 1: users are install-wide, the SYSTEM company's. Where they work is user_companies.
  `company_id` BIGINT UNSIGNED NOT NULL,
  `default_company_id` BIGINT UNSIGNED NULL,
  `version` INT UNSIGNED NOT NULL,
  `user_no` VARCHAR(50) NOT NULL,
  `name` VARCHAR(255) NOT NULL,
  `language` CHAR(2) NULL,
  `time_zone` VARCHAR(50) NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `user_no` (`company_id`, `user_no`, `live_key`),
  KEY `fk_users_default_company` (`default_company_id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- company_id is 1 on every row, the SYSTEM row included: the companies are the SYSTEM company's.
CREATE TABLE `companies` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `code` VARCHAR(50) NOT NULL,
  `description` VARCHAR(255) NULL,
  -- The name on invoices and reports ("Les Constructions Sapete inc."); NULL: the description.
  `legal_name` VARCHAR(255) NULL,
  -- ISO 4217, like country_code: no foreign key, since currencies are the company's own rows.
  `base_currency_code` CHAR(3) NOT NULL,
  `default_language` CHAR(2) NOT NULL,
  `time_zone` VARCHAR(50) NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `email` VARCHAR(254) NULL,
  `phone` VARCHAR(30) NULL,
  -- The same address shape as customers (V5): country ISO 3166-1 alpha-2, province ISO 3166-2
  -- without its country; the server checks Canadian provinces and postal codes.
  `address_line1` VARCHAR(100) NULL,
  `address_line2` VARCHAR(100) NULL,
  `city` VARCHAR(50) NULL,
  `province_code` VARCHAR(3) NULL,
  `postal_code` VARCHAR(20) NULL,
  `country_code` CHAR(2) NOT NULL,
  -- Registration numbers printed on invoices: GST/HST "123456789 RT0001", QST "1234567890 TQ0001".
  `gst_number` VARCHAR(20) NULL,
  `qst_number` VARCHAR(20) NULL,

  UNIQUE KEY `code` (`company_id`, `code`),
  CONSTRAINT `fk_companies_company` FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  CONSTRAINT `fk_companies_created_by` FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  CONSTRAINT `fk_companies_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- The company's logo, at most one. Its own table, so reading the company's settings never loads the
-- image. PNG or JPEG, at most 500 KB (the server checks it decodes, and its size in pixels).
CREATE TABLE `company_logos` (
  `company_id` BIGINT UNSIGNED NOT NULL,
  `content_type` VARCHAR(20) NOT NULL,
  `image` MEDIUMBLOB NOT NULL,
  `width` INT UNSIGNED NOT NULL,
  `height` INT UNSIGNED NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,

  PRIMARY KEY (`company_id`),
  CONSTRAINT `fk_company_logos_company` FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  CONSTRAINT `fk_company_logos_created_by` FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  CONSTRAINT `fk_company_logos_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `currencies` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `code` CHAR(3) NOT NULL,
  `name` VARCHAR(100) NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,
  `is_enabled` BOOLEAN NOT NULL,

  UNIQUE KEY `code` (`company_id`, `code`, `live_key`),
  UNIQUE KEY `uq_currencies_company_id_id` (`company_id`, `id`),
  CONSTRAINT `fk_currencies_company` FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  CONSTRAINT `fk_currencies_created_by` FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  CONSTRAINT `fk_currencies_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `user_credentials` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  -- Always 1 (SYSTEM), like the user's.
  `company_id` BIGINT UNSIGNED NOT NULL,
  `user_id` BIGINT UNSIGNED NOT NULL,
  `password_hash` VARCHAR(255) NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,
  -- Who set the password: the user, an administrator, or SYSTEM for the set-password command.
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_user_credentials_live` (`user_id`, `live_key`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`user_id`) REFERENCES `users`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `user_sessions` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  -- Always 1 (SYSTEM): a session is the user's, whatever company each request picks.
  `company_id` BIGINT UNSIGNED NOT NULL,
  `user_id` BIGINT UNSIGNED NOT NULL,
  `token_hash` BINARY(32) NOT NULL,
  -- created_by is user_id: a session is opened by the user who signs in.
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `last_seen_at` DATETIME NOT NULL,
  `expires_at` DATETIME NOT NULL,
  `revoked_at` DATETIME NULL,
  `client_ip` VARCHAR(45) NULL,
  `user_agent` VARCHAR(255) NULL,
  `work_date` DATE NULL,
  -- A POS session (docs/ARCHITECTURE.md §37): an employee signed in at a till, under the store account's session
  -- (parent_session_id, whose user_id it shares), in one company, on one workstation. All NULL for an account
  -- session. The foreign keys to employees and workstations are added where those tables are created.
  `parent_session_id` BIGINT UNSIGNED NULL,
  `pos_company_id` BIGINT UNSIGNED NULL,
  `employee_id` BIGINT UNSIGNED NULL,
  `workstation_id` BIGINT UNSIGNED NULL,

  UNIQUE KEY `uq_user_sessions_token_hash` (`token_hash`),
  KEY `ix_user_sessions_user_id` (`user_id`),
  KEY `ix_user_sessions_parent` (`parent_session_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`user_id`) REFERENCES `users`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  CONSTRAINT `fk_user_sessions_parent` FOREIGN KEY (`parent_session_id`) REFERENCES `user_sessions`(`id`),
  CONSTRAINT `fk_user_sessions_pos_company` FOREIGN KEY (`pos_company_id`) REFERENCES `companies`(`id`)
);

CREATE TABLE `user_preferences` (
  -- Always 1 (SYSTEM), like the user's.
  `company_id` BIGINT UNSIGNED NOT NULL,
  `user_id` BIGINT UNSIGNED NOT NULL,
  `pref_key` VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  -- At most 64 KB (the server checks it), hence MEDIUMTEXT (TEXT stops one byte short).
  `value_json` MEDIUMTEXT NOT NULL,
  -- created_by is user_id: users only write their own preferences.
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,

  PRIMARY KEY (`user_id`, `pref_key`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`user_id`) REFERENCES `users`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

-- The SYSTEM user first, as its own creator, then the SYSTEM company it created, its own company; the
-- foreign keys from users to companies come after both. SYSTEM is disabled and has no credentials, so it can't sign in.
-- The SYSTEM company never has books and is never offered as a working company; its currency is XXX,
-- ISO 4217's "no currency".
INSERT INTO `users` (`id`, `company_id`, `default_company_id`, `version`, `user_no`, `name`, `is_enabled`, `created_at`,
                     `created_by`, `updated_at`, `updated_by`, `live_key`)
VALUES (1, 1, 1, 0, 'SYSTEM', 'System', FALSE, UTC_TIMESTAMP(), 1, UTC_TIMESTAMP(), 1, 1);

INSERT INTO `companies` (`id`, `company_id`, `version`, `code`, `description`, `base_currency_code`, `default_language`,
                         `time_zone`, `created_at`, `created_by`, `updated_at`, `updated_by`, `is_enabled`, `country_code`)
VALUES (1, 1, 0, 'SYSTEM', 'System', 'XXX', 'en', 'UTC', UTC_TIMESTAMP(), 1, UTC_TIMESTAMP(), 1, TRUE, 'CA');

ALTER TABLE `users`
  ADD CONSTRAINT `fk_users_company` FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  ADD CONSTRAINT `fk_users_default_company` FOREIGN KEY (`default_company_id`) REFERENCES `companies`(`id`);
