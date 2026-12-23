-- Tax exemptions (docs/ARCHITECTURE.md §19.7, §33.15 step 8a): a type says which kinds of tax it takes off a
-- document (a status card: all of them; an export: all of them), and whether a certificate number is required.
-- Customers and documents keep the code, as they keep a tax category's: a type is disabled, never deleted, and its
-- code never changes.

CREATE TABLE `tax_exemption_types` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `code` VARCHAR(20) NOT NULL,
  `name` VARCHAR(255) NOT NULL,
  -- the kinds of tax it takes off (TaxApi.TaxKind)
  `exempt_gst` BOOLEAN NOT NULL,
  `exempt_hst` BOOLEAN NOT NULL,
  `exempt_qst` BOOLEAN NOT NULL,
  `exempt_pst` BOOLEAN NOT NULL,
  -- a document with this exemption can't post without its certificate number
  `number_required` BOOLEAN NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_tax_exemption_types_code` (`company_id`, `code`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- A customer's exemption on file: every new document for them takes it, while it hasn't expired.
ALTER TABLE `customers`
  ADD COLUMN `tax_exemption_code` VARCHAR(20) NULL AFTER `payment_days`,
  ADD COLUMN `tax_exemption_number` VARCHAR(50) NULL AFTER `tax_exemption_code`,
  ADD COLUMN `tax_exemption_expires` DATE NULL AFTER `tax_exemption_number`,
  ADD CONSTRAINT `fk_customers_tax_exemption` FOREIGN KEY (`company_id`, `tax_exemption_code`)
    REFERENCES `tax_exemption_types`(`company_id`, `code`);

-- A document's exemption: the type, the certificate number and whose it is (the holder; NULL: the customer).
ALTER TABLE `sales_invoices`
  ADD COLUMN `tax_exemption_code` VARCHAR(20) NULL AFTER `place_of_supply`,
  ADD COLUMN `tax_exemption_number` VARCHAR(50) NULL AFTER `tax_exemption_code`,
  ADD COLUMN `tax_exemption_holder` VARCHAR(255) NULL AFTER `tax_exemption_number`,
  ADD CONSTRAINT `fk_sales_invoices_tax_exemption` FOREIGN KEY (`company_id`, `tax_exemption_code`)
    REFERENCES `tax_exemption_types`(`company_id`, `code`);

ALTER TABLE `posted_sales_invoices`
  ADD COLUMN `tax_exemption_code` VARCHAR(20) NULL AFTER `place_of_supply`,
  ADD COLUMN `tax_exemption_number` VARCHAR(50) NULL AFTER `tax_exemption_code`,
  ADD COLUMN `tax_exemption_holder` VARCHAR(255) NULL AFTER `tax_exemption_number`,
  ADD CONSTRAINT `fk_posted_sales_invoices_tax_exemption` FOREIGN KEY (`company_id`, `tax_exemption_code`)
    REFERENCES `tax_exemption_types`(`company_id`, `code`),
  -- the exempt sales report: a period's exempt documents
  ADD KEY `ix_posted_sales_invoices_exemption` (`company_id`, `tax_exemption_code`, `invoice_date`);
