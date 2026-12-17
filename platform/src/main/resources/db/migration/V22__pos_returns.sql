-- POS step 5a (docs/ARCHITECTURE.md §33.10, §33.15 step 5a): returns with a receipt, and refunds.

-- A credit note's line that names the invoice line it credits says what it credits (§28.7): RETURN, units of the line
-- as they were sold (its amount and taxes the server's, pro rata of what remains of the line's), or PRICE, money only
-- (its price as entered, its taxes pro rata of the line's, no stock). NULL on every other line. Existing credited lines:
-- RETURN when they brought their goods back, PRICE otherwise (no database holds anything of value, §35.7).
ALTER TABLE `sales_invoice_lines`
  ADD COLUMN `credit_kind` VARCHAR(16) NULL AFTER `credited_line_id`;
ALTER TABLE `posted_sales_invoice_lines`
  ADD COLUMN `credit_kind` VARCHAR(16) NULL AFTER `credited_line_id`;
UPDATE `sales_invoice_lines` SET credit_kind = CASE WHEN return_to_stock THEN 'RETURN' ELSE 'PRICE' END
  WHERE credited_line_id IS NOT NULL;
UPDATE `posted_sales_invoice_lines` SET credit_kind = CASE WHEN return_to_stock THEN 'RETURN' ELSE 'PRICE' END
  WHERE credited_line_id IS NOT NULL;

-- A RETURN line of a cart (line_kind RETURN) names the sale line (CartReturns refuses one without it) of a completed transaction it brings back, and the
-- location of the store's site its goods go back to (NULL: the cart's, the store's default). posted_line_id: the
-- invoice or credit note line completing the cart posted for the line, so a return finds what it credits. Sale lines
-- of the carts completed so far get their invoice's line of the same number (SalesApi.postSale numbers them so).
ALTER TABLE `pos_transaction_lines`
  ADD COLUMN `return_of_line_id` BIGINT UNSIGNED NULL AFTER `line_kind`,
  ADD COLUMN `location_id` BIGINT UNSIGNED NULL AFTER `return_of_line_id`,
  ADD COLUMN `posted_line_id` BIGINT UNSIGNED NULL AFTER `sales_staff_id`,
  ADD KEY `ix_pos_transaction_lines_return_of` (`company_id`, `return_of_line_id`),
  ADD CONSTRAINT `fk_pos_transaction_lines_return_of` FOREIGN KEY (`company_id`, `return_of_line_id`)
    REFERENCES `pos_transaction_lines`(`company_id`, `id`),
  ADD CONSTRAINT `fk_pos_transaction_lines_location` FOREIGN KEY (`company_id`, `location_id`)
    REFERENCES `locations`(`company_id`, `id`),
  ADD CONSTRAINT `fk_pos_transaction_lines_posted_line` FOREIGN KEY (`company_id`, `posted_line_id`)
    REFERENCES `posted_sales_invoice_lines`(`company_id`, `id`);
UPDATE `pos_transaction_lines` l
  JOIN `pos_transactions` t ON t.id = l.transaction_id
  JOIN `posted_sales_invoice_lines` p ON p.invoice_id = t.invoice_id AND p.line_no = l.line_no
  SET l.posted_line_id = p.id
  WHERE t.status = 'COMPLETED' AND l.deleted_at IS NULL;

-- A refund is a payment below zero (a cart whose total is below zero, §33.10). Who approved a refund on a tender type
-- the original receipts weren't paid with (pos.refund.otherTender).
ALTER TABLE `pos_payments`
  ADD COLUMN `approved_by_employee_id` BIGINT UNSIGNED NULL AFTER `employee_id`,
  ADD CONSTRAINT `fk_pos_payments_approved_by` FOREIGN KEY (`company_id`, `approved_by_employee_id`)
    REFERENCES `employees`(`company_id`, `id`);

-- No cash refund limit (decided 2026-12-16): a refund's tender is checked against the original receipts' instead.
ALTER TABLE `pos_stores` DROP COLUMN `max_cash_refund`;
