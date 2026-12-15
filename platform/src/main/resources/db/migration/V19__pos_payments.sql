-- POS step 4d (docs/ARCHITECTURE.md §33.4, §33.5, §33.6, §33.15 step 4d): payments at the till, completing a cart
-- into a posted invoice, the customer ledger, and the unit and its conversion on invoice lines.

-- The customer ledger (§33.6), the minimal receivables: what each customer owes, entry by entry, in the company's
-- base currency (as the GL entry has it), signed: owed above zero. Every sales posting writes its INVOICE or
-- CREDIT_NOTE entry; a POS payment a PAYMENT entry applied to the invoice it paid. open_amount is what is left of an
-- entry once applied: an entry applied to another takes from both. Never deleted; open_amount moves version.
-- source_id names a document of a module sales may not know (pos) and customer_order_id one that may still move
-- (§35.9): no foreign key.
CREATE TABLE `customer_ledger_entries` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `customer_id` BIGINT UNSIGNED NOT NULL,
  `entry_date` DATE NOT NULL,
  -- INVOICE, CREDIT_NOTE, PAYMENT; DEPOSIT and REFUND come with their steps
  `entry_type` VARCHAR(32) NOT NULL,
  `amount` DECIMAL(19, 4) NOT NULL,
  `open_amount` DECIMAL(19, 4) NOT NULL,
  -- SALES_INVOICE (an invoice or credit note, posted), POS_TRANSACTION (a payment at the till)
  `source_type` VARCHAR(32) NOT NULL,
  `source_id` BIGINT UNSIGNED NOT NULL,
  `source_no` VARCHAR(50) NOT NULL,
  `customer_order_id` BIGINT UNSIGNED NULL,
  -- the entry this one was applied to when written: a payment's invoice, a credit note's invoice
  `applied_to_entry_id` BIGINT UNSIGNED NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_customer_ledger_entries_company_id_id` (`company_id`, `id`),
  KEY `ix_customer_ledger_entries_customer` (`company_id`, `customer_id`, `entry_date`),
  KEY `ix_customer_ledger_entries_source` (`company_id`, `source_type`, `source_id`),
  KEY `ix_customer_ledger_entries_applied` (`company_id`, `applied_to_entry_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `customer_id`) REFERENCES `customers`(`company_id`, `id`),
  CONSTRAINT `fk_customer_ledger_entries_applied` FOREIGN KEY (`company_id`, `applied_to_entry_id`)
    REFERENCES `customer_ledger_entries`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- Each posted invoice and credit note of today has its entry, as posting now writes it: an invoice owed in full; a
-- credit note applied to the invoice it credits (both open amounts lowered), or open below zero when it credits none.
INSERT INTO `customer_ledger_entries` (company_id, version, customer_id, entry_date, entry_type, amount,
    open_amount, source_type, source_id, source_no, created_at, created_by, updated_at, updated_by)
  SELECT company_id, 0, customer_id, invoice_date, kind, CASE WHEN kind = 'CREDIT_NOTE' THEN -base_total ELSE
    base_total END, CASE WHEN kind = 'CREDIT_NOTE' THEN -base_total ELSE base_total END, 'SALES_INVOICE', id,
    invoice_no, posted_at, posted_by, posted_at, posted_by
  FROM `posted_sales_invoices`
  ORDER BY posted_at, id;

UPDATE `customer_ledger_entries` n
  JOIN `posted_sales_invoices` p ON p.id = n.source_id AND n.source_type = 'SALES_INVOICE'
  JOIN `customer_ledger_entries` i ON i.company_id = n.company_id AND i.source_type = 'SALES_INVOICE'
    AND i.source_id = p.credited_invoice_id
  SET n.applied_to_entry_id = i.id, n.open_amount = 0
  WHERE n.entry_type = 'CREDIT_NOTE';

UPDATE `customer_ledger_entries` i
  JOIN (SELECT applied_to_entry_id, SUM(-amount) AS credited FROM `customer_ledger_entries`
        WHERE entry_type = 'CREDIT_NOTE' AND applied_to_entry_id IS NOT NULL GROUP BY applied_to_entry_id) c
    ON c.applied_to_entry_id = i.id
  SET i.open_amount = GREATEST(i.amount - c.credited, 0);

