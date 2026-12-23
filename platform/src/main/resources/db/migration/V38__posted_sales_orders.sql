-- Done sales orders in their own tables (docs/ARCHITECTURE.md §33.8, §35.9, §33.15 step 9b3). An order moves to
-- posted_sales_orders and posted_sales_order_lines, keeping its id and its lines' ids, when its last line posts
-- (POSTED) or when it is closed with lines left (CLOSED, their reservations released); its active rows are deleted.
-- The posted tables take the active ids: their id is not AUTO_INCREMENT. Never deleted: no deleted_at, live_key or
-- is_enabled.

CREATE TABLE `posted_sales_orders` (
  `id` BIGINT UNSIGNED PRIMARY KEY,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `order_no` VARCHAR(50) NOT NULL,
  -- POSTED (every line posted) or CLOSED (closed with lines not posted)
  `status` VARCHAR(32) NOT NULL,
  `customer_id` BIGINT UNSIGNED NOT NULL,
  `currency_id` BIGINT UNSIGNED NOT NULL,
  `order_date` DATE NOT NULL,
  `requested_date` DATE NULL,
  `place_of_supply` VARCHAR(10) NULL,
  `tax_exemption_code` VARCHAR(20) NULL,
  `tax_exemption_number` VARCHAR(50) NULL,
  `tax_exemption_holder` VARCHAR(255) NULL,
  `location_id` BIGINT UNSIGNED NOT NULL,
  `customer_reference` VARCHAR(50) NULL,
  `sales_staff_id` BIGINT UNSIGNED NULL,
  `notes` VARCHAR(2000) NULL,
  `discount_percent` DECIMAL(9, 6) NULL,
  `discount_amount` DECIMAL(19, 4) NULL,
  `discount_reason_code` VARCHAR(20) NULL,
  `subtotal` DECIMAL(19, 4) NOT NULL,
  `line_discount_total` DECIMAL(19, 4) NOT NULL,
  `order_discount_total` DECIMAL(19, 4) NOT NULL,
  `gst_amount` DECIMAL(19, 4) NOT NULL,
  `hst_amount` DECIMAL(19, 4) NOT NULL,
  `qst_amount` DECIMAL(19, 4) NOT NULL,
  `pst_amount` DECIMAL(19, 4) NOT NULL,
  `tax_total` DECIMAL(19, 4) NOT NULL,
  `total` DECIMAL(19, 4) NOT NULL,
  -- when it moved here, and by whom; a closed order's reason
  `completed_at` DATETIME NOT NULL,
  `completed_by` BIGINT UNSIGNED NOT NULL,
  `close_reason` VARCHAR(255) NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_posted_sales_orders_no` (`company_id`, `order_no`),
  UNIQUE KEY `uq_posted_sales_orders_company_id_id` (`company_id`, `id`),
  KEY `ix_posted_sales_orders_customer` (`company_id`, `customer_id`, `order_date`),
  KEY `ix_posted_sales_orders_date` (`company_id`, `order_date`),
  CONSTRAINT `fk_posted_sales_orders_location` FOREIGN KEY (`company_id`, `location_id`)
    REFERENCES `locations`(`company_id`, `id`),
  CONSTRAINT `fk_posted_sales_orders_sales_staff` FOREIGN KEY (`company_id`, `sales_staff_id`)
    REFERENCES `employees`(`company_id`, `id`),
  CONSTRAINT `fk_posted_sales_orders_tax_exemption` FOREIGN KEY (`company_id`, `tax_exemption_code`)
    REFERENCES `tax_exemption_types`(`company_id`, `code`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `customer_id`) REFERENCES `customers`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `currency_id`) REFERENCES `currencies`(`company_id`, `id`),
  FOREIGN KEY (`completed_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `posted_sales_order_lines` (
  `id` BIGINT UNSIGNED PRIMARY KEY,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `order_id` BIGINT UNSIGNED NOT NULL,
  `line_no` INT UNSIGNED NOT NULL,
  `product_id` BIGINT UNSIGNED NULL,
  `description` VARCHAR(255) NOT NULL,
  `quantity` DECIMAL(19, 4) NOT NULL,
  `unit_of_measure_id` BIGINT UNSIGNED NULL,
  `unit_quantity` DECIMAL(19, 4) NOT NULL,
  `stock_quantity` DECIMAL(19, 4) NOT NULL,
  `list_price` DECIMAL(19, 4) NULL,
  `unit_price` DECIMAL(19, 4) NOT NULL,
  `price_override_reason_code` VARCHAR(20) NULL,
  `discount_percent` DECIMAL(9, 6) NULL,
  `discount_amount` DECIMAL(19, 4) NULL,
  `discount_reason_code` VARCHAR(20) NULL,
  `order_discount_amount` DECIMAL(19, 4) NOT NULL,
  `tax_category_code` VARCHAR(50) NOT NULL,
  `line_amount` DECIMAL(19, 4) NOT NULL,
  `tax_amount` DECIMAL(19, 4) NOT NULL,
  `sales_staff_id` BIGINT UNSIGNED NULL,
  -- NULL on a line closed without posting
  `posted_invoice_id` BIGINT UNSIGNED NULL,
  `posted_invoice_line_id` BIGINT UNSIGNED NULL,
  `posted_at` DATETIME NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_posted_sales_order_lines_company_id_id` (`company_id`, `id`),
  KEY `ix_posted_sales_order_lines_order` (`order_id`, `line_no`),
  CONSTRAINT `fk_posted_sales_order_lines_order` FOREIGN KEY (`company_id`, `order_id`)
    REFERENCES `posted_sales_orders`(`company_id`, `id`),
  CONSTRAINT `fk_posted_sales_order_lines_sales_staff` FOREIGN KEY (`company_id`, `sales_staff_id`)
    REFERENCES `employees`(`company_id`, `id`),
  CONSTRAINT `fk_posted_sales_order_lines_posted_invoice` FOREIGN KEY (`company_id`, `posted_invoice_id`)
    REFERENCES `posted_sales_invoices`(`company_id`, `id`),
  CONSTRAINT `fk_posted_sales_order_lines_posted_line` FOREIGN KEY (`company_id`, `posted_invoice_line_id`)
    REFERENCES `posted_sales_invoice_lines`(`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `product_id`) REFERENCES `products`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `unit_of_measure_id`) REFERENCES `units_of_measure`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `tax_category_code`) REFERENCES `tax_categories`(`company_id`, `code`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);
