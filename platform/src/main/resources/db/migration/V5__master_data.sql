-- Master data: units of measure, exchange rates, customers and items.

CREATE TABLE `units_of_measure` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,
  `code` VARCHAR(50) NOT NULL,
  `description` VARCHAR(255) NOT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NULL,
  `deleted_at` DATETIME NULL,
  `is_enabled` BOOLEAN NOT NULL DEFAULT TRUE,

  UNIQUE KEY `code` (`code`),
  CONSTRAINT `fk_units_of_measure_created_by` FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  CONSTRAINT `fk_units_of_measure_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `exchange_rates` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,
  `currency_id` BIGINT UNSIGNED NOT NULL,
  `starting_date` DATE NOT NULL,
  `rate` DECIMAL(20, 10) NOT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT GENERATED ALWAYS AS (CASE WHEN `deleted_at` IS NULL THEN 1 END) STORED,

  UNIQUE KEY `uq_exchange_rates_live` (`company_id`, `currency_id`, `starting_date`, `live_key`),
  CONSTRAINT `chk_exchange_rates_rate` CHECK (`rate` > 0),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`currency_id`) REFERENCES `currencies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `customers` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,
  `customer_no` VARCHAR(20) NOT NULL,
  `name` VARCHAR(100) NOT NULL,
  `contact_name` VARCHAR(100) NULL,
  `email` VARCHAR(254) NULL,
  `phone` VARCHAR(30) NULL,
  `address_line1` VARCHAR(100) NULL,
  `address_line2` VARCHAR(100) NULL,
  `city` VARCHAR(50) NULL,
  `province_code` VARCHAR(3) NULL,
  `postal_code` VARCHAR(20) NULL,
  `country_code` CHAR(2) NOT NULL DEFAULT 'CA',
  -- The currency the customer is billed in; the company's base currency unless set.
  `currency_id` BIGINT UNSIGNED NOT NULL,
  -- What documents to the customer are written in; NULL: the company's default language.
  `language` CHAR(2) NULL,
  -- In the company's base currency; NULL: no limit.
  `credit_limit` DECIMAL(19, 4) NULL,
  `notes` VARCHAR(2000) NULL,
  `is_enabled` BOOLEAN NOT NULL DEFAULT TRUE,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,

  UNIQUE KEY `uq_customers_company_no` (`company_id`, `customer_no`),
  KEY `ix_customers_company_name` (`company_id`, `name`),
  CONSTRAINT `chk_customers_credit_limit` CHECK (`credit_limit` IS NULL OR `credit_limit` >= 0),
  CONSTRAINT `chk_customers_language` CHECK (`language` IS NULL OR `language` IN ('fr', 'en')),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`currency_id`) REFERENCES `currencies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `product_categories` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,
  `code` VARCHAR(50) NOT NULL,
  `description` VARCHAR(255) NOT NULL,
  `is_enabled` BOOLEAN NOT NULL DEFAULT TRUE,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,

  UNIQUE KEY `uq_product_categories_company_code` (`company_id`, `code`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `products` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,
  `product_no` VARCHAR(50) NOT NULL,
  `name` VARCHAR(255) NOT NULL,
  `type` VARCHAR(20) NOT NULL DEFAULT 'INVENTORY',
  `unit_of_measure_id` BIGINT UNSIGNED NOT NULL,
  `unit_amount` DECIMAL(19, 4) NOT NULL,
  `currency_id` BIGINT UNSIGNED NOT NULL,
  `product_category_id` BIGINT UNSIGNED NOT NULL,
  `tax_category_code` VARCHAR(50) NOT NULL DEFAULT 'STANDARD',
  `costing_method` VARCHAR(20) NOT NULL DEFAULT 'AVERAGE',
  `unit_cost` DECIMAL(19, 6) NULL,
  `is_enabled` BOOLEAN NOT NULL DEFAULT TRUE,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,

  UNIQUE KEY `uq_products_company_product_no` (`company_id`, `product_no`),
  CONSTRAINT `chk_products_costing_method` CHECK (`costing_method` IN ('AVERAGE')),
  CONSTRAINT `chk_products_type` CHECK (`type` IN ('INVENTORY', 'NON_INVENTORY', 'SERVICE')),
  CONSTRAINT `chk_products_unit_cost` CHECK (`unit_cost` IS NULL OR `unit_cost` >= 0),
  CONSTRAINT `fk_products_tax_category` FOREIGN KEY (`tax_category_code`) REFERENCES `tax_categories`(`code`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`unit_of_measure_id`) REFERENCES `units_of_measure`(`id`),
  FOREIGN KEY (`currency_id`) REFERENCES `currencies`(`id`),
  FOREIGN KEY (`product_category_id`) REFERENCES `product_categories`(`id`)
);

CREATE TABLE `product_barcodes` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,
  `product_id` BIGINT UNSIGNED NOT NULL,
  -- As entered: printable ASCII; 8, 12, 13 or 14 digits are GTINs with a valid check digit.
  `barcode` VARCHAR(48) NOT NULL,
  -- GTINs padded to 14 digits (UPC-A, EAN-13 and GTIN-14 of one item match), anything else as is.
  `lookup_key` VARCHAR(48) GENERATED ALWAYS AS (CASE WHEN `barcode` REGEXP '^([0-9]{8}|[0-9]{12,14})$' THEN LPAD(`barcode`, 14, '0') ELSE `barcode` END) STORED,
  -- Units of the product one scan stands for.
  `quantity` DECIMAL(19, 4) NOT NULL DEFAULT 1.0000,
  `is_primary` BOOLEAN NOT NULL DEFAULT FALSE,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT GENERATED ALWAYS AS (CASE WHEN `deleted_at` IS NULL THEN 1 END) STORED,

  UNIQUE KEY `uq_product_barcodes_live` (`company_id`, `lookup_key`, `live_key`),
  KEY `ix_product_barcodes_product` (`product_id`, `is_primary`),
  CONSTRAINT `chk_product_barcodes_quantity` CHECK (`quantity` > 0),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`product_id`) REFERENCES `products`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);
