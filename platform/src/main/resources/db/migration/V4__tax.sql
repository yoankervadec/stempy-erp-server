-- Sales tax (docs/ARCHITECTURE.md §19): jurisdictions, categories, rates, groups and the rules that
-- pick a group for a place of supply. Each company's own rows (docs/ARCHITECTURE.md §35.3): no data here,
-- setup profiles fill it when a company is created (§34).

-- ISO 3166 codes: CA for federal taxes, CA-QC ... for provinces and territories.
CREATE TABLE `tax_jurisdictions` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `code` VARCHAR(50) NOT NULL,
  `name` VARCHAR(255) NOT NULL,
  `parent_id` BIGINT UNSIGNED NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,

  UNIQUE KEY `code` (`company_id`, `code`),
  UNIQUE KEY `uq_tax_jurisdictions_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `parent_id`) REFERENCES `tax_jurisdictions`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

-- ZERO_RATED and EXEMPT both charge no tax, but differ for input tax credits
-- (zero-rated supplies allow them, exempt ones do not), so they stay distinct.
CREATE TABLE `tax_categories` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `code` VARCHAR(50) NOT NULL,
  `description` VARCHAR(255) NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,

  UNIQUE KEY `code` (`company_id`, `code`),
  UNIQUE KEY `uq_tax_categories_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `tax_rates` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `code` VARCHAR(50) NOT NULL,
  `description` VARCHAR(255) NULL,
  -- The jurisdiction that levies it: CA for GST, CA-QC for QST, CA-ON for Ontario HST.
  `jurisdiction_id` BIGINT UNSIGNED NOT NULL,
  -- For returns: GST and HST go to CRA, QST to Revenu Quebec, PST/RST to the province.
  `tax_kind` VARCHAR(32) NOT NULL,
  `rate` DECIMAL(9, 6) NOT NULL,
  `is_compound` BOOLEAN NOT NULL,
  -- Share a registered buyer can usually claim back on purchases (ITC / ITR).
  -- 100 for GST/HST/QST, 0 for PST. Restrictions per purchase are business logic.
  `recoverable_percent` DECIMAL(9, 6) NOT NULL,
  `calculation_order` INT NOT NULL,
  `valid_from_date` DATE NOT NULL,
  `valid_to_date` DATE NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,

  UNIQUE KEY `code` (`company_id`, `code`),
  UNIQUE KEY `uq_tax_rates_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  CONSTRAINT `fk_tax_rates_jurisdiction` FOREIGN KEY (`company_id`, `jurisdiction_id`) REFERENCES `tax_jurisdictions`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `tax_groups` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `code` VARCHAR(50) NOT NULL,
  `description` VARCHAR(255) NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,

  UNIQUE KEY `code` (`company_id`, `code`),
  UNIQUE KEY `uq_tax_groups_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

-- Map `tax_rates` to `tax_groups`
CREATE TABLE `tax_group_lines` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `tax_group_id` BIGINT UNSIGNED NOT NULL,
  `tax_rate_id` BIGINT UNSIGNED NOT NULL,
  `sort_order` INT NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_tax_group_lines` (`tax_group_id`, `tax_rate_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  CONSTRAINT `fk_tax_group_lines_group` FOREIGN KEY (`company_id`, `tax_group_id`) REFERENCES `tax_groups`(`company_id`, `id`),
  CONSTRAINT `fk_tax_group_lines_rate` FOREIGN KEY (`company_id`, `tax_rate_id`) REFERENCES `tax_rates`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

-- Exactly one rule must apply to a (jurisdiction, category, date); the
-- engine rejects overlaps and gaps. tax_group_id NULL means "no tax"
-- (zero-rated or exempt), which is different from "no rule" (an error).
CREATE TABLE `tax_rules` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `jurisdiction_id` BIGINT UNSIGNED NOT NULL,
  `tax_category_id` BIGINT UNSIGNED NOT NULL,
  `tax_group_id` BIGINT UNSIGNED NULL,
  `valid_from_date` DATE NOT NULL,
  `valid_to_date` DATE NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,

  UNIQUE KEY `uq_tax_rules` (`jurisdiction_id`, `tax_category_id`, `valid_from_date`),
  KEY `ix_tax_rules_company_id` (`company_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `jurisdiction_id`) REFERENCES `tax_jurisdictions`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `tax_category_id`) REFERENCES `tax_categories`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `tax_group_id`) REFERENCES `tax_groups`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);
