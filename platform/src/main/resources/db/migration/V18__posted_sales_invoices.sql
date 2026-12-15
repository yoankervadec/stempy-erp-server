-- Posted invoices in their own tables, and the sales register (docs/ARCHITECTURE.md §28.12, §35.9, §33.15 step 3b).
-- sales_invoices and sales_invoice_lines keep drafts only: posting moves an invoice or credit note to
-- posted_sales_invoices and posted_sales_invoice_lines, keeping its id and its lines' ids, and deletes the draft rows.
-- The posted tables take the draft's ids: their id is not AUTO_INCREMENT. Never deleted: no deleted_at, live_key or
-- is_enabled. What still changes on them (credited_total, CANCELLED, the sales staff on reassignment) moves version.

CREATE TABLE `posted_sales_invoices` (
  `id` BIGINT UNSIGNED PRIMARY KEY,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `invoice_no` VARCHAR(50) NOT NULL,
  `kind` VARCHAR(32) NOT NULL,
  -- POSTED or CANCELLED
  `status` VARCHAR(32) NOT NULL,
  `customer_id` BIGINT UNSIGNED NOT NULL,
  `credited_invoice_id` BIGINT UNSIGNED NULL,
  `currency_id` BIGINT UNSIGNED NOT NULL,
  `invoice_date` DATE NOT NULL,
  `due_date` DATE NOT NULL,
  `place_of_supply` VARCHAR(10) NOT NULL,
  `location_id` BIGINT UNSIGNED NULL,
  `customer_reference` VARCHAR(50) NULL,
  `sales_staff_id` BIGINT UNSIGNED NULL,
  `notes` VARCHAR(2000) NULL,
  `discount_percent` DECIMAL(9, 6) NULL,
  `discount_amount` DECIMAL(19, 4) NULL,
  `discount_reason_code` VARCHAR(20) NULL,
  `subtotal` DECIMAL(19, 4) NOT NULL,
  `line_discount_total` DECIMAL(19, 4) NOT NULL,
  `order_discount_total` DECIMAL(19, 4) NOT NULL,
  `gst_amount` DECIMAL(19, 4) NOT NULL,
  `hst_amount` DECIMAL(19, 4) NOT NULL,
  `qst_amount` DECIMAL(19, 4) NOT NULL,
  `pst_amount` DECIMAL(19, 4) NOT NULL,
  `tax_total` DECIMAL(19, 4) NOT NULL,
  `total` DECIMAL(19, 4) NOT NULL,
  `credited_total` DECIMAL(19, 4) NOT NULL,
  `exchange_rate` DECIMAL(20, 10) NOT NULL,
  `base_subtotal` DECIMAL(19, 4) NOT NULL,
  `base_total` DECIMAL(19, 4) NOT NULL,
  `bill_to_name` VARCHAR(100) NULL,
  `bill_to_address_line1` VARCHAR(100) NULL,
  `bill_to_address_line2` VARCHAR(100) NULL,
  `bill_to_city` VARCHAR(50) NULL,
  `bill_to_province_code` VARCHAR(3) NULL,
  `bill_to_postal_code` VARCHAR(20) NULL,
  `bill_to_country_code` CHAR(2) NULL,
  `posted_at` DATETIME NOT NULL,
  `posted_by` BIGINT UNSIGNED NOT NULL,
  -- who made the sale: the user who posted it
  `staff_id` BIGINT UNSIGNED NULL,
  `journal_entry_id` BIGINT UNSIGNED NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_posted_sales_invoices_no` (`company_id`, `invoice_no`),
  UNIQUE KEY `uq_posted_sales_invoices_company_id_id` (`company_id`, `id`),
  KEY `ix_posted_sales_invoices_customer` (`company_id`, `customer_id`, `invoice_date`),
  KEY `ix_posted_sales_invoices_date` (`company_id`, `invoice_date`),
  KEY `ix_posted_sales_invoices_credited` (`company_id`, `credited_invoice_id`),
  KEY `ix_posted_sales_invoices_staff` (`company_id`, `staff_id`, `invoice_date`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `customer_id`) REFERENCES `customers`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `currency_id`) REFERENCES `currencies`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `location_id`) REFERENCES `locations`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `sales_staff_id`) REFERENCES `employees`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `journal_entry_id`) REFERENCES `gl_journal_entries`(`company_id`, `id`),
  FOREIGN KEY (`posted_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`staff_id`) REFERENCES `users`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `posted_sales_invoice_lines` (
  `id` BIGINT UNSIGNED PRIMARY KEY,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `invoice_id` BIGINT UNSIGNED NOT NULL,
  `line_no` INT UNSIGNED NOT NULL,
  `product_id` BIGINT UNSIGNED NULL,
  `credited_line_id` BIGINT UNSIGNED NULL,
  `return_to_stock` BOOLEAN NOT NULL,
  `description` VARCHAR(255) NOT NULL,
  `quantity` DECIMAL(19, 4) NOT NULL,
  `unit_of_measure_id` BIGINT UNSIGNED NULL,
  `list_price` DECIMAL(19, 4) NULL,
  `unit_price` DECIMAL(19, 4) NOT NULL,
  `price_override_reason_code` VARCHAR(20) NULL,
  `discount_percent` DECIMAL(9, 6) NULL,
  `discount_amount` DECIMAL(19, 4) NULL,
  `discount_reason_code` VARCHAR(20) NULL,
  `order_discount_amount` DECIMAL(19, 4) NOT NULL,
  `tax_category_code` VARCHAR(50) NOT NULL,
  `line_amount` DECIMAL(19, 4) NOT NULL,
  `tax_amount` DECIMAL(19, 4) NOT NULL,
  `sales_staff_id` BIGINT UNSIGNED NULL,
  `inventory_entry_id` BIGINT UNSIGNED NULL,
  `cost_amount` DECIMAL(19, 4) NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_posted_sales_invoice_lines_company_id_id` (`company_id`, `id`),
  KEY `ix_posted_sales_invoice_lines_invoice` (`invoice_id`, `line_no`),
  KEY `ix_posted_sales_invoice_lines_credited` (`company_id`, `credited_line_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `invoice_id`) REFERENCES `posted_sales_invoices`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `product_id`) REFERENCES `products`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `unit_of_measure_id`) REFERENCES `units_of_measure`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `tax_category_code`) REFERENCES `tax_categories`(`company_id`, `code`),
  FOREIGN KEY (`company_id`, `sales_staff_id`) REFERENCES `employees`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `inventory_entry_id`) REFERENCES `inventory_entries`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- The posted rows of today's tables move (§35.7: no database holds anything of value, the move is kept honest).
