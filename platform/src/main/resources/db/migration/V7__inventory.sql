-- Inventory (docs/ARCHITECTURE.md §30): sites and locations, the inventory ledger and journals.
-- sites and locations refer to each other, so the foreign key from sites to locations is added last.

CREATE TABLE `sites` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,
  `code` VARCHAR(20) NOT NULL,
  `name` VARCHAR(100) NOT NULL,
  `kind` VARCHAR(12) NOT NULL,
  `address_line1` VARCHAR(100) NULL,
  `address_line2` VARCHAR(100) NULL,
  `city` VARCHAR(50) NULL,
  `province_code` VARCHAR(3) NULL,
  `postal_code` VARCHAR(20) NULL,
  `country_code` CHAR(2) NOT NULL DEFAULT 'CA',
  -- Where a sale or receipt at this site goes when its line names no location; one of its own.
  -- NULL until the site has locations. FK added below (locations doesn't exist yet).
  `default_location_id` BIGINT UNSIGNED NULL,
  `is_enabled` BOOLEAN NOT NULL DEFAULT TRUE,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,

  UNIQUE KEY `uq_sites_company_code` (`company_id`, `code`),
  KEY `fk_sites_default_location` (`default_location_id`),
  CONSTRAINT `chk_sites_kind` CHECK (`kind` IN ('STORE', 'WAREHOUSE')),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `locations` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,
  `site_id` BIGINT UNSIGNED NOT NULL,
  `code` VARCHAR(20) NOT NULL,
  `name` VARCHAR(100) NOT NULL,
  `purpose` VARCHAR(12) NOT NULL,
  -- Counts in the site's availability (stock and floor, not defective or receiving).
  `is_sellable` BOOLEAN NOT NULL,
  -- ALLOW, WARN or BLOCK stock below zero here; NULL: the company's policy (§30.1).
  `negative_policy` VARCHAR(5) NULL,
  `is_enabled` BOOLEAN NOT NULL DEFAULT TRUE,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,

  UNIQUE KEY `uq_locations_company_code` (`company_id`, `code`),
  KEY `ix_locations_site` (`site_id`),
  CONSTRAINT `chk_locations_negative_policy` CHECK (`negative_policy` IS NULL OR `negative_policy` IN ('ALLOW', 'WARN', 'BLOCK')),
  CONSTRAINT `chk_locations_purpose` CHECK (`purpose` IN ('STOCK', 'DISPLAY', 'DEFECTIVE', 'RECEIVING')),
  CONSTRAINT `chk_locations_sellable_purpose` CHECK (`is_sellable` = FALSE OR `purpose` IN ('STOCK', 'DISPLAY')),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`site_id`) REFERENCES `sites`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `product_sites` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,
  `product_id` BIGINT UNSIGNED NOT NULL,
  `site_id` BIGINT UNSIGNED NOT NULL,
  -- PURCHASE: bought from a vendor. TRANSFER: brought from replenished_from_site_id.
  `replenishment` VARCHAR(8) NOT NULL DEFAULT 'PURCHASE',
  `replenished_from_site_id` BIGINT UNSIGNED NULL,
  -- Days to get more here: the vendor's for a purchase, the trip for a transfer. NULL: unknown.
  `lead_time_days` INT UNSIGNED NULL,
  -- The date the user was told; ignored once past.
  `expected_restock_date` DATE NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  -- 1 while the row is live, NULL once deleted, so only live rows count in the unique key.
  `live_key` TINYINT GENERATED ALWAYS AS (CASE WHEN `deleted_at` IS NULL THEN 1 END) STORED,

  UNIQUE KEY `uq_product_sites_live` (`product_id`, `site_id`, `live_key`),
  KEY `ix_product_sites_site` (`site_id`),
  KEY `ix_product_sites_from_site` (`replenished_from_site_id`),
  CONSTRAINT `chk_product_sites_lead_time_days` CHECK (`lead_time_days` IS NULL OR `lead_time_days` <= 3650),
  CONSTRAINT `chk_product_sites_replenishment` CHECK ( (`replenishment` = 'PURCHASE' AND `replenished_from_site_id` IS NULL) OR (`replenishment` = 'TRANSFER' AND `replenished_from_site_id` IS NOT NULL AND `replenished_from_site_id` <> `site_id`)),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`product_id`) REFERENCES `products`(`id`),
  FOREIGN KEY (`site_id`) REFERENCES `sites`(`id`),
  FOREIGN KEY (`replenished_from_site_id`) REFERENCES `sites`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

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
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT GENERATED ALWAYS AS (CASE WHEN `deleted_at` IS NULL THEN 1 END) STORED,

  UNIQUE KEY `uq_inventory_setup_live` (`company_id`, `live_key`),
  CONSTRAINT `chk_inventory_setup_negative_policy` CHECK (`negative_policy` IN ('ALLOW', 'WARN', 'BLOCK')),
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
  `deleted_at` DATETIME NULL,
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

