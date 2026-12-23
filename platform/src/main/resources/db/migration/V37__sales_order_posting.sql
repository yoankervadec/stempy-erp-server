-- Posting a sales order (docs/ARCHITECTURE.md §33.8, §33.15 step 9b2): each posting is an invoice of whole lines,
-- a line posts or doesn't. A posted line keeps the invoice and the invoice line it posted to, and when.

ALTER TABLE `sales_order_lines`
  ADD COLUMN `posted_invoice_id` BIGINT UNSIGNED NULL AFTER `sales_staff_id`,
  ADD COLUMN `posted_invoice_line_id` BIGINT UNSIGNED NULL AFTER `posted_invoice_id`,
  ADD COLUMN `posted_at` DATETIME NULL AFTER `posted_invoice_line_id`,
  ADD CONSTRAINT `fk_sales_order_lines_posted_invoice` FOREIGN KEY (`company_id`, `posted_invoice_id`)
    REFERENCES `posted_sales_invoices`(`company_id`, `id`),
  ADD CONSTRAINT `fk_sales_order_lines_posted_line` FOREIGN KEY (`company_id`, `posted_invoice_line_id`)
    REFERENCES `posted_sales_invoice_lines`(`company_id`, `id`);
