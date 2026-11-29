-- Sales invoices (docs/ARCHITECTURE.md §28.2 to §28.5): a header and its lines, saved as a DRAFT on the
-- document routes and posted by the "post" action. Amounts are in the invoice's currency (currency_id),
-- DECIMAL(19, 4) like every amount (V1). The posting columns (number, rate, bill-to copy, journal entry)
-- stay NULL on a draft. Drafts have no number: the unique key ignores their NULLs.

CREATE TABLE `sales_invoices` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,

  `invoice_no` VARCHAR(50) NULL,
  `status` VARCHAR(10) NOT NULL DEFAULT 'DRAFT',
  `customer_id` BIGINT UNSIGNED NOT NULL,
  `currency_id` BIGINT UNSIGNED NOT NULL,
  `invoice_date` DATE NOT NULL,
  `due_date` DATE NOT NULL,
  `place_of_supply` VARCHAR(10) NULL,
  `customer_reference` VARCHAR(50) NULL,
  `notes` VARCHAR(2000) NULL,

  `subtotal` DECIMAL(19, 4) NOT NULL DEFAULT 0,
  `gst_amount` DECIMAL(19, 4) NOT NULL DEFAULT 0,
  `hst_amount` DECIMAL(19, 4) NOT NULL DEFAULT 0,
  `qst_amount` DECIMAL(19, 4) NOT NULL DEFAULT 0,
  `pst_amount` DECIMAL(19, 4) NOT NULL DEFAULT 0,
  `tax_total` DECIMAL(19, 4) NOT NULL DEFAULT 0,
  `total` DECIMAL(19, 4) NOT NULL DEFAULT 0,

  `exchange_rate` DECIMAL(20, 10) NULL,
  `bill_to_name` VARCHAR(100) NULL,
  `bill_to_address_line1` VARCHAR(100) NULL,
  `bill_to_address_line2` VARCHAR(100) NULL,
  `bill_to_city` VARCHAR(50) NULL,
  `bill_to_province_code` VARCHAR(3) NULL,
  `bill_to_postal_code` VARCHAR(20) NULL,
  `bill_to_country_code` CHAR(2) NULL,
  `posted_at` DATETIME NULL,
  `posted_by` BIGINT UNSIGNED NULL,
  `journal_entry_id` BIGINT UNSIGNED NULL,

  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL DEFAULT NULL,

  CONSTRAINT `chk_sales_invoices_status` CHECK (`status` IN ('DRAFT', 'POSTED')),
  CONSTRAINT `chk_sales_invoices_dates` CHECK (`due_date` >= `invoice_date`),
  UNIQUE KEY `uq_sales_invoices_no` (`company_id`, `invoice_no`),
  KEY `ix_sales_invoices_customer` (`company_id`, `customer_id`, `invoice_date`),
  KEY `ix_sales_invoices_date` (`company_id`, `invoice_date`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`customer_id`) REFERENCES `customers`(`id`),
  FOREIGN KEY (`currency_id`) REFERENCES `currencies`(`id`),
  FOREIGN KEY (`posted_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`journal_entry_id`) REFERENCES `gl_journal_entries`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `sales_invoice_lines` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,

  `invoice_id` BIGINT UNSIGNED NOT NULL,
  `line_no` INT UNSIGNED NOT NULL DEFAULT 0,
  `product_id` BIGINT UNSIGNED NULL,
  `description` VARCHAR(255) NOT NULL,
  `quantity` DECIMAL(19, 4) NOT NULL,
  `unit_of_measure_id` BIGINT UNSIGNED NULL,
  `unit_price` DECIMAL(19, 4) NOT NULL,
  `tax_category_code` VARCHAR(50) NOT NULL,
  `line_amount` DECIMAL(19, 4) NOT NULL DEFAULT 0,
  `tax_amount` DECIMAL(19, 4) NOT NULL DEFAULT 0,

  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL DEFAULT NULL,

  KEY `ix_sales_invoice_lines_invoice` (`invoice_id`, `line_no`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`invoice_id`) REFERENCES `sales_invoices`(`id`),
  FOREIGN KEY (`product_id`) REFERENCES `products`(`id`),
  FOREIGN KEY (`unit_of_measure_id`) REFERENCES `units_of_measure`(`id`),
  FOREIGN KEY (`tax_category_code`) REFERENCES `tax_categories`(`code`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- Written once, at posting (§28.5): each line's taxes per rate, as TaxApi applied them (§19's snapshot),
-- so a later rate change never alters an issued invoice. Never updated.
CREATE TABLE `sales_invoice_line_taxes` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `line_id` BIGINT UNSIGNED NOT NULL,
  `rate_code` VARCHAR(50) NOT NULL,
  `description` VARCHAR(255) NULL,
  `tax_kind` VARCHAR(10) NOT NULL,
  `percent` DECIMAL(9, 6) NOT NULL,
  `is_compound` BOOLEAN NOT NULL,
  `recoverable_percent` DECIMAL(9, 6) NOT NULL,
  `base` DECIMAL(19, 4) NOT NULL,
  `tax` DECIMAL(19, 4) NOT NULL,
  `recoverable` DECIMAL(19, 4) NOT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,

  KEY `ix_sales_invoice_line_taxes_line` (`line_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`line_id`) REFERENCES `sales_invoice_lines`(`id`)
);
