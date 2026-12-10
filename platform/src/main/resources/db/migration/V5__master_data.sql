-- Master data: units of measure, exchange rates, customers and items.

CREATE TABLE `units_of_measure` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `code` VARCHAR(50) NOT NULL,
  `description` VARCHAR(255) NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,
  `is_enabled` BOOLEAN NOT NULL,

  UNIQUE KEY `code` (`company_id`, `code`, `live_key`),
  UNIQUE KEY `uq_units_of_measure_company_id_id` (`company_id`, `id`),
  CONSTRAINT `fk_units_of_measure_company` FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  CONSTRAINT `fk_units_of_measure_created_by` FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  CONSTRAINT `fk_units_of_measure_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `exchange_rates` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `currency_id` BIGINT UNSIGNED NOT NULL,
  `starting_date` DATE NOT NULL,
  `rate` DECIMAL(20, 10) NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_exchange_rates_live` (`company_id`, `currency_id`, `starting_date`, `live_key`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `currency_id`) REFERENCES `currencies`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `customers` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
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
  `country_code` CHAR(2) NOT NULL,
  -- The currency the customer is billed in; the company's base currency unless set.
  `currency_id` BIGINT UNSIGNED NOT NULL,
  -- What documents to the customer are written in; NULL: the company's default language.
  `language` CHAR(2) NULL,
  -- In the company's base currency; NULL: no limit.
  `credit_limit` DECIMAL(19, 4) NULL,
  `notes` VARCHAR(2000) NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_customers_company_no` (`company_id`, `customer_no`, `live_key`),
  KEY `ix_customers_company_name` (`company_id`, `name`),
  UNIQUE KEY `uq_customers_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `currency_id`) REFERENCES `currencies`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `product_categories` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `code` VARCHAR(50) NOT NULL,
  `description` VARCHAR(255) NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_product_categories_company_code` (`company_id`, `code`, `live_key`),
  UNIQUE KEY `uq_product_categories_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `products` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `product_no` VARCHAR(50) NOT NULL,
  `name` VARCHAR(255) NOT NULL,
  `type` VARCHAR(32) NOT NULL,
  `unit_of_measure_id` BIGINT UNSIGNED NOT NULL,
  `unit_amount` DECIMAL(19, 4) NOT NULL,
  `currency_id` BIGINT UNSIGNED NOT NULL,
  `product_category_id` BIGINT UNSIGNED NOT NULL,
  `tax_category_code` VARCHAR(50) NOT NULL,
  `costing_method` VARCHAR(32) NOT NULL,
  `unit_cost` DECIMAL(19, 6) NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_products_company_product_no` (`company_id`, `product_no`, `live_key`),
  -- Tax categories are per company, their code unique within it: the company's own category.
  CONSTRAINT `fk_products_tax_category` FOREIGN KEY (`company_id`, `tax_category_code`)
    REFERENCES `tax_categories`(`company_id`, `code`),
  UNIQUE KEY `uq_products_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`company_id`, `unit_of_measure_id`) REFERENCES `units_of_measure`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `currency_id`) REFERENCES `currencies`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `product_category_id`) REFERENCES `product_categories`(`company_id`, `id`)
);

CREATE TABLE `product_barcodes` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `product_id` BIGINT UNSIGNED NOT NULL,
  -- As entered: printable ASCII; 8, 12, 13 or 14 digits are GTINs with a valid check digit.
  `barcode` VARCHAR(48) NOT NULL,
  -- GTINs padded to 14 digits (UPC-A, EAN-13 and GTIN-14 of one item match), anything else as is;
  -- written by the code (Barcodes.lookupKey).
  `lookup_key` VARCHAR(48) NOT NULL,
  -- Units of the product one scan stands for.
  `quantity` DECIMAL(19, 4) NOT NULL,
  `is_primary` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_product_barcodes_live` (`company_id`, `lookup_key`, `live_key`),
  KEY `ix_product_barcodes_product` (`product_id`, `is_primary`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `product_id`) REFERENCES `products`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);
