-- Quotes at the till (docs/ARCHITECTURE.md §33.8, §33.15 step 9c): a cart marked as a quote (is_quote) is saved and
-- printed instead of paid. Saving it gives it its number, once (series QT, Q{STORE:4}{SEQ:6}, gaps allowed), and
-- the status QUOTE: it waits for any register of the company. Its sale lines keep the price they had when it was
-- saved (quoted_on), on every later save, its conversion to a sale included. It reserves nothing. Switching the
-- toggle off makes it an ordinary cart, paid and completed as any; its number stays on it.

ALTER TABLE `pos_transactions`
  ADD COLUMN `is_quote` BOOLEAN NULL AFTER `status`,
  ADD COLUMN `quote_no` VARCHAR(50) NULL AFTER `is_quote`,
  -- the last time it was saved as a quote: when, by whom, and its session's business date
  ADD COLUMN `quoted_at` DATETIME NULL AFTER `quote_no`,
  ADD COLUMN `quoted_by_employee_id` BIGINT UNSIGNED NULL AFTER `quoted_at`,
  ADD COLUMN `quoted_on` DATE NULL AFTER `quoted_by_employee_id`,
  ADD UNIQUE KEY `uq_pos_transactions_quote_no` (`company_id`, `quote_no`, `live_key`),
  ADD KEY `ix_pos_transactions_status_customer` (`company_id`, `status`, `customer_id`),
  ADD CONSTRAINT `fk_pos_transactions_quoted_by` FOREIGN KEY (`company_id`, `quoted_by_employee_id`)
    REFERENCES `employees`(`company_id`, `id`);

UPDATE `pos_transactions` SET `is_quote` = FALSE;
ALTER TABLE `pos_transactions` MODIFY `is_quote` BOOLEAN NOT NULL;

-- A sale line's price as quoted: its list price, as saved on that date, kept while its unit and its price date stay.
-- NULL: priced on every save.
ALTER TABLE `pos_transaction_lines`
  ADD COLUMN `quoted_on` DATE NULL AFTER `price_date_approved_by_employee_id`;
