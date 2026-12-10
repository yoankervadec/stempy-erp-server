-- Inventory (docs/ARCHITECTURE.md §30): sites and locations, the inventory ledger and journals.
-- sites and locations refer to each other, so the foreign key from sites to locations is added last.

CREATE TABLE `sites` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `code` VARCHAR(20) NOT NULL,
  `name` VARCHAR(100) NOT NULL,
  `kind` VARCHAR(32) NOT NULL,
  `address_line1` VARCHAR(100) NULL,
  `address_line2` VARCHAR(100) NULL,
  `city` VARCHAR(50) NULL,
  `province_code` VARCHAR(3) NULL,
  `postal_code` VARCHAR(20) NULL,
  `country_code` CHAR(2) NOT NULL,
  -- Where a sale or receipt at this site goes when its line names no location; one of its own.
  -- NULL until the site has locations. FK added below (locations doesn't exist yet).
  `default_location_id` BIGINT UNSIGNED NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_sites_company_code` (`company_id`, `code`, `live_key`),
  KEY `fk_sites_default_location` (`company_id`, `default_location_id`),
  UNIQUE KEY `uq_sites_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `locations` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `site_id` BIGINT UNSIGNED NOT NULL,
  `code` VARCHAR(20) NOT NULL,
  `name` VARCHAR(100) NOT NULL,
  `purpose` VARCHAR(32) NOT NULL,
  -- Counts in the site's availability (stock and floor, not defective or receiving).
  `is_sellable` BOOLEAN NOT NULL,
  -- ALLOW, WARN or BLOCK stock below zero here; NULL: the company's policy (§30.1).
  `negative_policy` VARCHAR(32) NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_locations_company_code` (`company_id`, `code`, `live_key`),
  KEY `ix_locations_site` (`company_id`, `site_id`),
  UNIQUE KEY `uq_locations_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `site_id`) REFERENCES `sites`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `product_sites` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `product_id` BIGINT UNSIGNED NOT NULL,
  `site_id` BIGINT UNSIGNED NOT NULL,
  -- PURCHASE: bought from a vendor. TRANSFER: brought from replenished_from_site_id.
  `replenishment` VARCHAR(32) NOT NULL,
  `replenished_from_site_id` BIGINT UNSIGNED NULL,
  -- Days to get more here: the vendor's for a purchase, the trip for a transfer. NULL: unknown.
  `lead_time_days` INT UNSIGNED NULL,
  -- The date the user was told; ignored once past.
  `expected_restock_date` DATE NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_product_sites_live` (`product_id`, `site_id`, `live_key`),
  KEY `ix_product_sites_site` (`company_id`, `site_id`),
  KEY `ix_product_sites_from_site` (`company_id`, `replenished_from_site_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `product_id`) REFERENCES `products`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `site_id`) REFERENCES `sites`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `replenished_from_site_id`) REFERENCES `sites`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `inventory_setup` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `inventory_account_id` BIGINT UNSIGNED NULL,
  `cogs_account_id` BIGINT UNSIGNED NULL,
  `adjustment_account_id` BIGINT UNSIGNED NULL,
  `opening_account_id` BIGINT UNSIGNED NULL,
  `negative_policy` VARCHAR(32) NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_inventory_setup_live` (`company_id`, `live_key`),
  UNIQUE KEY `uq_inventory_setup_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `inventory_account_id`) REFERENCES `gl_accounts`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `cogs_account_id`) REFERENCES `gl_accounts`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `adjustment_account_id`) REFERENCES `gl_accounts`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `opening_account_id`) REFERENCES `gl_accounts`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `inventory_category_accounts` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `setup_id` BIGINT UNSIGNED NOT NULL,
  `product_category_id` BIGINT UNSIGNED NOT NULL,
  `inventory_account_id` BIGINT UNSIGNED NULL,
  `cogs_account_id` BIGINT UNSIGNED NULL,
  `adjustment_account_id` BIGINT UNSIGNED NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_inventory_category_accounts_live` (`setup_id`, `product_category_id`, `live_key`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `setup_id`) REFERENCES `inventory_setup`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `product_category_id`) REFERENCES `product_categories`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `inventory_account_id`) REFERENCES `gl_accounts`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `cogs_account_id`) REFERENCES `gl_accounts`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `adjustment_account_id`) REFERENCES `gl_accounts`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `inventory_entries` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `product_id` BIGINT UNSIGNED NOT NULL,
  `location_id` BIGINT UNSIGNED NOT NULL,
  `entry_type` VARCHAR(32) NOT NULL,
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
  `costed_while_negative` BOOLEAN NOT NULL,
  -- Unused until lot and serial tracking (§30.12).
  `lot_no` VARCHAR(50) NULL,
  `serial_no` VARCHAR(50) NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,

  KEY `ix_inventory_entries_product` (`company_id`, `product_id`, `location_id`, `id`),
  KEY `ix_inventory_entries_location` (`company_id`, `location_id`, `id`),
  KEY `ix_inventory_entries_source` (`company_id`, `source_type`, `source_id`),
  UNIQUE KEY `uq_inventory_entries_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `product_id`) REFERENCES `products`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `location_id`) REFERENCES `locations`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `applies_to_entry_id`) REFERENCES `inventory_entries`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `inventory_balances` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `product_id` BIGINT UNSIGNED NOT NULL,
  `location_id` BIGINT UNSIGNED NOT NULL,
  `on_hand` DECIMAL(19, 4) NOT NULL,
  `reserved` DECIMAL(19, 4) NOT NULL,
  -- The sum of the location's value entries for the product.
  `value` DECIMAL(19, 4) NOT NULL,
  -- value / on_hand while on_hand isn't zero; the last one kept at zero. NULL: never had stock.
  `average_cost` DECIMAL(19, 6) NULL,
  `version` INT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  -- created_by: whose posting first moved the product at the location.
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_inventory_balances` (`product_id`, `location_id`),
  KEY `ix_inventory_balances_location` (`company_id`, `location_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `product_id`) REFERENCES `products`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `location_id`) REFERENCES `locations`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `inventory_value_entries` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `entry_id` BIGINT UNSIGNED NOT NULL,
  -- DIRECT: the movement's own cost. ADJUSTMENT: the difference between what stock sold below zero was
  -- costed at and what the stock that filled it cost. REVALUATION and LANDED come later.
  `kind` VARCHAR(32) NOT NULL,
  -- Base currency, signed (what the location's value changed by), rounded to the currency's minor unit.
  `cost_amount` DECIMAL(19, 4) NOT NULL,
  `posting_date` DATE NOT NULL,
  -- The GL entry that carries it, once inventory posts to the GL (§30.9, step 3).
  `journal_entry_id` BIGINT UNSIGNED NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,

  KEY `ix_inventory_value_entries_entry` (`company_id`, `entry_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `entry_id`) REFERENCES `inventory_entries`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `journal_entry_id`) REFERENCES `gl_journal_entries`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `inventory_journals` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `journal_no` VARCHAR(50) NULL,
  `status` VARCHAR(32) NOT NULL,
  `posting_date` DATE NOT NULL,
  `description` VARCHAR(255) NULL,
  -- The value the posting moved (the sum of the lines' amounts), in the base currency.
  `total_value` DECIMAL(19, 4) NULL,
  `posted_at` DATETIME NULL,
  `posted_by` BIGINT UNSIGNED NULL,
  -- NULL on a posted journal that moved no value (everything at a zero cost).
  `journal_entry_id` BIGINT UNSIGNED NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_inventory_journals_no` (`company_id`, `journal_no`, `live_key`),
  KEY `ix_inventory_journals_date` (`company_id`, `posting_date`),
  UNIQUE KEY `uq_inventory_journals_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`posted_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`company_id`, `journal_entry_id`) REFERENCES `gl_journal_entries`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `inventory_journal_lines` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `journal_id` BIGINT UNSIGNED NOT NULL,
  `line_no` INT UNSIGNED NOT NULL,
  -- OPENING (an opening balance: incoming, against the opening account) or ADJUSTMENT (either way, against
  -- the adjustment account).
  `line_type` VARCHAR(32) NOT NULL,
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
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  KEY `ix_inventory_journal_lines_journal` (`journal_id`, `line_no`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `journal_id`) REFERENCES `inventory_journals`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `product_id`) REFERENCES `products`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `location_id`) REFERENCES `locations`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `entry_id`) REFERENCES `inventory_entries`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

ALTER TABLE `sites`
  ADD CONSTRAINT `fk_sites_default_location` FOREIGN KEY (`company_id`, `default_location_id`) REFERENCES `locations`(`company_id`, `id`);
