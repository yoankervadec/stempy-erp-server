-- General ledger: accounts, dimensions, fiscal years and periods, journal entries.

CREATE TABLE `gl_accounts` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  -- Free text, unique in the company; sorted as text, so keep a fixed width.
  `account_no` VARCHAR(20) NOT NULL,
  `name` VARCHAR(100) NOT NULL,
  `description` VARCHAR(255) NULL,
  -- Normal balance: debit for ASSET and EXPENSE, credit for the others.
  `account_type` VARCHAR(32) NOT NULL,
  -- A heading account of the same company, for grouping in reports.
  `parent_id` BIGINT UNSIGNED NULL,
  -- A heading groups accounts and never takes postings.
  `is_heading` BOOLEAN NOT NULL,
  -- FALSE for control accounts (receivables, payables, tax): only the module
  -- that owns them posts there, never a manual journal entry.
  `manual_posting` BOOLEAN NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_gl_accounts_company_no` (`company_id`, `account_no`, `live_key`),
  KEY `ix_gl_accounts_parent` (`company_id`, `parent_id`),
  UNIQUE KEY `uq_gl_accounts_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `parent_id`) REFERENCES `gl_accounts`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `gl_dimensions` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `code` VARCHAR(20) NOT NULL,
  `name` VARCHAR(100) NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_gl_dimensions_company_code` (`company_id`, `code`, `live_key`),
  UNIQUE KEY `uq_gl_dimensions_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `gl_dimension_values` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `dimension_id` BIGINT UNSIGNED NOT NULL,
  `code` VARCHAR(50) NOT NULL,
  `name` VARCHAR(100) NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_gl_dimension_values_code` (`dimension_id`, `code`, `live_key`),
  KEY `ix_gl_dimension_values_company` (`company_id`),
  UNIQUE KEY `uq_gl_dimension_values_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `dimension_id`) REFERENCES `gl_dimensions`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- Per account: a dimension every line must carry (REQUIRED) or may not carry
