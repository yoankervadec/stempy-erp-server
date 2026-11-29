-- Sales posting setup (docs/ARCHITECTURE.md §28.6): the GL accounts a company's sales invoices post to.
-- One live row per company; the accounts may be left empty while the books are being set up (posting then
-- refuses with SALES_SETUP_INCOMPLETE). A product category may name its own revenue account.
-- live_key: 1 while the row is live, NULL once deleted, so only live rows count in the unique keys (as V17).

CREATE TABLE `sales_setup` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,

  `receivables_account_id` BIGINT UNSIGNED NULL,
  `revenue_account_id` BIGINT UNSIGNED NULL,
  `gst_account_id` BIGINT UNSIGNED NULL,
  `hst_account_id` BIGINT UNSIGNED NULL,
  `qst_account_id` BIGINT UNSIGNED NULL,
  `pst_account_id` BIGINT UNSIGNED NULL,

  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL DEFAULT NULL,

  `live_key` TINYINT GENERATED ALWAYS AS (CASE WHEN `deleted_at` IS NULL THEN 1 END) STORED,

  UNIQUE KEY `uq_sales_setup_live` (`company_id`, `live_key`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`receivables_account_id`) REFERENCES `gl_accounts`(`id`),
  FOREIGN KEY (`revenue_account_id`) REFERENCES `gl_accounts`(`id`),
  FOREIGN KEY (`gst_account_id`) REFERENCES `gl_accounts`(`id`),
  FOREIGN KEY (`hst_account_id`) REFERENCES `gl_accounts`(`id`),
  FOREIGN KEY (`qst_account_id`) REFERENCES `gl_accounts`(`id`),
  FOREIGN KEY (`pst_account_id`) REFERENCES `gl_accounts`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `sales_category_accounts` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,

  `setup_id` BIGINT UNSIGNED NOT NULL,
  `product_category_id` BIGINT UNSIGNED NOT NULL,
  `revenue_account_id` BIGINT UNSIGNED NOT NULL,

  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL DEFAULT NULL,

  `live_key` TINYINT GENERATED ALWAYS AS (CASE WHEN `deleted_at` IS NULL THEN 1 END) STORED,

  UNIQUE KEY `uq_sales_category_accounts_live` (`setup_id`, `product_category_id`, `live_key`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`setup_id`) REFERENCES `sales_setup`(`id`),
  FOREIGN KEY (`product_category_id`) REFERENCES `product_categories`(`id`),
  FOREIGN KEY (`revenue_account_id`) REFERENCES `gl_accounts`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);