CREATE TABLE `inventory_entries` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `product_id` BIGINT UNSIGNED NOT NULL,
  `location_id` BIGINT UNSIGNED NOT NULL,
  `entry_type` VARCHAR(20) NOT NULL,
  -- Signed: incoming above zero, outgoing below.
  `quantity` DECIMAL(19, 4) NOT NULL,
  `posting_date` DATE NOT NULL,
  -- The posting module's document type (e.g. inventory.journal, sales.invoice), its id, number and line.
  `source_type` VARCHAR(100) NOT NULL,
  `source_id` BIGINT UNSIGNED NULL,
  `source_no` VARCHAR(50) NULL,
  `source_line_id` BIGINT UNSIGNED NULL,
  -- A return: the outgoing entry it brings back, whose cost it reuses.
  `applies_to_entry_id` BIGINT UNSIGNED NULL,
  -- The entry took stock below zero: costed at an estimate (the average or the product's fallback).
  `costed_while_negative` BOOLEAN NOT NULL DEFAULT FALSE,
  -- Unused until lot and serial tracking (§30.12).
  `lot_no` VARCHAR(50) NULL,
  `serial_no` VARCHAR(50) NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,

  KEY `ix_inventory_entries_product` (`company_id`, `product_id`, `location_id`, `id`),
  KEY `ix_inventory_entries_location` (`company_id`, `location_id`, `id`),
  KEY `ix_inventory_entries_source` (`company_id`, `source_type`, `source_id`),
  CONSTRAINT `chk_inventory_entries_quantity` CHECK (`quantity` <> 0),
  CONSTRAINT `chk_inventory_entries_type` CHECK (`entry_type` IN ('OPENING', 'POSITIVE_ADJ', 'NEGATIVE_ADJ', 'COUNT', 'SALE', 'SALE_RETURN', 'TRANSFER_OUT', 'TRANSFER_IN')),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`product_id`) REFERENCES `products`(`id`),
  FOREIGN KEY (`location_id`) REFERENCES `locations`(`id`),
  FOREIGN KEY (`applies_to_entry_id`) REFERENCES `inventory_entries`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `inventory_balances` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `product_id` BIGINT UNSIGNED NOT NULL,
  `location_id` BIGINT UNSIGNED NOT NULL,
  `on_hand` DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
  `reserved` DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
  -- The sum of the location's value entries for the product.
  `value` DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
  -- value / on_hand while on_hand isn't zero; the last one kept at zero. NULL: never had stock.
  `average_cost` DECIMAL(19, 6) NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,

  UNIQUE KEY `uq_inventory_balances` (`product_id`, `location_id`),
  KEY `ix_inventory_balances_location` (`company_id`, `location_id`),
  CONSTRAINT `chk_inventory_balances_reserved` CHECK (`reserved` >= 0),
  CONSTRAINT `chk_inventory_balances_zero` CHECK (`on_hand` <> 0 OR `value` = 0),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`product_id`) REFERENCES `products`(`id`),
  FOREIGN KEY (`location_id`) REFERENCES `locations`(`id`)
);

CREATE TABLE `inventory_value_entries` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `entry_id` BIGINT UNSIGNED NOT NULL,
  -- DIRECT: the movement's own cost. ADJUSTMENT: the difference between what stock sold below zero was
  -- costed at and what the stock that filled it cost. REVALUATION and LANDED come later.
  `kind` VARCHAR(20) NOT NULL,
  -- Base currency, signed (what the location's value changed by), rounded to the currency's minor unit.
  `cost_amount` DECIMAL(19, 4) NOT NULL,
  `posting_date` DATE NOT NULL,
  -- The GL entry that carries it, once inventory posts to the GL (§30.9, step 3).
  `journal_entry_id` BIGINT UNSIGNED NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,

  KEY `ix_inventory_value_entries_entry` (`entry_id`),
  CONSTRAINT `chk_inventory_value_entries_kind` CHECK (`kind` IN ('DIRECT', 'ADJUSTMENT')),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`entry_id`) REFERENCES `inventory_entries`(`id`),
  FOREIGN KEY (`journal_entry_id`) REFERENCES `gl_journal_entries`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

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
  `deleted_at` DATETIME NULL,

  UNIQUE KEY `uq_inventory_journals_no` (`company_id`, `journal_no`),
  KEY `ix_inventory_journals_date` (`company_id`, `posting_date`),
  CONSTRAINT `chk_inventory_journals_status` CHECK (`status` IN ('DRAFT', 'POSTED')),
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
  `deleted_at` DATETIME NULL,

  KEY `ix_inventory_journal_lines_journal` (`journal_id`, `line_no`),
  CONSTRAINT `chk_inventory_journal_lines_type` CHECK (`line_type` IN ('OPENING', 'ADJUSTMENT')),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`journal_id`) REFERENCES `inventory_journals`(`id`),
  FOREIGN KEY (`product_id`) REFERENCES `products`(`id`),
  FOREIGN KEY (`location_id`) REFERENCES `locations`(`id`),
  FOREIGN KEY (`entry_id`) REFERENCES `inventory_entries`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

ALTER TABLE `sites`
  ADD CONSTRAINT `fk_sites_default_location` FOREIGN KEY (`default_location_id`) REFERENCES `locations`(`id`);
