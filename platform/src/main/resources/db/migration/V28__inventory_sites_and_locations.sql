-- Inventory, step 1 (docs/ARCHITECTURE.md §30.2, §30.3, §30.11): what a product needs to be stocked,
-- and where stock lives.
--
-- 1. products: type (only INVENTORY products will have stock), costing method (AVERAGE only for now),
--    a fallback unit cost in the base currency at 6 decimals. Every existing product becomes INVENTORY.
-- 2. sites: a store or a warehouse, with the address its sales are taxed at and the location its
--    sales and receipts use when a line names none.
-- 3. locations: a place in a site (stock room, floor, defective shelf). Codes are unique in the
--    company, deleted ones included, so a code alone names a place. The in-transit location
--    (no site) arrives with transfers (§30.11 step 7).
-- 4. product_sites: how an INVENTORY product is replenished at a site (bought, or transferred from
--    another site), its lead time there and the restock date told for it: what the ETA reads (§30.6).
--    At most one live row per (product, site); a product with no row at a site has no lead time there.

-- ---- 1. products ----

ALTER TABLE `products`
  ADD COLUMN `type` VARCHAR(20) NOT NULL DEFAULT 'INVENTORY' AFTER `name`,
  ADD COLUMN `costing_method` VARCHAR(20) NOT NULL DEFAULT 'AVERAGE' AFTER `tax_category_code`,
  ADD COLUMN `unit_cost` DECIMAL(19, 6) NULL AFTER `costing_method`,
  ADD CONSTRAINT `chk_products_type` CHECK (`type` IN ('INVENTORY', 'NON_INVENTORY', 'SERVICE')),
  ADD CONSTRAINT `chk_products_costing_method` CHECK (`costing_method` IN ('AVERAGE')),
  ADD CONSTRAINT `chk_products_unit_cost` CHECK (`unit_cost` IS NULL OR `unit_cost` >= 0);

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

-- ---- 4. product_sites ----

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
  `deleted_at` DATETIME NULL DEFAULT NULL,
  -- 1 while the row is live, NULL once deleted, so only live rows count in the unique key (as V17).
  `live_key` TINYINT GENERATED ALWAYS AS (CASE WHEN `deleted_at` IS NULL THEN 1 END) STORED,

  CONSTRAINT `chk_product_sites_replenishment` CHECK (
    (`replenishment` = 'PURCHASE' AND `replenished_from_site_id` IS NULL)
    OR (`replenishment` = 'TRANSFER' AND `replenished_from_site_id` IS NOT NULL
        AND `replenished_from_site_id` <> `site_id`)),
  CONSTRAINT `chk_product_sites_lead_time_days` CHECK (`lead_time_days` IS NULL OR `lead_time_days` <= 3650),
  UNIQUE KEY `uq_product_sites_live` (`product_id`, `site_id`, `live_key`),
  KEY `ix_product_sites_site` (`site_id`),
  KEY `ix_product_sites_from_site` (`replenished_from_site_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`product_id`) REFERENCES `products`(`id`),
  FOREIGN KEY (`site_id`) REFERENCES `sites`(`id`),
  FOREIGN KEY (`replenished_from_site_id`) REFERENCES `sites`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);
