-- Workstations (docs/ARCHITECTURE.md §36): a computer's settings live on the server, the computer holds only its
-- install id and a device key. One row per computer of a company, set up centrally; a computer is paired to it
-- once, from that computer (POST /devices/workstations/{id}/pair), and then sends X-Device-Key on that company's
-- requests.
--
-- The pairing columns are the server's (never written by the generic routes): the key's SHA-256 (the key itself is
-- shown once, as a session token is), the install that holds it, and what the computer said about itself.
-- is_paired mirrors device_key_hash IS NOT NULL so the API can show and filter it as a field.

CREATE TABLE `workstations` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `code` VARCHAR(20) NOT NULL,
  `description` VARCHAR(255) NULL,
  -- the store it stands in (a STORE site); a till's store account must be that store's
  `site_id` BIGINT UNSIGNED NULL,
  -- peripherals, each optional; the client drives them
  `receipt_printer_address` VARCHAR(255) NULL,
  `receipt_printer_width` VARCHAR(16) NULL,
  `cash_drawer` VARCHAR(32) NOT NULL,
  `customer_display` BOOLEAN NOT NULL,
  `payment_terminal_address` VARCHAR(255) NULL,
  `payment_terminal_id` VARCHAR(100) NULL,
  `label_printer_address` VARCHAR(255) NULL,
  -- pairing, filled by the server
  `is_paired` BOOLEAN NOT NULL,
  `device_key_hash` BINARY(32) NULL,
  `install_id` VARCHAR(64) NULL,
  `paired_at` DATETIME NULL,
  `paired_host` VARCHAR(255) NULL,
  `paired_platform` VARCHAR(8) NULL,
  `client_version` VARCHAR(50) NULL,
  `last_seen_at` DATETIME NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_workstations_company_code` (`company_id`, `code`, `live_key`),
  UNIQUE KEY `uq_workstations_device_key_hash` (`device_key_hash`, `live_key`),
  KEY `ix_workstations_install_id` (`company_id`, `install_id`),
  UNIQUE KEY `uq_workstations_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `site_id`) REFERENCES `sites`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- A POS session's workstation (user_sessions, V1).
ALTER TABLE `user_sessions`
  ADD CONSTRAINT `fk_user_sessions_workstation` FOREIGN KEY (`pos_company_id`, `workstation_id`)
    REFERENCES `workstations`(`company_id`, `id`);
