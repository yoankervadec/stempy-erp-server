-- Number series counters get their series' company (docs/ARCHITECTURE.md §21.7), so they can be a
-- company-scoped resource (numberSeriesCounter) the generic list reads like any other: until now a
-- counter reached its company only through its series.
--
-- Written by whoever creates the counter (CounterRepository, NumberSeriesAdminRepository), from the
-- series row they already hold; never changed afterwards (a series never changes company).

ALTER TABLE `number_series_counters`
  ADD COLUMN `company_id` BIGINT UNSIGNED NULL AFTER `id`;

UPDATE `number_series_counters` c
  JOIN `number_series` s ON s.`id` = c.`series_id`
  SET c.`company_id` = s.`company_id`, c.`updated_at` = c.`updated_at`;

ALTER TABLE `number_series_counters`
  MODIFY `company_id` BIGINT UNSIGNED NOT NULL,
  ADD CONSTRAINT `fk_number_series_counters_company` FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  ADD KEY `ix_number_series_counters_company` (`company_id`, `series_id`);
