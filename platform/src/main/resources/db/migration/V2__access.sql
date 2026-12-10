-- Access (docs/ARCHITECTURE.md §16): memberships, roles and per-user permission overrides.
-- Roles are each company's own (docs/FOUNDATION.md F7b): every table repeats the company, and the
-- references to a role are composite, so a company's membership can only hold that company's roles.
-- Permission names are plain strings declared in code (PermissionRegistry), not rows of a
-- permissions table: the code is the source of truth, and grants naming a permission the code no
-- longer declares are ignored.

CREATE TABLE `roles` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `code` VARCHAR(50) NOT NULL,
  `name` VARCHAR(255) NOT NULL,
  `description` VARCHAR(255) NULL,
  -- Every permission the code declares, including ones added by later releases.
  `all_permissions` BOOLEAN NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `code` (`company_id`, `code`, `live_key`),
  -- the target of the composite references below
  UNIQUE KEY `uq_roles_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `role_permissions` (
  `role_id` BIGINT UNSIGNED NOT NULL,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `permission` VARCHAR(150) NOT NULL,
  -- A role's permissions are replaced whole on each save: who saved last, and when.
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,

  PRIMARY KEY (`role_id`, `permission`),
  KEY `ix_role_permissions_company_role` (`company_id`, `role_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  CONSTRAINT `fk_role_permissions_role` FOREIGN KEY (`company_id`, `role_id`) REFERENCES `roles`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `user_companies` (
  `user_id` BIGINT UNSIGNED NOT NULL,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,

  PRIMARY KEY (`user_id`, `company_id`),
  KEY `ix_user_companies_company_id` (`company_id`),
  FOREIGN KEY (`user_id`) REFERENCES `users`(`id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

-- "Marie is ACCOUNTANT in company 1 and CLERK in company 2."
CREATE TABLE `user_company_roles` (
  `user_id` BIGINT UNSIGNED NOT NULL,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `role_id` BIGINT UNSIGNED NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,

  PRIMARY KEY (`user_id`, `company_id`, `role_id`),
  KEY `ix_user_company_roles_company_role` (`company_id`, `role_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`user_id`, `company_id`) REFERENCES `user_companies`(`user_id`, `company_id`),
  CONSTRAINT `fk_user_company_roles_role` FOREIGN KEY (`company_id`, `role_id`) REFERENCES `roles`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

-- One permission explicitly granted to, or taken away from, one user in one
-- company. DENY beats everything, including an all_permissions role.
CREATE TABLE `user_permission_overrides` (
  `user_id` BIGINT UNSIGNED NOT NULL,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `permission` VARCHAR(150) NOT NULL,
  `effect` VARCHAR(32) NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,

  PRIMARY KEY (`user_id`, `company_id`, `permission`),
  KEY `ix_user_permission_overrides_company_id` (`company_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`user_id`, `company_id`) REFERENCES `user_companies`(`user_id`, `company_id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

-- The SYSTEM company's administrator, assigned to nobody. A working company gets its own
-- ADMINISTRATOR role when it is created (README, until the setup profiles of F11).
INSERT INTO `roles` (`company_id`, `version`, `code`, `name`, `description`, `all_permissions`, `is_enabled`,
                     `created_at`, `created_by`, `updated_at`, `updated_by`, `live_key`)
VALUES (1, 0, 'ADMINISTRATOR', 'Administrator', 'Every permission, including those added by future releases', TRUE, TRUE,
        UTC_TIMESTAMP(), 1, UTC_TIMESTAMP(), 1, 1);
