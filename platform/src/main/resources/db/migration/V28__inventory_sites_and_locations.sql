-- Inventory, step 1 (docs/ARCHITECTURE.md §30.2, §30.3, §30.11): what a product needs to be stocked,
-- and where stock lives.
--
-- 1. products: type (only INVENTORY products will have stock), costing method (AVERAGE only for now),
--    a fallback unit cost in the base currency at 6 decimals, a lead time and a manual restock date
--    for the ETA. Every existing product becomes INVENTORY.
-- 2. sites: a store or a warehouse, with the address its sales are taxed at and the location its
--    sales and receipts use when a line names none.
-- 3. locations: a place in a site (stock room, floor, defective shelf). Codes are unique in the
--    company, deleted ones included, so a code alone names a place. The in-transit location
--    (no site) arrives with transfers (§30.11 step 7).

-- ---- 1. products ----

ALTER TABLE `products`
  ADD COLUMN `type` VARCHAR(20) NOT NULL DEFAULT 'INVENTORY' AFTER `name`,
  ADD COLUMN `costing_method` VARCHAR(20) NOT NULL DEFAULT 'AVERAGE' AFTER `tax_category_code`,
  ADD COLUMN `unit_cost` DECIMAL(19, 6) NULL AFTER `costing_method`,
  ADD COLUMN `lead_time_days` INT UNSIGNED NULL AFTER `unit_cost`,
  ADD COLUMN `expected_restock_date` DATE NULL AFTER `lead_time_days`,
  ADD CONSTRAINT `chk_products_type` CHECK (`type` IN ('INVENTORY', 'NON_INVENTORY', 'SERVICE')),
  ADD CONSTRAINT `chk_products_costing_method` CHECK (`costing_method` IN ('AVERAGE')),
  ADD CONSTRAINT `chk_products_unit_cost` CHECK (`unit_cost` IS NULL OR `unit_cost` >= 0),
  ADD CONSTRAINT `chk_products_lead_time_days` CHECK (`lead_time_days` IS NULL OR `lead_time_days` <= 3650);

-- ---- 2. sites ----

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
  `deleted_at` DATETIME NULL DEFAULT NULL,

  CONSTRAINT `chk_sites_kind` CHECK (`kind` IN ('STORE', 'WAREHOUSE')),
  UNIQUE KEY `uq_sites_company_code` (`company_id`, `code`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- ---- 3. locations ----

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
  `deleted_at` DATETIME NULL DEFAULT NULL,

  CONSTRAINT `chk_locations_purpose` CHECK (`purpose` IN ('STOCK', 'DISPLAY', 'DEFECTIVE', 'RECEIVING')),
  CONSTRAINT `chk_locations_negative_policy` CHECK (`negative_policy` IS NULL
    OR `negative_policy` IN ('ALLOW', 'WARN', 'BLOCK')),
  CONSTRAINT `chk_locations_sellable_purpose` CHECK (`is_sellable` = FALSE
    OR `purpose` IN ('STOCK', 'DISPLAY')),
  UNIQUE KEY `uq_locations_company_code` (`company_id`, `code`),
  KEY `ix_locations_site` (`site_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`site_id`) REFERENCES `sites`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

ALTER TABLE `sites`
  ADD CONSTRAINT `fk_sites_default_location` FOREIGN KEY (`default_location_id`) REFERENCES `locations`(`id`);