INSERT INTO `posted_sales_invoices` (id, company_id, version, invoice_no, kind, status, customer_id,
    credited_invoice_id, currency_id, invoice_date, due_date, place_of_supply, location_id, customer_reference,
    sales_staff_id, notes, discount_percent, discount_amount, discount_reason_code, subtotal, line_discount_total,
    order_discount_total, gst_amount, hst_amount, qst_amount, pst_amount, tax_total, total, credited_total,
    exchange_rate, base_subtotal, base_total, bill_to_name, bill_to_address_line1, bill_to_address_line2,
    bill_to_city, bill_to_province_code, bill_to_postal_code, bill_to_country_code, posted_at, posted_by, staff_id,
    journal_entry_id, created_at, created_by, updated_at, updated_by)
  SELECT id, company_id, version, invoice_no, kind, status, customer_id, credited_invoice_id, currency_id,
    invoice_date, due_date, place_of_supply, location_id, customer_reference, sales_staff_id, notes,
    discount_percent, discount_amount, discount_reason_code, subtotal, line_discount_total, order_discount_total,
    gst_amount, hst_amount, qst_amount, pst_amount, tax_total, total, credited_total, exchange_rate, base_subtotal,
    base_total, bill_to_name, bill_to_address_line1, bill_to_address_line2, bill_to_city, bill_to_province_code,
    bill_to_postal_code, bill_to_country_code, posted_at, posted_by, staff_id, journal_entry_id, created_at,
    created_by, updated_at, updated_by
  FROM `sales_invoices` WHERE status <> 'DRAFT' AND deleted_at IS NULL;

