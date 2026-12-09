-- Users, companies and currencies: who signs in, and the companies they work in.
-- users and companies refer to each other, so the foreign key from users to companies is added last.

CREATE TABLE `users` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `default_company_id` BIGINT UNSIGNED NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,
  `user_no` VARCHAR(50) NOT NULL,
  `name` VARCHAR(255) NOT NULL,
  `pin_hash` VARCHAR(255) NULL,
  `pin_set_at` DATETIME NULL,
  `language` CHAR(2) NULL,
  `time_zone` VARCHAR(50) NULL,
  `is_enabled` BOOLEAN NOT NULL DEFAULT TRUE,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,

  UNIQUE KEY `user_no` (`user_no`),
  KEY `fk_users_default_company` (`default_company_id`),
  CONSTRAINT `chk_users_language` CHECK (`language` IS NULL OR `language` IN ('fr', 'en')),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `currencies` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,
  `code` CHAR(3) NOT NULL,
  `name` VARCHAR(100) NOT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NULL,
  `deleted_at` DATETIME NULL,
  `is_enabled` BOOLEAN NOT NULL DEFAULT TRUE,

  UNIQUE KEY `code` (`code`),
  CONSTRAINT `fk_currencies_created_by` FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  CONSTRAINT `fk_currencies_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `companies` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,
  `code` VARCHAR(50) NOT NULL,
  `description` VARCHAR(255) NULL,
  -- The name on invoices and reports ("Les Constructions Sapete inc."); NULL: the description.
  `legal_name` VARCHAR(255) NULL,
  `base_currency_code` CHAR(3) NOT NULL DEFAULT 'CAD',
  `default_language` CHAR(2) NOT NULL DEFAULT 'fr',
  `time_zone` VARCHAR(50) NOT NULL DEFAULT 'America/Toronto',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NULL,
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
  `country_code` CHAR(2) NOT NULL DEFAULT 'CA',
  -- Registration numbers printed on invoices: GST/HST "123456789 RT0001", QST "1234567890 TQ0001".
  `gst_number` VARCHAR(20) NULL,
  `qst_number` VARCHAR(20) NULL,

  UNIQUE KEY `code` (`code`),
  CONSTRAINT `chk_companies_default_language` CHECK (`default_language` IN ('fr', 'en')),
  CONSTRAINT `fk_companies_base_currency` FOREIGN KEY (`base_currency_code`) REFERENCES `currencies`(`code`),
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
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NULL,

  PRIMARY KEY (`company_id`),
  CONSTRAINT `chk_company_logos_size` CHECK (LENGTH(`image`) BETWEEN 1 AND 512000),
  CONSTRAINT `chk_company_logos_type` CHECK (`content_type` IN ('image/png', 'image/jpeg')),
  CONSTRAINT `fk_company_logos_company` FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  CONSTRAINT `fk_company_logos_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `user_credentials` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `user_id` BIGINT UNSIGNED NOT NULL,
  `password_hash` VARCHAR(255) NOT NULL,
  `is_enabled` BOOLEAN NOT NULL DEFAULT TRUE,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT GENERATED ALWAYS AS (CASE WHEN `deleted_at` IS NULL THEN 1 END) STORED,

  UNIQUE KEY `uq_user_credentials_live` (`user_id`, `live_key`),
  FOREIGN KEY (`user_id`) REFERENCES `users`(`id`)
);

CREATE TABLE `user_sessions` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `user_id` BIGINT UNSIGNED NOT NULL,
  `token_hash` BINARY(32) NOT NULL,
  `created_at` DATETIME NOT NULL,
  `last_seen_at` DATETIME NOT NULL,
  `expires_at` DATETIME NOT NULL,
  `revoked_at` DATETIME NULL,
  `client_ip` VARCHAR(45) NULL,
  `user_agent` VARCHAR(255) NULL,
  `work_date` DATE NULL,

  UNIQUE KEY `uq_user_sessions_token_hash` (`token_hash`),
  KEY `ix_user_sessions_user_id` (`user_id`),
  FOREIGN KEY (`user_id`) REFERENCES `users`(`id`)
);

CREATE TABLE `user_preferences` (
  `user_id` BIGINT UNSIGNED NOT NULL,
  `pref_key` VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  -- At most 64 KB (the server checks it), hence MEDIUMTEXT (TEXT stops one byte short).
  `value_json` MEDIUMTEXT NOT NULL,
  `updated_at` DATETIME NOT NULL,

  PRIMARY KEY (`user_id`, `pref_key`),
  CONSTRAINT `chk_user_preferences_value_json` CHECK (JSON_VALID(`value_json`)),
  FOREIGN KEY (`user_id`) REFERENCES `users`(`id`) ON DELETE CASCADE
);

ALTER TABLE `users`
  ADD CONSTRAINT `fk_users_default_company` FOREIGN KEY (`default_company_id`) REFERENCES `companies`(`id`);
