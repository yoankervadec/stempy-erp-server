-- Reservations at the location level, allocated by a job (docs/ARCHITECTURE.md §30.5, §33.15 step 9a).
--
-- A document says what its lines want (inventory_demands); the allocation job (inventory.reservations.allocate,
-- every minute, one run at a time) decides what each line holds (inventory_reservations), oldest order first,
-- from the stock nobody holds. A line may hold several reservations, one per supply: on hand at its location
-- now, later a transfer or a purchase on its way. inventory_balances.reserved is their sum per (product, location).
--
-- Who writes what: a document writes only its own demand rows. Reservations and the balance's reserved are written
-- only under the balance's lock: by the job, and by a posting that takes a reserved line's stock.

CREATE TABLE `inventory_demands` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  -- The demand: the document's line, as InventoryApi's callers name it (sales.order, ...). No foreign key: the
  -- document lives in another module.
  `demand_type` VARCHAR(100) NOT NULL,
  `demand_id` BIGINT UNSIGNED NOT NULL,
  `demand_no` VARCHAR(50) NULL,
  `demand_line_id` BIGINT UNSIGNED NOT NULL,
  `product_id` BIGINT UNSIGNED NOT NULL,
  `location_id` BIGINT UNSIGNED NOT NULL,
  -- What the line still wants held, base unit, above zero: a line wanting nothing has no row.
  `quantity` DECIMAL(19, 4) NOT NULL,
  -- The order's date: the oldest order is served first, then the oldest row.
  `ordered_at` DATETIME NOT NULL,
  -- PENDING (new or changed, not yet seen by the job), RESERVED (holds all it wants), BACKORDERED (holds less).
  `status` VARCHAR(32) NOT NULL,
  -- When the job last decided for it.
  `allocated_at` DATETIME NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_inventory_demands_company_id_id` (`company_id`, `id`),
  UNIQUE KEY `uq_inventory_demands_line` (`company_id`, `demand_type`, `demand_id`, `demand_line_id`),
  KEY `ix_inventory_demands_stock` (`product_id`, `location_id`, `ordered_at`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `product_id`) REFERENCES `products`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `location_id`) REFERENCES `locations`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `inventory_reservations` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  -- The demand line, as on inventory_demands: a reservation outlives its demand row until the job's next run.
  `demand_type` VARCHAR(100) NOT NULL,
  `demand_id` BIGINT UNSIGNED NOT NULL,
  `demand_line_id` BIGINT UNSIGNED NOT NULL,
  `product_id` BIGINT UNSIGNED NOT NULL,
  `location_id` BIGINT UNSIGNED NOT NULL,
  -- The supply: ON_HAND (stock at location_id; supply_id is the location's id), later TRANSFER_LINE, PURCHASE_LINE.
  `supply_type` VARCHAR(32) NOT NULL,
  `supply_id` BIGINT UNSIGNED NOT NULL,
  -- What it holds, base unit, above zero: a reservation holding nothing is deleted.
  `quantity` DECIMAL(19, 4) NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_inventory_reservations_company_id_id` (`company_id`, `id`),
  UNIQUE KEY `uq_inventory_reservations_pair` (`company_id`, `demand_type`, `demand_id`, `demand_line_id`,
    `supply_type`, `supply_id`),
  KEY `ix_inventory_reservations_stock` (`product_id`, `location_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `product_id`) REFERENCES `products`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `location_id`) REFERENCES `locations`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);