-- A payment taken at the till for a cart (§33.5), as it is taken: a split payment is several. Voided ones (before
-- the cart completes) stay, VOIDED. Never deleted. amount: what the customer handed over in that tender; the change
-- and the cash rounding are the cart's, worked out from its payments (§33.15 step 4d).
CREATE TABLE `pos_payments` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `transaction_id` BIGINT UNSIGNED NOT NULL,
  -- 1, 2, 3... per transaction
  `payment_no` INT UNSIGNED NOT NULL,
  `tender_type_id` BIGINT UNSIGNED NOT NULL,
  `amount` DECIMAL(19, 4) NOT NULL,
  -- CHEQUE: its number; CARD: the terminal's approval code
  `reference` VARCHAR(50) NULL,
  -- CHEQUE: the bank it is drawn on
  `bank` VARCHAR(100) NULL,
  -- CARD: the last 4 digits, as the terminal shows them
  `card_last4` CHAR(4) NULL,
  -- APPROVED, VOIDED
  `status` VARCHAR(32) NOT NULL,
  `employee_id` BIGINT UNSIGNED NOT NULL,
  `voided_at` DATETIME NULL,
  `voided_by_employee_id` BIGINT UNSIGNED NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_pos_payments_no` (`company_id`, `transaction_id`, `payment_no`),
  UNIQUE KEY `uq_pos_payments_company_id_id` (`company_id`, `id`),
  KEY `ix_pos_payments_tender` (`company_id`, `tender_type_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `transaction_id`) REFERENCES `pos_transactions`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `tender_type_id`) REFERENCES `tender_types`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `employee_id`) REFERENCES `employees`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `voided_by_employee_id`) REFERENCES `employees`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- What completing a cart writes on it: the receipt number (gapless, per register), when and by whom, the business
-- date of its session, the customer it was invoiced to (the store's walk-in when it named none), the invoice, the
-- tenders' GL entry, the register entry, and the money: what was kept (tenders less change), the change, and the
-- cash rounding (the rounded amount due less the exact one, §33.1).
ALTER TABLE `pos_transactions`
  ADD COLUMN `receipt_no` VARCHAR(50) NULL AFTER `status`,
  ADD COLUMN `business_date` DATE NULL AFTER `receipt_no`,
  ADD COLUMN `completed_at` DATETIME NULL AFTER `void_note`,
  ADD COLUMN `completed_by_employee_id` BIGINT UNSIGNED NULL AFTER `completed_at`,
  ADD COLUMN `invoiced_customer_id` BIGINT UNSIGNED NULL AFTER `completed_by_employee_id`,
  ADD COLUMN `invoice_id` BIGINT UNSIGNED NULL AFTER `invoiced_customer_id`,
  ADD COLUMN `journal_entry_id` BIGINT UNSIGNED NULL AFTER `invoice_id`,
  ADD COLUMN `register_entry_id` BIGINT UNSIGNED NULL AFTER `journal_entry_id`,
  ADD COLUMN `paid_amount` DECIMAL(19, 4) NULL AFTER `register_entry_id`,
  ADD COLUMN `change_given` DECIMAL(19, 4) NULL AFTER `paid_amount`,
  ADD COLUMN `cash_rounding` DECIMAL(19, 4) NULL AFTER `change_given`,
  ADD UNIQUE KEY `uq_pos_transactions_receipt_no` (`company_id`, `receipt_no`, `live_key`),
  ADD CONSTRAINT `fk_pos_transactions_completed_by` FOREIGN KEY (`company_id`, `completed_by_employee_id`)
    REFERENCES `employees`(`company_id`, `id`),
  ADD CONSTRAINT `fk_pos_transactions_invoiced_customer` FOREIGN KEY (`company_id`, `invoiced_customer_id`)
    REFERENCES `customers`(`company_id`, `id`),
  ADD CONSTRAINT `fk_pos_transactions_invoice` FOREIGN KEY (`company_id`, `invoice_id`)
    REFERENCES `posted_sales_invoices`(`company_id`, `id`),
  ADD CONSTRAINT `fk_pos_transactions_entry` FOREIGN KEY (`company_id`, `journal_entry_id`)
    REFERENCES `gl_journal_entries`(`company_id`, `id`),
  ADD CONSTRAINT `fk_pos_transactions_register_entry` FOREIGN KEY (`company_id`, `register_entry_id`)
    REFERENCES `sales_register_entries`(`company_id`, `id`);

-- An invoice line's unit and its conversion to the product's stock unit (§33.17), as the line was made: "unit_quantity
-- of the line's unit = stock_quantity of the stock unit". 1 = 1 until units with conversions (§33.15 step 6); today's
-- lines are in the stock unit.
ALTER TABLE `sales_invoice_lines`
  ADD COLUMN `unit_quantity` DECIMAL(19, 4) NULL AFTER `unit_of_measure_id`,
  ADD COLUMN `stock_quantity` DECIMAL(19, 4) NULL AFTER `unit_quantity`;
UPDATE `sales_invoice_lines` SET unit_quantity = 1, stock_quantity = 1;
ALTER TABLE `sales_invoice_lines`
  MODIFY `unit_quantity` DECIMAL(19, 4) NOT NULL,
  MODIFY `stock_quantity` DECIMAL(19, 4) NOT NULL;

ALTER TABLE `posted_sales_invoice_lines`
  ADD COLUMN `unit_quantity` DECIMAL(19, 4) NULL AFTER `unit_of_measure_id`,
  ADD COLUMN `stock_quantity` DECIMAL(19, 4) NULL AFTER `unit_quantity`;
UPDATE `posted_sales_invoice_lines` SET unit_quantity = 1, stock_quantity = 1;
ALTER TABLE `posted_sales_invoice_lines`
  MODIFY `unit_quantity` DECIMAL(19, 4) NOT NULL,
  MODIFY `stock_quantity` DECIMAL(19, 4) NOT NULL;
