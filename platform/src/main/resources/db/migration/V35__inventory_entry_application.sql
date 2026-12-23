-- Entry application (docs/ARCHITECTURE.md §30.4, §33.15 step 9a1): each inventory entry knows what is still open
-- of it, and every posting applies quantities between entries, oldest first. Quantities only: costing stays the
-- moving average. What reservations point at (§30.5, step 9a2).

-- What is still open of the entry, signed: an inbound entry's stock no outbound entry has taken, or an outbound
-- entry's stock taken below zero that no inbound entry has filled. 0: closed. is_open: remaining_quantity <> 0,
-- written with it.
ALTER TABLE `inventory_entries`
  ADD COLUMN `remaining_quantity` DECIMAL(19, 4) NOT NULL AFTER `quantity`,
  ADD COLUMN `is_open` BOOLEAN NOT NULL AFTER `remaining_quantity`;

-- The ids of the entries open at the balance's (product, location), a JSON array. A posting finds them here, on the
-- row it locks anyway, then locks them by primary key: a locking read over a range of entries would also lock the gap
-- up to the next (product, location) and deadlock with postings of other products (§30.4).
ALTER TABLE `inventory_balances`
  ADD COLUMN `open_entry_ids` JSON NULL AFTER `reserved`;

-- One inbound entry applied to one outbound entry. Append-only. An entry's quantity (an outbound one's negated) is its
-- remaining quantity plus what its applications hold.
CREATE TABLE `inventory_entry_applications` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `product_id` BIGINT UNSIGNED NOT NULL,
  `location_id` BIGINT UNSIGNED NOT NULL,
  `inbound_entry_id` BIGINT UNSIGNED NOT NULL,
  `outbound_entry_id` BIGINT UNSIGNED NOT NULL,
  -- Above zero, base unit.
  `quantity` DECIMAL(19, 4) NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,

  KEY `ix_inventory_entry_applications_inbound` (`company_id`, `inbound_entry_id`),
  KEY `ix_inventory_entry_applications_outbound` (`company_id`, `outbound_entry_id`),
  UNIQUE KEY `uq_inventory_entry_applications_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `product_id`) REFERENCES `products`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `location_id`) REFERENCES `locations`(`company_id`, `id`),
  CONSTRAINT `fk_inventory_entry_applications_inbound` FOREIGN KEY (`company_id`, `inbound_entry_id`)
    REFERENCES `inventory_entries`(`company_id`, `id`),
  CONSTRAINT `fk_inventory_entry_applications_outbound` FOREIGN KEY (`company_id`, `outbound_entry_id`)
    REFERENCES `inventory_entries`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

-- What is open today: per (product, location), the balance's on hand is left open on the newest entries of its sign,
-- newest first (posting date, then id), so the oldest were taken first; every other entry is closed. No applications
-- are made up for the past.
UPDATE `inventory_entries` e
  JOIN (
    SELECT x.id,
      CASE WHEN b.on_hand > 0 AND x.quantity > 0
             THEN LEAST(x.quantity, GREATEST(b.on_hand - x.newer, 0))
           WHEN b.on_hand < 0 AND x.quantity < 0
             THEN -LEAST(-x.quantity, GREATEST(-b.on_hand - x.newer, 0))
           ELSE 0 END AS remaining
    FROM (
      SELECT id, product_id, location_id, quantity,
        -- what the newer entries of the same sign hold, in absolute value
        COALESCE(SUM(ABS(quantity)) OVER (
          PARTITION BY product_id, location_id, SIGN(quantity)
          ORDER BY posting_date DESC, id DESC
          ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING), 0) AS newer
      FROM `inventory_entries`
    ) x
    JOIN `inventory_balances` b ON b.product_id = x.product_id AND b.location_id = x.location_id
  ) r ON r.id = e.id
SET e.remaining_quantity = r.remaining, e.is_open = (r.remaining <> 0);

UPDATE `inventory_balances` b
  LEFT JOIN (
    SELECT product_id, location_id, JSON_ARRAYAGG(id) AS ids
    FROM `inventory_entries` WHERE is_open = TRUE GROUP BY product_id, location_id
  ) o ON o.product_id = b.product_id AND o.location_id = b.location_id
SET b.open_entry_ids = COALESCE(o.ids, JSON_ARRAY());

ALTER TABLE `inventory_balances`
  MODIFY COLUMN `open_entry_ids` JSON NOT NULL;