INSERT INTO `posted_sales_invoice_lines` (id, company_id, version, invoice_id, line_no, product_id, credited_line_id,
    return_to_stock, description, quantity, unit_of_measure_id, list_price, unit_price, price_override_reason_code,
    discount_percent, discount_amount, discount_reason_code, order_discount_amount, tax_category_code, line_amount,
    tax_amount, sales_staff_id, inventory_entry_id, cost_amount, created_at, created_by, updated_at, updated_by)
  SELECT l.id, l.company_id, l.version, l.invoice_id, l.line_no, l.product_id, l.credited_line_id,
    l.return_to_stock, l.description, l.quantity, l.unit_of_measure_id, l.list_price, l.unit_price,
    l.price_override_reason_code, l.discount_percent, l.discount_amount, l.discount_reason_code,
    l.order_discount_amount, l.tax_category_code, l.line_amount, l.tax_amount, l.sales_staff_id,
    l.inventory_entry_id, l.cost_amount, l.created_at, l.created_by, l.updated_at, l.updated_by
  FROM `sales_invoice_lines` l JOIN `posted_sales_invoices` p ON p.id = l.invoice_id
  WHERE l.deleted_at IS NULL;

-- What pointed at posted rows points at the posted tables. A reference to a document that may still move
-- (§35.9) has no foreign key; these only ever name a posted one.
ALTER TABLE `sales_invoice_line_taxes` DROP FOREIGN KEY `sales_invoice_line_taxes_ibfk_2`;
ALTER TABLE `commission_entries` DROP FOREIGN KEY `commission_entries_ibfk_3`,
  DROP FOREIGN KEY `commission_entries_ibfk_4`;
ALTER TABLE `sales_invoices` DROP FOREIGN KEY `fk_sales_invoices_credited`;
ALTER TABLE `sales_invoice_lines` DROP FOREIGN KEY `fk_sales_invoice_lines_credited`;

DELETE l FROM `sales_invoice_lines` l JOIN `sales_invoices` i ON i.id = l.invoice_id WHERE i.status <> 'DRAFT';
DELETE FROM `sales_invoices` WHERE status <> 'DRAFT';

-- A draft has no posting: the columns posting wrote go.
ALTER TABLE `sales_invoices`
  DROP FOREIGN KEY `fk_sales_invoices_staff`,
  DROP FOREIGN KEY `sales_invoices_ibfk_4`,
  DROP FOREIGN KEY `sales_invoices_ibfk_5`;
ALTER TABLE `sales_invoices`
  DROP INDEX `uq_sales_invoices_no`,
  DROP COLUMN `invoice_no`,
  DROP COLUMN `credited_total`,
  DROP COLUMN `exchange_rate`,
  DROP COLUMN `base_subtotal`,
  DROP COLUMN `base_total`,
  DROP COLUMN `bill_to_name`,
  DROP COLUMN `bill_to_address_line1`,
  DROP COLUMN `bill_to_address_line2`,
  DROP COLUMN `bill_to_city`,
  DROP COLUMN `bill_to_province_code`,
  DROP COLUMN `bill_to_postal_code`,
  DROP COLUMN `bill_to_country_code`,
  DROP COLUMN `posted_at`,
  DROP COLUMN `posted_by`,
  DROP COLUMN `staff_id`,
  DROP COLUMN `journal_entry_id`;
ALTER TABLE `sales_invoice_lines` DROP FOREIGN KEY `fk_sales_invoice_lines_entry`;
ALTER TABLE `sales_invoice_lines`
  DROP COLUMN `inventory_entry_id`,
  DROP COLUMN `cost_amount`;

