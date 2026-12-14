-- Sales invoices and credit notes move stock and post the cost of goods sold (docs/ARCHITECTURE.md §30.8, §30.11
-- step 6). One location per invoice: every inventory line leaves from (or, on a credit note, comes back to) the
-- header's location. A new invoice takes the sales setup's default location.

ALTER TABLE `sales_setup`
  ADD COLUMN `default_location_id` BIGINT UNSIGNED NULL AFTER `pst_account_id`,
  ADD FOREIGN KEY (`company_id`, `default_location_id`) REFERENCES `locations`(`company_id`, `id`);

ALTER TABLE `sales_invoices`
  ADD COLUMN `location_id` BIGINT UNSIGNED NULL AFTER `place_of_supply`,
  ADD FOREIGN KEY (`company_id`, `location_id`) REFERENCES `locations`(`company_id`, `id`);

-- credited_line_id: on a credit note of an invoice, the invoice line it credits; returned stock comes back at that
-- line's cost. return_to_stock: on a credit note, whether an inventory line brings its goods back (false: a credit
-- of money only, a price adjustment); true on invoices, where it means nothing. Written at posting:
-- inventory_entry_id, the line's stock entry, and cost_amount, its cost in the base currency (positive).
ALTER TABLE `sales_invoice_lines`
  ADD COLUMN `credited_line_id` BIGINT UNSIGNED NULL AFTER `product_id`,
  ADD COLUMN `return_to_stock` BOOLEAN NULL AFTER `credited_line_id`,
  ADD COLUMN `inventory_entry_id` BIGINT UNSIGNED NULL AFTER `sales_staff_id`,
  ADD COLUMN `cost_amount` DECIMAL(19, 4) NULL AFTER `inventory_entry_id`;
UPDATE `sales_invoice_lines` SET `return_to_stock` = TRUE;
ALTER TABLE `sales_invoice_lines`
  MODIFY `return_to_stock` BOOLEAN NOT NULL,
  ADD KEY `ix_sales_invoice_lines_credited` (`company_id`, `credited_line_id`),
  ADD CONSTRAINT `fk_sales_invoice_lines_credited` FOREIGN KEY (`company_id`, `credited_line_id`)
    REFERENCES `sales_invoice_lines`(`company_id`, `id`),
  ADD CONSTRAINT `fk_sales_invoice_lines_entry` FOREIGN KEY (`company_id`, `inventory_entry_id`)
    REFERENCES `inventory_entries`(`company_id`, `id`);
