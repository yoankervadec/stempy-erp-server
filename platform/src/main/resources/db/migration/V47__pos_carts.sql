-- The carts on the tills apart from the finished transactions (docs/ARCHITECTURE.md §33.4, §35.9).
--
-- pos_carts, pos_cart_lines: the live ones (OPEN, SUSPENDED, QUOTE). A cart's payments are lines of it (line_kind
-- PAYMENT), after its products, so the till shows them together. A payment line has the payment columns and no
-- product, quantity or amounts of its own: payment_amount is apart from line_amount, so a sum of the lines' amounts
-- never counts what was paid.
-- pos_transactions: the finished ones (COMPLETED, VOIDED), a header under its cart's id that links what it made: its
-- invoice, its credit notes and entries (by its sales register entry), its customer order, its payments
-- (pos_payments, under their cart lines' ids). It has no lines: the products sold and brought back are the posted
-- invoice's and credit notes', an order's are the order's. What a report or a search asks of the lines is kept on the
-- header: line_count, returned_total, adjusted_total, lines_approved. pos_transaction_lines goes; a voided cart's
-- lines are in its history (audit_log).
--
-- A pointer to a transaction that may still be a cart (a receipt's print, a customer order's lines held by a cart)
-- has no foreign key: the row it names moves.

CREATE TABLE pos_carts (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
  company_id BIGINT UNSIGNED NOT NULL,
  version INT UNSIGNED NOT NULL,
  store_id BIGINT UNSIGNED NOT NULL,
  register_id BIGINT UNSIGNED NOT NULL,
  session_id BIGINT UNSIGNED NOT NULL,
  status VARCHAR(32) NOT NULL,
  is_quote BOOLEAN NOT NULL,
  quote_no VARCHAR(50) NULL,
  quoted_at DATETIME NULL,
  quoted_by_employee_id BIGINT UNSIGNED NULL,
  quoted_on DATE NULL,
  is_order BOOLEAN NOT NULL,
  fulfillment VARCHAR(32) NULL,
  requested_date DATE NULL,
  delivery_address_line1 VARCHAR(255) NULL,
  delivery_address_line2 VARCHAR(255) NULL,
  delivery_city VARCHAR(100) NULL,
  delivery_province_code VARCHAR(10) NULL,
  delivery_postal_code VARCHAR(20) NULL,
  delivery_country_code VARCHAR(2) NULL,
  open_key TINYINT NULL,
  opened_by_employee_id BIGINT UNSIGNED NOT NULL,
  customer_id BIGINT UNSIGNED NULL,
  sales_staff_id BIGINT UNSIGNED NULL,
  currency_id BIGINT UNSIGNED NOT NULL,
  place_of_supply VARCHAR(10) NULL,
  tax_exemption_code VARCHAR(20) NULL,
  tax_exemption_number VARCHAR(50) NULL,
  tax_exemption_holder VARCHAR(255) NULL,
  location_id BIGINT UNSIGNED NULL,
  note VARCHAR(255) NULL,
  discount_percent DECIMAL(9,6) NULL,
  discount_amount DECIMAL(19,4) NULL,
  discount_reason_code VARCHAR(20) NULL,
  discount_approved_by_employee_id BIGINT UNSIGNED NULL,
  subtotal DECIMAL(19,4) NOT NULL,
  line_discount_total DECIMAL(19,4) NOT NULL,
  order_discount_total DECIMAL(19,4) NOT NULL,
  gst_amount DECIMAL(19,4) NOT NULL,
  hst_amount DECIMAL(19,4) NOT NULL,
  qst_amount DECIMAL(19,4) NOT NULL,
  pst_amount DECIMAL(19,4) NOT NULL,
  tax_total DECIMAL(19,4) NOT NULL,
  total DECIMAL(19,4) NOT NULL,
  suspended_at DATETIME NULL,
  suspended_by_employee_id BIGINT UNSIGNED NULL,
  post_void_of_id BIGINT UNSIGNED NULL,
  post_void_reason_code VARCHAR(20) NULL,
  post_void_approved_by_employee_id BIGINT UNSIGNED NULL,
  account_payment DECIMAL(19,4) NULL,
  deposit_order_id BIGINT UNSIGNED NULL,
  order_payment DECIMAL(19,4) NULL,
  pickup_order_id BIGINT UNSIGNED NULL,
  pickup_total DECIMAL(19,4) NULL,
  deposit_applied DECIMAL(19,4) NULL,
  change_order_id BIGINT UNSIGNED NULL,
  change_reason_code VARCHAR(20) NULL,
  change_approved_by_employee_id BIGINT UNSIGNED NULL,
  cancelled_total DECIMAL(19,4) NULL,
  deposit_refund DECIMAL(19,4) NULL,
  transfer_order_id BIGINT UNSIGNED NULL,
  transfer_amount DECIMAL(19,4) NULL,
  change_open_total DECIMAL(19,4) NULL,
  change_deposits_held DECIMAL(19,4) NULL,
  created_at DATETIME NOT NULL,
  created_by BIGINT UNSIGNED NOT NULL,
  updated_at DATETIME NOT NULL,
  updated_by BIGINT UNSIGNED NOT NULL,
  deleted_at DATETIME NULL,
  live_key TINYINT NULL,
  UNIQUE KEY uq_pos_carts_company_id_id (company_id, id),
  UNIQUE KEY uq_pos_carts_register_open (company_id, register_id, open_key, live_key),
  UNIQUE KEY uq_pos_carts_quote_no (company_id, quote_no, live_key),
  KEY ix_pos_carts_store_status (company_id, store_id, status),
  KEY ix_pos_carts_status_customer (company_id, status, customer_id),
  CONSTRAINT fk_pos_carts_company FOREIGN KEY (company_id) REFERENCES companies (id),
  CONSTRAINT fk_pos_carts_store FOREIGN KEY (company_id, store_id) REFERENCES pos_stores (company_id, id),
  CONSTRAINT fk_pos_carts_register FOREIGN KEY (company_id, register_id) REFERENCES pos_registers (company_id, id),
  CONSTRAINT fk_pos_carts_session FOREIGN KEY (company_id, session_id) REFERENCES pos_sessions (company_id, id),
  CONSTRAINT fk_pos_carts_quoted_by FOREIGN KEY (company_id, quoted_by_employee_id) REFERENCES employees (company_id, id),
  CONSTRAINT fk_pos_carts_opened_by FOREIGN KEY (company_id, opened_by_employee_id) REFERENCES employees (company_id, id),
  CONSTRAINT fk_pos_carts_customer FOREIGN KEY (company_id, customer_id) REFERENCES customers (company_id, id),
  CONSTRAINT fk_pos_carts_sales_staff FOREIGN KEY (company_id, sales_staff_id) REFERENCES employees (company_id, id),
  CONSTRAINT fk_pos_carts_currency FOREIGN KEY (company_id, currency_id) REFERENCES currencies (company_id, id),
  CONSTRAINT fk_pos_carts_tax_exemption FOREIGN KEY (company_id, tax_exemption_code) REFERENCES tax_exemption_types (company_id, code),
  CONSTRAINT fk_pos_carts_location FOREIGN KEY (company_id, location_id) REFERENCES locations (company_id, id),
  CONSTRAINT fk_pos_carts_discount_approved_by FOREIGN KEY (company_id, discount_approved_by_employee_id) REFERENCES employees (company_id, id),
  CONSTRAINT fk_pos_carts_suspended_by FOREIGN KEY (company_id, suspended_by_employee_id) REFERENCES employees (company_id, id),
  CONSTRAINT fk_pos_carts_post_void_approved_by FOREIGN KEY (company_id, post_void_approved_by_employee_id) REFERENCES employees (company_id, id),
  CONSTRAINT fk_pos_carts_change_approved_by FOREIGN KEY (company_id, change_approved_by_employee_id) REFERENCES employees (company_id, id),
  CONSTRAINT fk_pos_carts_created_by FOREIGN KEY (created_by) REFERENCES users (id),
  CONSTRAINT fk_pos_carts_updated_by FOREIGN KEY (updated_by) REFERENCES users (id)
);

CREATE TABLE pos_cart_lines (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
  company_id BIGINT UNSIGNED NOT NULL,
  version INT UNSIGNED NOT NULL,
  transaction_id BIGINT UNSIGNED NOT NULL,
  line_no INT UNSIGNED NOT NULL,
  line_kind VARCHAR(32) NOT NULL,
  return_of_line_id BIGINT UNSIGNED NULL,
  location_id BIGINT UNSIGNED NULL,
  replaces_order_line_id BIGINT UNSIGNED NULL,
  product_id BIGINT UNSIGNED NULL,
  barcode VARCHAR(48) NULL,
  description VARCHAR(255) NOT NULL,
  quantity DECIMAL(19,4) NULL,
  unit_of_measure_id BIGINT UNSIGNED NULL,
  unit_quantity DECIMAL(19,4) NULL,
  stock_quantity DECIMAL(19,4) NULL,
  price_unit_price DECIMAL(19,4) NULL,
  list_price DECIMAL(19,4) NULL,
  price_date DATE NULL,
  price_date_reason_code VARCHAR(20) NULL,
  price_date_approved_by_employee_id BIGINT UNSIGNED NULL,
  quoted_on DATE NULL,
  unit_price DECIMAL(19,4) NULL,
  price_override_reason_code VARCHAR(20) NULL,
  discount_percent DECIMAL(9,6) NULL,
  discount_amount DECIMAL(19,4) NULL,
  discount_reason_code VARCHAR(20) NULL,
  order_discount_amount DECIMAL(19,4) NULL,
  approved_by_employee_id BIGINT UNSIGNED NULL,
  tax_category_code VARCHAR(50) NULL,
  line_amount DECIMAL(19,4) NULL,
  tax_amount DECIMAL(19,4) NULL,
  sales_staff_id BIGINT UNSIGNED NULL,
  payment_no INT UNSIGNED NULL,
  tender_type_id BIGINT UNSIGNED NULL,
  payment_amount DECIMAL(19,4) NULL,
  payment_reference VARCHAR(50) NULL,
  payment_bank VARCHAR(100) NULL,
  card_last4 CHAR(4) NULL,
  payment_status VARCHAR(32) NULL,
  terminal_message VARCHAR(100) NULL,
  taken_by_employee_id BIGINT UNSIGNED NULL,
  voided_at DATETIME NULL,
  voided_by_employee_id BIGINT UNSIGNED NULL,
  created_at DATETIME NOT NULL,
  created_by BIGINT UNSIGNED NOT NULL,
  updated_at DATETIME NOT NULL,
  updated_by BIGINT UNSIGNED NOT NULL,
  deleted_at DATETIME NULL,
  live_key TINYINT NULL,
  UNIQUE KEY uq_pos_cart_lines_company_id_id (company_id, id),
  KEY ix_pos_cart_lines_transaction (transaction_id, line_no),
  CONSTRAINT fk_pos_cart_lines_company FOREIGN KEY (company_id) REFERENCES companies (id),
  CONSTRAINT fk_pos_cart_lines_cart FOREIGN KEY (company_id, transaction_id) REFERENCES pos_carts (company_id, id),
  CONSTRAINT fk_pos_cart_lines_location FOREIGN KEY (company_id, location_id) REFERENCES locations (company_id, id),
  CONSTRAINT fk_pos_cart_lines_product FOREIGN KEY (company_id, product_id) REFERENCES products (company_id, id),
  CONSTRAINT fk_pos_cart_lines_unit FOREIGN KEY (company_id, unit_of_measure_id) REFERENCES units_of_measure (company_id, id),
  CONSTRAINT fk_pos_cart_lines_price_date_approved_by FOREIGN KEY (company_id, price_date_approved_by_employee_id) REFERENCES employees (company_id, id),
  CONSTRAINT fk_pos_cart_lines_approved_by FOREIGN KEY (company_id, approved_by_employee_id) REFERENCES employees (company_id, id),
  CONSTRAINT fk_pos_cart_lines_sales_staff FOREIGN KEY (company_id, sales_staff_id) REFERENCES employees (company_id, id),
  CONSTRAINT fk_pos_cart_lines_tender_type FOREIGN KEY (company_id, tender_type_id) REFERENCES tender_types (company_id, id),
  CONSTRAINT fk_pos_cart_lines_taken_by FOREIGN KEY (company_id, taken_by_employee_id) REFERENCES employees (company_id, id),
  CONSTRAINT fk_pos_cart_lines_voided_by FOREIGN KEY (company_id, voided_by_employee_id) REFERENCES employees (company_id, id),
  CONSTRAINT fk_pos_cart_lines_created_by FOREIGN KEY (created_by) REFERENCES users (id),
  CONSTRAINT fk_pos_cart_lines_updated_by FOREIGN KEY (updated_by) REFERENCES users (id)
);

-- a payment becomes a line of its cart: its id must be no line's and no other payment's
SET @line_offset = (SELECT GREATEST(COALESCE((SELECT MAX(id) FROM pos_transaction_lines), 0),
                                    COALESCE((SELECT MAX(id) FROM pos_payments), 0)));

-- ---- the live carts, with their lines and payments, to their tables ----

INSERT INTO pos_carts
  (id, company_id, version, store_id, register_id, session_id, status, is_quote, quote_no, quoted_at,
  quoted_by_employee_id, quoted_on, is_order, fulfillment, requested_date, delivery_address_line1,
  delivery_address_line2, delivery_city, delivery_province_code, delivery_postal_code, delivery_country_code,
  open_key, opened_by_employee_id, customer_id, sales_staff_id, currency_id, place_of_supply,
  tax_exemption_code, tax_exemption_number, tax_exemption_holder, location_id, note, discount_percent,
  discount_amount, discount_reason_code, discount_approved_by_employee_id, subtotal, line_discount_total,
  order_discount_total, gst_amount, hst_amount, qst_amount, pst_amount, tax_total, total, suspended_at,
  suspended_by_employee_id, post_void_of_id, post_void_reason_code, post_void_approved_by_employee_id,
  account_payment, deposit_order_id, order_payment, pickup_order_id, pickup_total, deposit_applied,
  change_order_id, change_reason_code, change_approved_by_employee_id, cancelled_total, deposit_refund,
  transfer_order_id, transfer_amount, change_open_total, change_deposits_held, created_at, created_by,
  updated_at, updated_by, deleted_at, live_key)
SELECT
  id, company_id, version, store_id, register_id, session_id, status, is_quote, quote_no, quoted_at,
  quoted_by_employee_id, quoted_on, is_order, fulfillment, requested_date, delivery_address_line1,
  delivery_address_line2, delivery_city, delivery_province_code, delivery_postal_code, delivery_country_code,
  open_key, opened_by_employee_id, customer_id, sales_staff_id, currency_id, place_of_supply,
  tax_exemption_code, tax_exemption_number, tax_exemption_holder, location_id, note, discount_percent,
  discount_amount, discount_reason_code, discount_approved_by_employee_id, subtotal, line_discount_total,
  order_discount_total, gst_amount, hst_amount, qst_amount, pst_amount, tax_total, total, suspended_at,
  suspended_by_employee_id, post_void_of_id, post_void_reason_code, post_void_approved_by_employee_id,
  account_payment, deposit_order_id, order_payment, pickup_order_id, pickup_total, deposit_applied,
  change_order_id, change_reason_code, change_approved_by_employee_id, cancelled_total, deposit_refund,
  transfer_order_id, transfer_amount, change_open_total, change_deposits_held, created_at, created_by,
  updated_at, updated_by, deleted_at, live_key
FROM pos_transactions
WHERE status IN ('OPEN', 'SUSPENDED', 'QUOTE') AND deleted_at IS NULL;

INSERT INTO pos_cart_lines
  (id, company_id, version, transaction_id, line_no, line_kind, return_of_line_id, location_id,
  replaces_order_line_id, product_id, barcode, description, quantity, unit_of_measure_id, unit_quantity,
  stock_quantity, price_unit_price, list_price, price_date, price_date_reason_code,
  price_date_approved_by_employee_id, quoted_on, unit_price, price_override_reason_code, discount_percent,
  discount_amount, discount_reason_code, order_discount_amount, approved_by_employee_id, tax_category_code,
  line_amount, tax_amount, sales_staff_id, created_at, created_by, updated_at, updated_by, deleted_at, live_key)
SELECT
  l.id, l.company_id, l.version, l.transaction_id, l.line_no, l.line_kind, o.posted_line_id, l.location_id,
  l.replaces_order_line_id, l.product_id, l.barcode, l.description, l.quantity, l.unit_of_measure_id,
  l.unit_quantity, l.stock_quantity, l.price_unit_price, l.list_price, l.price_date, l.price_date_reason_code,
  l.price_date_approved_by_employee_id, l.quoted_on, l.unit_price, l.price_override_reason_code,
  l.discount_percent, l.discount_amount, l.discount_reason_code, l.order_discount_amount,
  l.approved_by_employee_id, l.tax_category_code, l.line_amount, l.tax_amount, l.sales_staff_id, l.created_at,
  l.created_by, l.updated_at, l.updated_by, l.deleted_at, l.live_key
FROM pos_transaction_lines l
JOIN pos_carts c ON c.company_id = l.company_id AND c.id = l.transaction_id
LEFT JOIN pos_transaction_lines o ON o.company_id = l.company_id AND o.id = l.return_of_line_id
WHERE l.deleted_at IS NULL;

INSERT INTO pos_cart_lines
  (id, company_id, version, transaction_id, line_no, line_kind, description, approved_by_employee_id,
  payment_no, tender_type_id, payment_amount, payment_reference, payment_bank, card_last4, payment_status,
  terminal_message, taken_by_employee_id, voided_at, voided_by_employee_id, created_at, created_by, updated_at,
  updated_by, deleted_at, live_key)
SELECT @line_offset + p.id, p.company_id, p.version, p.transaction_id,
  p.payment_no + (SELECT COUNT(*) FROM pos_transaction_lines l
                  WHERE l.company_id = p.company_id AND l.transaction_id = p.transaction_id AND l.deleted_at IS NULL),
  'PAYMENT', tt.name, p.approved_by_employee_id, p.payment_no, p.tender_type_id, p.amount, p.reference, p.bank,
  p.card_last4, p.status, p.terminal_message, p.employee_id, p.voided_at, p.voided_by_employee_id,
  p.created_at, p.created_by, p.updated_at, p.updated_by, NULL, 1
FROM pos_payments p
JOIN pos_carts t ON t.company_id = p.company_id AND t.id = p.transaction_id
JOIN tender_types tt ON tt.company_id = p.company_id AND tt.id = p.tender_type_id;

DELETE p FROM pos_payments p
JOIN pos_carts c ON c.company_id = p.company_id AND c.id = p.transaction_id;

-- ---- pointers to a transaction that may be a cart ----

ALTER TABLE pos_receipt_prints DROP FOREIGN KEY pos_receipt_prints_ibfk_2;
ALTER TABLE pos_customer_orders DROP FOREIGN KEY fk_pos_customer_orders_transaction;
ALTER TABLE pos_customer_order_lines
  DROP FOREIGN KEY fk_pos_customer_order_lines_pickup,
  DROP FOREIGN KEY fk_pos_customer_order_lines_change,
  DROP FOREIGN KEY fk_pos_customer_order_lines_added;
ALTER TABLE posted_customer_orders DROP FOREIGN KEY fk_posted_customer_orders_transaction;
ALTER TABLE posted_customer_order_lines
  DROP FOREIGN KEY fk_posted_customer_order_lines_pickup,
  DROP FOREIGN KEY fk_posted_customer_order_lines_change,
  DROP FOREIGN KEY fk_posted_customer_order_lines_added;

-- ---- the finished ones: headers ----

ALTER TABLE pos_transactions
  ADD COLUMN line_count INT UNSIGNED NOT NULL DEFAULT 0 AFTER total,
  ADD COLUMN returned_total DECIMAL(19,4) NULL AFTER line_count,
  ADD COLUMN adjusted_total DECIMAL(19,4) NULL AFTER returned_total,
  ADD COLUMN lines_approved BOOLEAN NOT NULL DEFAULT FALSE AFTER adjusted_total;

UPDATE pos_transactions t
JOIN (SELECT company_id, transaction_id, COUNT(*) AS line_count,
             SUM(CASE WHEN line_kind = 'RETURN' THEN line_amount + tax_amount END) AS returned_total,
             SUM(CASE WHEN line_kind = 'PRICE_ADJUSTMENT' THEN line_amount + tax_amount END) AS adjusted_total,
             MAX(approved_by_employee_id IS NOT NULL) AS lines_approved
      FROM pos_transaction_lines WHERE deleted_at IS NULL
      GROUP BY company_id, transaction_id) l ON l.company_id = t.company_id AND l.transaction_id = t.id
SET t.line_count = l.line_count, t.returned_total = l.returned_total, t.adjusted_total = l.adjusted_total,
    t.lines_approved = l.lines_approved;

-- the next cart's and line's ids follow both sides'
SET @next_cart = (SELECT COALESCE(MAX(id), 0) + 1 FROM pos_transactions);
SET @next_line = (SELECT GREATEST(COALESCE((SELECT MAX(id) FROM pos_cart_lines), 0), @line_offset) + 1);
SET @sql = CONCAT('ALTER TABLE pos_carts AUTO_INCREMENT = ', @next_cart);
PREPARE next_id FROM @sql;
EXECUTE next_id;
DEALLOCATE PREPARE next_id;
SET @sql = CONCAT('ALTER TABLE pos_cart_lines AUTO_INCREMENT = ', @next_line);
PREPARE next_id FROM @sql;
EXECUTE next_id;
DEALLOCATE PREPARE next_id;

DROP TABLE pos_transaction_lines;
DELETE FROM pos_transactions WHERE status IN ('OPEN', 'SUSPENDED', 'QUOTE');

-- an id is its cart's, never a new one (MySQL changes no column a foreign key points at: those go, then come back)
ALTER TABLE pos_transactions DROP FOREIGN KEY fk_pos_transactions_post_void_of;
ALTER TABLE pos_payments DROP FOREIGN KEY pos_payments_ibfk_2;

ALTER TABLE pos_transactions
  MODIFY id BIGINT UNSIGNED NOT NULL,
  ALTER COLUMN line_count DROP DEFAULT,
  ALTER COLUMN lines_approved DROP DEFAULT,
  ADD KEY ix_pos_transactions_register (company_id, register_id),
  DROP KEY uq_pos_transactions_register_open,
  DROP KEY uq_pos_transactions_receipt_no,
  DROP KEY uq_pos_transactions_quote_no,
  DROP COLUMN open_key,
  DROP COLUMN deleted_at,
  DROP COLUMN live_key,
  ADD UNIQUE KEY uq_pos_transactions_receipt_no (company_id, receipt_no),
  ADD UNIQUE KEY uq_pos_transactions_quote_no (company_id, quote_no);

ALTER TABLE pos_payments MODIFY id BIGINT UNSIGNED NOT NULL;

ALTER TABLE pos_transactions
  ADD CONSTRAINT fk_pos_transactions_post_void_of FOREIGN KEY (company_id, post_void_of_id) REFERENCES pos_transactions (company_id, id);
ALTER TABLE pos_payments
  ADD CONSTRAINT fk_pos_payments_transaction FOREIGN KEY (company_id, transaction_id) REFERENCES pos_transactions (company_id, id);

-- a cart undoes a finished transaction, or brings back what an invoice sold
ALTER TABLE pos_carts
  ADD CONSTRAINT fk_pos_carts_post_void_of FOREIGN KEY (company_id, post_void_of_id) REFERENCES pos_transactions (company_id, id);
ALTER TABLE pos_cart_lines
  ADD CONSTRAINT fk_pos_cart_lines_return_of FOREIGN KEY (company_id, return_of_line_id) REFERENCES posted_sales_invoice_lines (company_id, id);
