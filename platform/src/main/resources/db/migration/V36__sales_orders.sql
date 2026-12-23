-- Back-office sales orders (docs/ARCHITECTURE.md §33.8, §33.15 step 9b1): a customer, one source location, lines
-- priced as an invoice's (§32.5), reserved there when saved (InventoryApi.demand, §30.5). Numbered SO-{SEQ:6} when
-- created. The amounts are computed as a draft invoice's, in the order's currency. Posting (9b2) makes an invoice
-- of the lines that leave, each line whole.

CREATE TABLE `sales_orders` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `order_no` VARCHAR(50) NOT NULL,
  `status` VARCHAR(32) NOT NULL,
  `customer_id` BIGINT UNSIGNED NOT NULL,
  `currency_id` BIGINT UNSIGNED NOT NULL,
  -- the order's date: its lines' prices, its taxes, its place in the reservation queue (with created_at)
  `order_date` DATE NOT NULL,
  -- when the customer expects the goods; informative
  `requested_date` DATE NULL,
  `place_of_supply` VARCHAR(10) NULL,
  `tax_exemption_code` VARCHAR(20) NULL,
  `tax_exemption_number` VARCHAR(50) NULL,
  `tax_exemption_holder` VARCHAR(255) NULL,
  -- the source location: every inventory line reserves and leaves there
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
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_sales_orders_no` (`company_id`, `order_no`, `live_key`),
  UNIQUE KEY `uq_sales_orders_company_id_id` (`company_id`, `id`),
  KEY `ix_sales_orders_customer` (`company_id`, `customer_id`, `order_date`),
  KEY `ix_sales_orders_date` (`company_id`, `order_date`),
  CONSTRAINT `fk_sales_orders_location` FOREIGN KEY (`company_id`, `location_id`)
    REFERENCES `locations`(`company_id`, `id`),
  CONSTRAINT `fk_sales_orders_sales_staff` FOREIGN KEY (`company_id`, `sales_staff_id`)
    REFERENCES `employees`(`company_id`, `id`),
  CONSTRAINT `fk_sales_orders_tax_exemption` FOREIGN KEY (`company_id`, `tax_exemption_code`)
    REFERENCES `tax_exemption_types`(`company_id`, `code`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `customer_id`) REFERENCES `customers`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `currency_id`) REFERENCES `currencies`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- A line as an invoice line is (§28.3, §33.17): a product or free text, in a sellable unit with its conversion to
-- the stock unit as when the line was made, priced and discounted as §32.5. An inventory line wants
-- quantity x stock_quantity / unit_quantity of the stock unit at the order's location.
CREATE TABLE `sales_order_lines` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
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
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_sales_order_lines_company_id_id` (`company_id`, `id`),
  KEY `ix_sales_order_lines_order` (`order_id`, `line_no`),
  CONSTRAINT `fk_sales_order_lines_order` FOREIGN KEY (`company_id`, `order_id`)
    REFERENCES `sales_orders`(`company_id`, `id`),
  CONSTRAINT `fk_sales_order_lines_sales_staff` FOREIGN KEY (`company_id`, `sales_staff_id`)
    REFERENCES `employees`(`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `product_id`) REFERENCES `products`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `unit_of_measure_id`) REFERENCES `units_of_measure`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `tax_category_code`) REFERENCES `tax_categories`(`company_id`, `code`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);
