-- The POS (docs/ARCHITECTURE.md §37): store accounts. A store account is a user account that belongs to one store
-- of a company: it signs in with its password on the store's computers, and employees open POS sessions under it
-- (POST /pos/sign-in), on a workstation of the same store. One per user in a company.

CREATE TABLE `pos_store_accounts` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `user_id` BIGINT UNSIGNED NOT NULL,
  -- a STORE site
  `site_id` BIGINT UNSIGNED NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_pos_store_accounts_company_user` (`company_id`, `user_id`, `live_key`),
  UNIQUE KEY `uq_pos_store_accounts_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`user_id`) REFERENCES `users`(`id`),
  FOREIGN KEY (`company_id`, `site_id`) REFERENCES `sites`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);