-- (NOT_ALLOWED). No row: optional. Replaced as a whole with the account
-- (PUT /gl/accounts/{id}/dimension-rules), checked at posting.
CREATE TABLE `gl_account_dimension_rules` (
  -- The account's company, repeated (docs/ARCHITECTURE.md §35.3).
  `company_id` BIGINT UNSIGNED NOT NULL,
  `account_id` BIGINT UNSIGNED NOT NULL,
  `dimension_id` BIGINT UNSIGNED NOT NULL,
  `rule_type` VARCHAR(32) NOT NULL,
  -- The account's rules are replaced whole on each save: who saved last, and when.
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,

  PRIMARY KEY (`account_id`, `dimension_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `account_id`) REFERENCES `gl_accounts`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `dimension_id`) REFERENCES `gl_dimensions`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

-- A combination of (dimension, value) pairs, one value per dimension. Created
-- on first use (INSERT IGNORE on the hash, in a short transaction of its own),
-- never changed or deleted.
CREATE TABLE `gl_dimension_sets` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  -- SHA-256 (hex) of the sorted pairs 'dimensionId=valueId;...'.
  `set_hash` CHAR(64) NOT NULL,
  -- created_by: whose posting first used the set.
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_gl_dimension_sets_hash` (`company_id`, `set_hash`),
  UNIQUE KEY `uq_gl_dimension_sets_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `gl_dimension_set_entries` (
  -- The set's company, repeated (docs/ARCHITECTURE.md §35.3).
  `company_id` BIGINT UNSIGNED NOT NULL,
  `set_id` BIGINT UNSIGNED NOT NULL,
  `dimension_id` BIGINT UNSIGNED NOT NULL,
  `value_id` BIGINT UNSIGNED NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,

  PRIMARY KEY (`set_id`, `dimension_id`),
  KEY `ix_gl_dimension_set_entries_value` (`value_id`, `set_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `set_id`) REFERENCES `gl_dimension_sets`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `dimension_id`) REFERENCES `gl_dimensions`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `value_id`) REFERENCES `gl_dimension_values`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `gl_fiscal_years` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `start_date` DATE NOT NULL,
  `end_date` DATE NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_gl_fiscal_years_start` (`company_id`, `start_date`),
  UNIQUE KEY `uq_gl_fiscal_years_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `gl_periods` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `fiscal_year_id` BIGINT UNSIGNED NOT NULL,
  `period_no` TINYINT UNSIGNED NOT NULL,
  `start_date` DATE NOT NULL,
  `end_date` DATE NOT NULL,
  -- Posting locks the period FOR SHARE; closing and reopening FOR UPDATE.
  `status` VARCHAR(32) NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  -- The last close or reopen (the audit log keeps every one).
  `status_changed_at` DATETIME NULL,
  `status_changed_by` BIGINT UNSIGNED NULL,
  -- created_by: who created the fiscal year.
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_gl_periods_start` (`company_id`, `start_date`),
  UNIQUE KEY `uq_gl_periods_year_no` (`fiscal_year_id`, `period_no`),
  KEY `ix_gl_periods_dates` (`company_id`, `end_date`),
  UNIQUE KEY `uq_gl_periods_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `fiscal_year_id`) REFERENCES `gl_fiscal_years`(`company_id`, `id`),
  FOREIGN KEY (`status_changed_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `gl_journal_entries` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `entry_no` VARCHAR(50) NOT NULL,
  `posting_date` DATE NOT NULL,
  `period_id` BIGINT UNSIGNED NOT NULL,
  `description` VARCHAR(255) NOT NULL,
  -- MANUAL, or the posting module's document type (e.g. sales.invoice) with
  -- that document's id and number.
  `source_type` VARCHAR(100) NOT NULL,
  `source_id` BIGINT UNSIGNED NULL,
  `source_no` VARCHAR(50) NULL,
  `reversal_of_id` BIGINT UNSIGNED NULL,
  `reversed_by_id` BIGINT UNSIGNED NULL,
  `currency_code` CHAR(3) NOT NULL,
  -- Sum of the debits (= sum of the credits).
  `total` DECIMAL(19, 4) NOT NULL,
  -- Posted when created, by whom (postedAt and postedBy in the API).
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_gl_journal_entries_no` (`company_id`, `entry_no`),
  UNIQUE KEY `uq_gl_journal_entries_reversal_of` (`reversal_of_id`),
  UNIQUE KEY `uq_gl_journal_entries_reversed_by` (`reversed_by_id`),
  KEY `ix_gl_journal_entries_date` (`company_id`, `posting_date`),
  KEY `ix_gl_journal_entries_source` (`company_id`, `source_type`, `source_id`),
  UNIQUE KEY `uq_gl_journal_entries_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `period_id`) REFERENCES `gl_periods`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `reversal_of_id`) REFERENCES `gl_journal_entries`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `reversed_by_id`) REFERENCES `gl_journal_entries`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `gl_journal_lines` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `entry_id` BIGINT UNSIGNED NOT NULL,
  `line_no` INT UNSIGNED NOT NULL,
  -- Copied from the entry, for the report index below.
  `company_id` BIGINT UNSIGNED NOT NULL,
  `posting_date` DATE NOT NULL,
  `account_id` BIGINT UNSIGNED NOT NULL,
  `debit` DECIMAL(19, 4) NOT NULL,
  `credit` DECIMAL(19, 4) NOT NULL,
  `description` VARCHAR(255) NULL,
  -- NULL: no dimensions.
  `dimension_set_id` BIGINT UNSIGNED NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_gl_journal_lines_no` (`entry_id`, `line_no`),
  KEY `ix_gl_journal_lines_account` (`company_id`, `account_id`, `posting_date`),
  FOREIGN KEY (`company_id`, `entry_id`) REFERENCES `gl_journal_entries`(`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `account_id`) REFERENCES `gl_accounts`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `dimension_set_id`) REFERENCES `gl_dimension_sets`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);
