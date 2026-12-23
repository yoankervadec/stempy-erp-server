-- Editing open customer orders (docs/ARCHITECTURE.md §33.8, §33.15 step 9f2). The change cart of 9f1 also adds
-- lines (scanned as in any cart) and replaces lines: a line replaced is held by the cart and a copy of it put in the
-- cart (its product, unit and quantity fixed; its price as taken unless overridden, its source changeable); at
-- completion the copies and new lines join the order and its sales orders, the lines replaced are cancelled.
-- Nothing of the order changes before the cart completes.

ALTER TABLE `pos_transactions`
  -- what the order held when the change was chosen: its open lines not held by the cart (taxes in), and its
  -- deposits held; the cart's total is these, its own lines and nothing else: open + lines - held
  ADD COLUMN `change_open_total` DECIMAL(19, 4) NULL AFTER `transfer_amount`,
  ADD COLUMN `change_deposits_held` DECIMAL(19, 4) NULL AFTER `change_open_total`;

-- a change cart's copy of an order line it replaces (no foreign key: the order's lines move to the posted table)
ALTER TABLE `pos_transaction_lines`
  ADD COLUMN `replaces_order_line_id` BIGINT UNSIGNED NULL AFTER `location_id`;

-- a line added by a change cart, and a line replaced: the line that took its place
ALTER TABLE `pos_customer_order_lines`
  ADD COLUMN `added_transaction_id` BIGINT UNSIGNED NULL AFTER `cancel_reason_code`,
  ADD COLUMN `replaced_by_line_id` BIGINT UNSIGNED NULL AFTER `added_transaction_id`,
  ADD KEY `ix_pos_customer_order_lines_added` (`company_id`, `added_transaction_id`),
  ADD CONSTRAINT `fk_pos_customer_order_lines_added` FOREIGN KEY (`company_id`, `added_transaction_id`)
    REFERENCES `pos_transactions`(`company_id`, `id`);
ALTER TABLE `posted_customer_order_lines`
  ADD COLUMN `added_transaction_id` BIGINT UNSIGNED NULL AFTER `cancel_reason_code`,
  ADD COLUMN `replaced_by_line_id` BIGINT UNSIGNED NULL AFTER `added_transaction_id`,
  ADD KEY `ix_posted_customer_order_lines_added` (`company_id`, `added_transaction_id`),
  ADD CONSTRAINT `fk_posted_customer_order_lines_added` FOREIGN KEY (`company_id`, `added_transaction_id`)
    REFERENCES `pos_transactions`(`company_id`, `id`);
