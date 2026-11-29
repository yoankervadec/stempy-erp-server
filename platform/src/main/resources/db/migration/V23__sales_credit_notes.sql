-- Credit notes (docs/ARCHITECTURE.md §28.7): sales invoices of kind CREDIT_NOTE, in the same tables, with
-- positive amounts and the mirror entry. One may name the invoice it credits (credited_invoice_id): it then
-- follows that invoice's date, place and rate, and all the posted credit notes of an invoice may not credit
-- more than its total (credited_total, kept by posting). An invoice credited in full is CANCELLED.

ALTER TABLE `sales_invoices`
  ADD COLUMN `kind` VARCHAR(12) NOT NULL DEFAULT 'INVOICE' AFTER `invoice_no`,
  ADD COLUMN `credited_invoice_id` BIGINT UNSIGNED NULL AFTER `customer_id`,
  ADD COLUMN `credited_total` DECIMAL(19, 4) NOT NULL DEFAULT 0 AFTER `total`,
  DROP CHECK `chk_sales_invoices_status`,
  ADD CONSTRAINT `chk_sales_invoices_status` CHECK (`status` IN ('DRAFT', 'POSTED', 'CANCELLED')),
  ADD CONSTRAINT `chk_sales_invoices_kind` CHECK (`kind` IN ('INVOICE', 'CREDIT_NOTE')),
  -- nothing credited yet (a draft, a negative draft, a credit note), or at most the total
  ADD CONSTRAINT `chk_sales_invoices_credited` CHECK (`credited_total` = 0 OR (`credited_total` > 0 AND `credited_total` <= `total`)),
  ADD KEY `ix_sales_invoices_credited` (`company_id`, `credited_invoice_id`),
  ADD CONSTRAINT `fk_sales_invoices_credited` FOREIGN KEY (`credited_invoice_id`) REFERENCES `sales_invoices` (`id`);
