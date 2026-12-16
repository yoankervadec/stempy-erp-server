-- POS step 4e (docs/ARCHITECTURE.md §33.14, §33.15 step 4e): the receipts printed for a completed transaction.

-- Every receipt the till printed, in order: the first of a kind is the original, every later one a copy, marked
-- "COPY" on the paper. A gift receipt (no prices) is a kind of its own. Written once, never changed or deleted: the
-- electronic journal shows each reprint, who made it and on which register. Only the till prints: the back office
-- previews a receipt without recording it.
CREATE TABLE `pos_receipt_prints` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `transaction_id` BIGINT UNSIGNED NOT NULL,
  -- 1, 2, 3... per transaction, all kinds together
  `print_no` INT UNSIGNED NOT NULL,
  -- RECEIPT, GIFT
  `kind` VARCHAR(32) NOT NULL,
  -- an earlier print of the same kind exists: the paper says "COPY"
  `is_copy` BOOLEAN NOT NULL,
  -- fr, en: the language it was printed in
  `language` CHAR(2) NOT NULL,
  `register_id` BIGINT UNSIGNED NOT NULL,
  `employee_id` BIGINT UNSIGNED NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_pos_receipt_prints_no` (`company_id`, `transaction_id`, `print_no`),
  UNIQUE KEY `uq_pos_receipt_prints_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `transaction_id`) REFERENCES `pos_transactions`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `register_id`) REFERENCES `pos_registers`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `employee_id`) REFERENCES `employees`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);
