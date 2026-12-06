-- Inventory, step 3 (docs/ARCHITECTURE.md §30.8, §30.9, §30.11): the inventory setup and the inventory journal.
--
-- 1. inventory_setup: the GL accounts stock posts to and the company's negative stock policy (what a location
--    with no policy of its own follows). One live row per company; accounts may stay empty while the books are
--    set up (posting then refuses with INVENTORY_SETUP_INCOMPLETE). inventory_category_accounts: a product
--    category's own accounts, each optional (null: the setup's).
-- 2. inventory_journals and their lines: opening balances and adjustments, saved as DRAFT, posted by the "post"
--    action: numbered (IJ-000001), the stock moved through the ledger, one GL entry. A line's amount and entry
--    are written at posting.
-- live_key: 1 while the row is live, NULL once deleted (as V21).

-- ---- 1. the setup ----

CREATE TABLE `inventory_setup` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,

  `inventory_account_id` BIGINT UNSIGNED NULL,
  `cogs_account_id` BIGINT UNSIGNED NULL,
  `adjustment_account_id` BIGINT UNSIGNED NULL,
  `opening_account_id` BIGINT UNSIGNED NULL,
  `negative_policy` VARCHAR(10) NOT NULL DEFAULT 'WARN',

  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL DEFAULT NULL,

  `live_key` TINYINT GENERATED ALWAYS AS (CASE WHEN `deleted_at` IS NULL THEN 1 END) STORED,

  CONSTRAINT `chk_inventory_setup_negative_policy` CHECK (`negative_policy` IN ('ALLOW', 'WARN', 'BLOCK')),
  UNIQUE KEY `uq_inventory_setup_live` (`company_id`, `live_key`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`inventory_account_id`) REFERENCES `gl_accounts`(`id`),
  FOREIGN KEY (`cogs_account_id`) REFERENCES `gl_accounts`(`id`),
  FOREIGN KEY (`adjustment_account_id`) REFERENCES `gl_accounts`(`id`),
  FOREIGN KEY (`opening_account_id`) REFERENCES `gl_accounts`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `inventory_category_accounts` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,

  `setup_id` BIGINT UNSIGNED NOT NULL,
  `product_category_id` BIGINT UNSIGNED NOT NULL,
  `inventory_account_id` BIGINT UNSIGNED NULL,
  `cogs_account_id` BIGINT UNSIGNED NULL,
  `adjustment_account_id` BIGINT UNSIGNED NULL,

  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL DEFAULT NULL,

  `live_key` TINYINT GENERATED ALWAYS AS (CASE WHEN `deleted_at` IS NULL THEN 1 END) STORED,

  UNIQUE KEY `uq_inventory_category_accounts_live` (`setup_id`, `product_category_id`, `live_key`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`setup_id`) REFERENCES `inventory_setup`(`id`),
  FOREIGN KEY (`product_category_id`) REFERENCES `product_categories`(`id`),
  FOREIGN KEY (`inventory_account_id`) REFERENCES `gl_accounts`(`id`),
  FOREIGN KEY (`cogs_account_id`) REFERENCES `gl_accounts`(`id`),
  FOREIGN KEY (`adjustment_account_id`) REFERENCES `gl_accounts`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- ---- 2. the journal ----

CREATE TABLE `inventory_journals` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,

  `journal_no` VARCHAR(50) NULL,
  `status` VARCHAR(10) NOT NULL DEFAULT 'DRAFT',
  `posting_date` DATE NOT NULL,
  `description` VARCHAR(255) NULL,

  -- The value the posting moved (the sum of the lines' amounts), in the base currency.
  `total_value` DECIMAL(19, 4) NULL,
  `posted_at` DATETIME NULL,
  `posted_by` BIGINT UNSIGNED NULL,
  -- NULL on a posted journal that moved no value (everything at a zero cost).
  `journal_entry_id` BIGINT UNSIGNED NULL,

  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL DEFAULT NULL,

  CONSTRAINT `chk_inventory_journals_status` CHECK (`status` IN ('DRAFT', 'POSTED')),
  UNIQUE KEY `uq_inventory_journals_no` (`company_id`, `journal_no`),
  KEY `ix_inventory_journals_date` (`company_id`, `posting_date`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`posted_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`journal_entry_id`) REFERENCES `gl_journal_entries`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `inventory_journal_lines` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,

  `journal_id` BIGINT UNSIGNED NOT NULL,
  `line_no` INT UNSIGNED NOT NULL DEFAULT 0,
  -- OPENING (an opening balance: incoming, against the opening account) or ADJUSTMENT (either way, against
  -- the adjustment account).
  `line_type` VARCHAR(10) NOT NULL,
  `product_id` BIGINT UNSIGNED NOT NULL,
  `location_id` BIGINT UNSIGNED NOT NULL,
  -- Signed: above zero brings stock in.
  `quantity` DECIMAL(19, 4) NOT NULL,
  -- Incoming lines only; NULL: the location's average, else the product's fallback cost.
  `unit_cost` DECIMAL(19, 6) NULL,
  `reason_code` VARCHAR(50) NULL,

  -- Written at posting: the value moved (signed, base currency) and the ledger entry.
  `amount` DECIMAL(19, 4) NULL,
  `entry_id` BIGINT UNSIGNED NULL,

  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL DEFAULT NULL,

  CONSTRAINT `chk_inventory_journal_lines_type` CHECK (`line_type` IN ('OPENING', 'ADJUSTMENT')),
  KEY `ix_inventory_journal_lines_journal` (`journal_id`, `line_no`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`journal_id`) REFERENCES `inventory_journals`(`id`),
  FOREIGN KEY (`product_id`) REFERENCES `products`(`id`),
  FOREIGN KEY (`location_id`) REFERENCES `locations`(`id`),
  FOREIGN KEY (`entry_id`) REFERENCES `inventory_entries`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);