ALTER TABLE `posted_sales_invoices`
  ADD CONSTRAINT `fk_posted_sales_invoices_credited` FOREIGN KEY (`company_id`, `credited_invoice_id`)
    REFERENCES `posted_sales_invoices`(`company_id`, `id`);
ALTER TABLE `posted_sales_invoice_lines`
  ADD CONSTRAINT `fk_posted_sales_invoice_lines_credited` FOREIGN KEY (`company_id`, `credited_line_id`)
    REFERENCES `posted_sales_invoice_lines`(`company_id`, `id`);
ALTER TABLE `sales_invoices`
  ADD CONSTRAINT `fk_sales_invoices_credited` FOREIGN KEY (`company_id`, `credited_invoice_id`)
    REFERENCES `posted_sales_invoices`(`company_id`, `id`);
ALTER TABLE `sales_invoice_lines`
  ADD CONSTRAINT `fk_sales_invoice_lines_credited` FOREIGN KEY (`company_id`, `credited_line_id`)
    REFERENCES `posted_sales_invoice_lines`(`company_id`, `id`);
ALTER TABLE `sales_invoice_line_taxes`
  ADD CONSTRAINT `fk_sales_invoice_line_taxes_line` FOREIGN KEY (`company_id`, `line_id`)
    REFERENCES `posted_sales_invoice_lines`(`company_id`, `id`);
ALTER TABLE `commission_entries`
  ADD CONSTRAINT `fk_commission_entries_invoice` FOREIGN KEY (`company_id`, `invoice_id`)
    REFERENCES `posted_sales_invoices`(`company_id`, `id`),
  ADD CONSTRAINT `fk_commission_entries_line` FOREIGN KEY (`company_id`, `line_id`)
    REFERENCES `posted_sales_invoice_lines`(`company_id`, `id`);

-- The sales register (§28.12): what a customer sees as one transaction, with everything it posted. One entry per
-- completed POS transaction, sales order posted outside the POS, back-office invoice or credit note posted; written
-- with what it records, never changed (a correction is a new entry). Amounts in the base currency, converted as the
-- GL entry was, signed as the sale: a credit note's are below zero. source_id, customer_order_id and the links name
-- documents that may still move or live in modules sales doesn't know (pos): no foreign key (§35.9).
CREATE TABLE `sales_register_entries` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `entry_date` DATE NOT NULL,
  -- POS_TRANSACTION, SALES_ORDER, SALES_INVOICE
  `source_type` VARCHAR(32) NOT NULL,
  `source_id` BIGINT UNSIGNED NOT NULL,
  `source_no` VARCHAR(50) NOT NULL,
  `customer_id` BIGINT UNSIGNED NOT NULL,
  `customer_order_id` BIGINT UNSIGNED NULL,
  `customer_order_no` VARCHAR(50) NULL,
  `site_id` BIGINT UNSIGNED NULL,
  -- who made the sale: the user who posted it
  `staff_id` BIGINT UNSIGNED NULL,
  `gross_amount` DECIMAL(19, 4) NOT NULL,
  `discount_amount` DECIMAL(19, 4) NOT NULL,
  `net_amount` DECIMAL(19, 4) NOT NULL,
  `tax_amount` DECIMAL(19, 4) NOT NULL,
  `total` DECIMAL(19, 4) NOT NULL,
  `deposit_taken` DECIMAL(19, 4) NOT NULL,
  `deposit_applied` DECIMAL(19, 4) NOT NULL,
  `paid_amount` DECIMAL(19, 4) NOT NULL,
  `change_given` DECIMAL(19, 4) NOT NULL,
  `cash_rounding` DECIMAL(19, 4) NOT NULL,
  `on_account` DECIMAL(19, 4) NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_sales_register_entries_company_id_id` (`company_id`, `id`),
  KEY `ix_sales_register_entries_date` (`company_id`, `entry_date`),
  KEY `ix_sales_register_entries_customer` (`company_id`, `customer_id`, `entry_date`),
  KEY `ix_sales_register_entries_source` (`company_id`, `source_type`, `source_id`),
  KEY `ix_sales_register_entries_order` (`company_id`, `customer_order_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `customer_id`) REFERENCES `customers`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `site_id`) REFERENCES `sites`(`company_id`, `id`),
  FOREIGN KEY (`staff_id`) REFERENCES `users`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `sales_register_links` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `entry_id` BIGINT UNSIGNED NOT NULL,
  `line_no` INT UNSIGNED NOT NULL,
  -- INVOICE, CREDIT_NOTE, GL_ENTRY, CUSTOMER_LEDGER_ENTRY, STORED_VALUE_ENTRY
  `kind` VARCHAR(32) NOT NULL,
  `target_id` BIGINT UNSIGNED NOT NULL,
  `target_no` VARCHAR(50) NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_sales_register_links_company_id_id` (`company_id`, `id`),
  KEY `ix_sales_register_links_entry` (`entry_id`, `line_no`),
  KEY `ix_sales_register_links_target` (`company_id`, `kind`, `target_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `entry_id`) REFERENCES `sales_register_entries`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- Each posted invoice and credit note of today has its register entry, as posting now writes it: no customer order,
