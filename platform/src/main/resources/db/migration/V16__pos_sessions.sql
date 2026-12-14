-- Drawer sessions (docs/ARCHITECTURE.md §33.3, §33.15 step 4b): one drawer from opening to closing, its cash
-- movements, and what was counted at its close. Written by the POS only; never changed once closed, never deleted.

-- A session of a register. At most one OPEN per register: open_key is 1 while OPEN, NULL once CLOSED.
CREATE TABLE `pos_sessions` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `register_id` BIGINT UNSIGNED NOT NULL,
  -- 1, 2, 3... per register, in the order they were opened
  `session_no` INT NOT NULL,
  -- OPEN, CLOSED
  `status` VARCHAR(32) NOT NULL,
  `open_key` TINYINT NULL,
  -- the computer it was opened on
  `workstation_id` BIGINT UNSIGNED NOT NULL,
  -- the company's day when it opened
  `business_date` DATE NOT NULL,
  `opened_at` DATETIME NOT NULL,
  `opened_by_employee_id` BIGINT UNSIGNED NOT NULL,
  -- counted at the opening (0 without a cash drawer)
  `opening_float` DECIMAL(19, 4) NOT NULL,
  -- [{"value": "20.00", "count": 5}, ...] when counted by denomination
  `opening_count` JSON NULL,
  -- what the opening float differs from what the last session left in the drawer: taken from the safe (positive)
  -- or put back in it (negative)
  `float_from_safe` DECIMAL(19, 4) NOT NULL,
  `opening_journal_entry_id` BIGINT UNSIGNED NULL,
  `closed_at` DATETIME NULL,
  `closed_by_employee_id` BIGINT UNSIGNED NULL,
  -- cash: expected, counted, over (positive) or short (negative); the cash left in the drawer for the next session
  `cash_expected` DECIMAL(19, 4) NULL,
  `cash_counted` DECIMAL(19, 4) NULL,
  `cash_over_short` DECIMAL(19, 4) NULL,
  `closing_float` DECIMAL(19, 4) NULL,
  `closing_journal_entry_id` BIGINT UNSIGNED NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_pos_sessions_register_no` (`company_id`, `register_id`, `session_no`, `live_key`),
  UNIQUE KEY `uq_pos_sessions_register_open` (`company_id`, `register_id`, `open_key`, `live_key`),
  UNIQUE KEY `uq_pos_sessions_company_id_id` (`company_id`, `id`),
  KEY `ix_pos_sessions_date` (`company_id`, `business_date`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `register_id`) REFERENCES `pos_registers`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `workstation_id`) REFERENCES `workstations`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `opened_by_employee_id`) REFERENCES `employees`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `closed_by_employee_id`) REFERENCES `employees`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `opening_journal_entry_id`) REFERENCES `gl_journal_entries`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `closing_journal_entry_id`) REFERENCES `gl_journal_entries`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- Cash in or out of an open session's drawer, and drawer openings without a sale. kind: DROP (to the safe),
-- PAID_IN, PAID_OUT, NO_SALE. amount: positive; 0 for NO_SALE.
CREATE TABLE `pos_cash_movements` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `session_id` BIGINT UNSIGNED NOT NULL,
  -- 1, 2, 3... per session
  `movement_no` INT NOT NULL,
  `kind` VARCHAR(32) NOT NULL,
  `amount` DECIMAL(19, 4) NOT NULL,
  -- PAID_OUT: the expense; PAID_IN: where the cash comes from
  `gl_account_id` BIGINT UNSIGNED NULL,
  -- PAID_OUT and NO_SALE: a reason code of that kind (§32.5)
  `reason_code` VARCHAR(20) NULL,
  `note` VARCHAR(255) NULL,
  `employee_id` BIGINT UNSIGNED NOT NULL,
  `journal_entry_id` BIGINT UNSIGNED NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_pos_cash_movements_no` (`company_id`, `session_id`, `movement_no`, `live_key`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `session_id`) REFERENCES `pos_sessions`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `gl_account_id`) REFERENCES `gl_accounts`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `employee_id`) REFERENCES `employees`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `journal_entry_id`) REFERENCES `gl_journal_entries`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- What was counted per counted tender type at a session's close (the blind count), against what was expected.
CREATE TABLE `pos_session_counts` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `session_id` BIGINT UNSIGNED NOT NULL,
  `tender_type_id` BIGINT UNSIGNED NOT NULL,
  `expected_amount` DECIMAL(19, 4) NOT NULL,
  `counted_amount` DECIMAL(19, 4) NOT NULL,
  -- counted less expected: over (positive) or short (negative)
  `over_short_amount` DECIMAL(19, 4) NOT NULL,
  -- [{"value": "20.00", "count": 5}, ...] when counted by denomination
  `count_detail` JSON NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_pos_session_counts_tender` (`company_id`, `session_id`, `tender_type_id`, `live_key`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `session_id`) REFERENCES `pos_sessions`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `tender_type_id`) REFERENCES `tender_types`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);
