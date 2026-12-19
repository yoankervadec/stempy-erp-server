-- Sales on account, step 7b1 (docs/ARCHITECTURE.md §33.15 step 7): payments in the back office, and the
-- applications between customer ledger entries.

-- How a customer pays in the back office: a cheque, a transfer... Each posts to its own account (undeposited
-- cheques, the bank).
CREATE TABLE `payment_methods` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `code` VARCHAR(20) NOT NULL,
  `name` VARCHAR(100) NOT NULL,
  `gl_account_id` BIGINT UNSIGNED NOT NULL,
  `sort_order` INT NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_payment_methods_company_code` (`company_id`, `code`, `live_key`),
  UNIQUE KEY `uq_payment_methods_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `gl_account_id`) REFERENCES `gl_accounts`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- A payment received in the back office, posted as it is created: never a draft, never deleted; a mistake is
-- reversed. In the base currency, as the customer ledger is. created_at/by are its posting.
CREATE TABLE `sales_payments` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `payment_no` VARCHAR(50) NOT NULL,
  -- POSTED, REVERSED
  `status` VARCHAR(32) NOT NULL,
  `customer_id` BIGINT UNSIGNED NOT NULL,
  `payment_date` DATE NOT NULL,
  `payment_method_id` BIGINT UNSIGNED NOT NULL,
  `amount` DECIMAL(19, 4) NOT NULL,
  -- the cheque's number, the transfer's confirmation
  `reference` VARCHAR(50) NULL,
  `notes` VARCHAR(255) NULL,
  -- set in the posting transaction, right after the row: the entry names the payment as its source
  `journal_entry_id` BIGINT UNSIGNED NULL,
  `ledger_entry_id` BIGINT UNSIGNED NULL,
  `reversal_date` DATE NULL,
  `reversal_reason` VARCHAR(255) NULL,
  `reversal_journal_entry_id` BIGINT UNSIGNED NULL,
  `reversed_at` DATETIME NULL,
  `reversed_by` BIGINT UNSIGNED NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_sales_payments_company_no` (`company_id`, `payment_no`),
  UNIQUE KEY `uq_sales_payments_company_id_id` (`company_id`, `id`),
  KEY `ix_sales_payments_customer` (`company_id`, `customer_id`, `payment_date`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `customer_id`) REFERENCES `customers`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `payment_method_id`) REFERENCES `payment_methods`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `journal_entry_id`) REFERENCES `gl_journal_entries`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `ledger_entry_id`) REFERENCES `customer_ledger_entries`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `reversal_journal_entry_id`) REFERENCES `gl_journal_entries`(`company_id`, `id`),
  FOREIGN KEY (`reversed_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- One entry applied to another: what it settled of each (above zero; both open amounts moved toward zero by it).
-- entry_id is the one applied (a payment, a credit note, a refund), applied_to_entry_id the one it settles. An
-- application undone keeps its row, with when and by whom (unapplied_at / unapplied_by), and gives both entries
-- back what it took.
CREATE TABLE `customer_ledger_applications` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `customer_id` BIGINT UNSIGNED NOT NULL,
  `entry_id` BIGINT UNSIGNED NOT NULL,
  `applied_to_entry_id` BIGINT UNSIGNED NOT NULL,
  `amount` DECIMAL(19, 4) NOT NULL,
  `application_date` DATE NOT NULL,
  `unapplied_at` DATETIME NULL,
  `unapplied_by` BIGINT UNSIGNED NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_customer_ledger_applications_company_id_id` (`company_id`, `id`),
  KEY `ix_customer_ledger_applications_entry` (`company_id`, `entry_id`),
  KEY `ix_customer_ledger_applications_applied` (`company_id`, `applied_to_entry_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `customer_id`) REFERENCES `customers`(`company_id`, `id`),
  CONSTRAINT `fk_customer_ledger_applications_entry` FOREIGN KEY (`company_id`, `entry_id`)
    REFERENCES `customer_ledger_entries`(`company_id`, `id`),
  CONSTRAINT `fk_customer_ledger_applications_applied` FOREIGN KEY (`company_id`, `applied_to_entry_id`)
    REFERENCES `customer_ledger_entries`(`company_id`, `id`),
  FOREIGN KEY (`unapplied_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- Each application of today, from the entry that names what it was applied to when written. What an entry settled
-- is what it no longer has open, less what later entries applied to it took (a credit note's refund): entries
-- applied to one that is itself applied (refunds) have nothing applied to them, so one level is enough. An entry
-- that settled nothing (a credit note of an invoice already paid) has no application.
INSERT INTO `customer_ledger_applications` (company_id, version, customer_id, entry_id, applied_to_entry_id, amount,
    application_date, unapplied_at, unapplied_by, created_at, created_by, updated_at, updated_by)
  SELECT company_id, 0, customer_id, id, applied_to_entry_id, settled, entry_date, NULL, NULL, created_at, created_by,
    created_at, created_by
  FROM (
    SELECT x.company_id, x.customer_id, x.id, x.applied_to_entry_id, x.entry_date, x.created_at, x.created_by,
      ABS(x.amount - x.open_amount) - COALESCE((
        SELECT SUM(ABS(z.amount - z.open_amount)) FROM `customer_ledger_entries` z
        WHERE z.company_id = x.company_id AND z.applied_to_entry_id = x.id), 0) AS settled
    FROM `customer_ledger_entries` x
    WHERE x.applied_to_entry_id IS NOT NULL
  ) a
  WHERE settled > 0;