-- nothing paid, the whole total on account; the site is its location's. Its links: the document and its GL entry.
INSERT INTO `sales_register_entries` (company_id, version, entry_date, source_type, source_id, source_no,
    customer_id, site_id, staff_id, gross_amount, discount_amount, net_amount, tax_amount, total, deposit_taken,
    deposit_applied, paid_amount, change_given, cash_rounding, on_account, created_at, created_by, updated_at,
    updated_by)
  SELECT p.company_id, 0, p.invoice_date, 'SALES_INVOICE', p.id, p.invoice_no, p.customer_id, l.site_id, p.staff_id,
    s * ROUND((p.subtotal + p.line_discount_total + p.order_discount_total) * p.exchange_rate, 2),
    s * ROUND((p.line_discount_total + p.order_discount_total) * p.exchange_rate, 2),
    s * p.base_subtotal, s * (p.base_total - p.base_subtotal), s * p.base_total, 0, 0, 0, 0, 0, s * p.base_total,
    p.posted_at, p.posted_by, p.posted_at, p.posted_by
  FROM (SELECT x.*, CASE WHEN x.kind = 'CREDIT_NOTE' THEN -1 ELSE 1 END AS s FROM `posted_sales_invoices` x) p
  LEFT JOIN `locations` l ON l.id = p.location_id
  ORDER BY p.posted_at, p.id;

INSERT INTO `sales_register_links` (company_id, version, entry_id, line_no, kind, target_id, target_no, created_at,
    created_by, updated_at, updated_by)
  SELECT e.company_id, 0, e.id, 1, CASE WHEN p.kind = 'CREDIT_NOTE' THEN 'CREDIT_NOTE' ELSE 'INVOICE' END, p.id,
    p.invoice_no, e.created_at, e.created_by, e.updated_at, e.updated_by
  FROM `sales_register_entries` e JOIN `posted_sales_invoices` p ON p.id = e.source_id
  WHERE e.source_type = 'SALES_INVOICE';

INSERT INTO `sales_register_links` (company_id, version, entry_id, line_no, kind, target_id, target_no, created_at,
    created_by, updated_at, updated_by)
  SELECT e.company_id, 0, e.id, 2, 'GL_ENTRY', j.id, j.entry_no, e.created_at, e.created_by, e.updated_at,
    e.updated_by
  FROM `sales_register_entries` e JOIN `posted_sales_invoices` p ON p.id = e.source_id
  JOIN `gl_journal_entries` j ON j.id = p.journal_entry_id
  WHERE e.source_type = 'SALES_INVOICE';
