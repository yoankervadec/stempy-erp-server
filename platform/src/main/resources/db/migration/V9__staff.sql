-- Staff (docs/ARCHITECTURE.md §37): commission plans, POS roles and employees. Employees are people: a staff ID
-- and PIN for the POS, one POS role, a home store and other stores they may work at, and optionally the user
-- account of the same person. Sales allocate to them (sales_staff_id, V10__sales.sql).

CREATE TABLE `commission_plans` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `code` VARCHAR(20) NOT NULL,
  `name` VARCHAR(255) NOT NULL,
  `basis` VARCHAR(32) NOT NULL,
  `earned_on` VARCHAR(32) NOT NULL,
  -- for what no line below names
  `default_rate_percent` DECIMAL(9, 6) NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_commission_plans_live` (`company_id`, `code`, `live_key`),
  UNIQUE KEY `uq_commission_plans_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- a rate for a product category or for one product (the product's wins over its category's)
CREATE TABLE `commission_plan_rates` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `plan_id` BIGINT UNSIGNED NOT NULL,
  `product_category_id` BIGINT UNSIGNED NULL,
  `product_id` BIGINT UNSIGNED NULL,
  `rate_percent` DECIMAL(9, 6) NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_commission_plan_rates_category` (`plan_id`, `product_category_id`, `live_key`),
  UNIQUE KEY `uq_commission_plan_rates_product` (`plan_id`, `product_id`, `live_key`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `plan_id`) REFERENCES `commission_plans`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `product_category_id`) REFERENCES `product_categories`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `product_id`) REFERENCES `products`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- What an employee may do in the POS. Unlike roles (user roles, the back office's), they grant only pos.*
-- permissions.
CREATE TABLE `pos_roles` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `code` VARCHAR(50) NOT NULL,
  `name` VARCHAR(255) NOT NULL,
  -- Every POS permission the code declares, including ones added by later releases.
  `all_permissions` BOOLEAN NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_pos_roles_company_code` (`company_id`, `code`, `live_key`),
  UNIQUE KEY `uq_pos_roles_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `pos_role_permissions` (
  `pos_role_id` BIGINT UNSIGNED NOT NULL,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `permission` VARCHAR(150) NOT NULL,
  -- A POS role's permissions are replaced whole on each save: who saved last, and when.
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,

  PRIMARY KEY (`pos_role_id`, `permission`),
  KEY `ix_pos_role_permissions_company_role` (`company_id`, `pos_role_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  CONSTRAINT `fk_pos_role_permissions_role` FOREIGN KEY (`company_id`, `pos_role_id`)
    REFERENCES `pos_roles`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `employees` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  -- the staff ID, typed or scanned at the till (a badge)
  `employee_no` VARCHAR(20) NOT NULL,
  `name` VARCHAR(255) NOT NULL,
  -- the same person's user account, if they have one: at most one live employee per user in a company
  `user_id` BIGINT UNSIGNED NULL,
  -- NULL: no POS
  `pos_role_id` BIGINT UNSIGNED NULL,
  -- a STORE site
  `home_site_id` BIGINT UNSIGNED NOT NULL,
  `commission_plan_id` BIGINT UNSIGNED NULL,
  -- Hashed as passwords are; never leaves the server. Written only by the PIN actions.
  `pin_hash` VARCHAR(255) NULL,
  `pin_set_at` DATETIME NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_employees_company_no` (`company_id`, `employee_no`, `live_key`),
  UNIQUE KEY `uq_employees_company_user` (`company_id`, `user_id`, `live_key`),
  UNIQUE KEY `uq_employees_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`user_id`) REFERENCES `users`(`id`),
  FOREIGN KEY (`company_id`, `pos_role_id`) REFERENCES `pos_roles`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `home_site_id`) REFERENCES `sites`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `commission_plan_id`) REFERENCES `commission_plans`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- An employee's lines: the other stores they may work at (the home store is not listed).
CREATE TABLE `employee_sites` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `employee_id` BIGINT UNSIGNED NOT NULL,
  `site_id` BIGINT UNSIGNED NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_employee_sites_site` (`employee_id`, `site_id`, `live_key`),
  KEY `ix_employee_sites_employee` (`company_id`, `employee_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `employee_id`) REFERENCES `employees`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `site_id`) REFERENCES `sites`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- A POS session's employee (user_sessions, V1).
ALTER TABLE `user_sessions`
  ADD CONSTRAINT `fk_user_sessions_employee` FOREIGN KEY (`pos_company_id`, `employee_id`)
    REFERENCES `employees`(`company_id`, `id`);
