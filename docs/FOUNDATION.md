# Foundation work

A pause in feature work (started 2026-12-09) to fix the schema and the framework underneath before the POS (§33) and the next modules are built on them. Nothing is deployed with real data, so the schema can be rebuilt from scratch and any data lost.

This is a work plan, not a reference. Each item stands alone so it can be taken up in its own session. When an item is done, the ARCHITECTURE.md sections it lists are updated and its entry here shrinks to a line under "Done". When every item is done, this file is deleted and ARCHITECTURE.md is the reference again.

Section numbers (`§16.5`) point into [ARCHITECTURE.md](ARCHITECTURE.md). Items here are numbered `F1`, `F2`... so they never collide with those.

---

## Status

| Item | Topic | State | Depends on |
| --- | --- | --- | --- |
| F1 | A new schema baseline (squash V1 to V36) | done | - |
| F2 | A schema convention test | done | F1 |
| F3 | No logic in the database | done | F1, F2 |
| F4 | Java enums, no `ENUM` and no `CHECK ... IN` | done | F1, F2 |
| F5 | Soft delete, `is_enabled` and `live_key` | done | F1, F2 |
| F6 | The SYSTEM user and company; `created_by` never null | done | F1, F2 |
| F7a | `company_id` on every table: entity scope, the columns, the repository filters | done | F6 |
| F7b | Roles per company, with the cross-company assignment actions | done | F7a |
| F7c | Company-consistency foreign keys and the SYSTEM-company request rule | done | F7a, F7b |
| F8 | Permissions per action and per field | open | F7b (roles' scope) |
| F9 | The event bus: how much to use it | open | - |
| F10 | Smaller items | open | - |
| F11a | Setup profiles: format, loader, `CompanySetupApi`, three profiles, the CLI, the test stack on them | done | F7a |
| F11b | Setup profiles: the create-company API, the profile list, applying a profile to a company in use, number series | done | F11a |
| F12 | Freeze the baseline, update ARCHITECTURE.md | open | all |

F3, F4 and F5 rewrite the same `CREATE TABLE` statements, so they can be done in one session or three. F8 and F9 don't touch the schema much and can go in any order after F7. F11 needs F7's per-company reference data.

### Done

- **F1 (2026-12-09).** V1 to V36 became nine area files, `V1__users_and_companies` to `V9__sales` (table in ARCHITECTURE.md §3.1). They give the same `information_schema` as the old history: columns, indexes, foreign keys (MySQL renumbers its own `_ibfk_N` names), checks, and the same seed rows (the `ADMINISTRATOR` role and the tax data, the only seeds left on an empty database; the SYSTEM user, number series and jobs are created by the code). The tax data then left V4 for the test stack's `seed/tax.sql`, waiting for F11. Migrations stay in `platform` (F10). The V26 backfill test went with V26; the test-only tables use `DATETIME`.
- **F2 (2026-12-09).** `SchemaConventionsMySqlTest` (modules) reads `information_schema` and checks one rule per convention: `COMPANY_ID` (F7), `CREATED_BY` and `UPDATED_BY` (F6), `CHECK`, `DEFAULT`, `ON_UPDATE`, `FK_ACTION` (F3), `ENUM` (F4), `GENERATED`, `IS_ENABLED`, `LIVE_KEY` (F5), `TIMESTAMP`, `DECIMAL` (F10: the nine types in use until a short list is agreed). Today's violations are in `ALLOWED`, one entry per rule and table, each rule marked with its item; an entry that stops being a violation fails the test, so whoever fixes a table deletes its entry. `CREATED_BY` also requires `created_at`, as F6 decided.
- **F3 (2026-12-09).** No `CHECK`, column `DEFAULT`, `ON UPDATE` or cascade left. The CHECKs went first, each matched to the code that covers it and a test asserting its error code (field validation, the hand-written forms, the cross-column `*Rules` and services, the posting services); the rest guarded values the code computes, or tables with no write path yet (`tax_*`, F11). For the defaults: `Field.defaultValue` is now what a create writes for a field it leaves out (`WriteBuilder`, which also writes `version = 0`), no longer only a form's starting value; the entities whose columns had a default declare the same value (invoice totals, line amounts and `isPrimary` were added). Every hand-written insert lists every `NOT NULL` column, with times bound from Java (`JdbcDocumentNumbers` and `SystemUserService` now take the clock); the `INSERT IGNORE` ones were checked by hand, since they turn a missing value into a silent zero. Hand-written updates of the five tables that had `ON UPDATE` set `updated_at`, except `users.default_company_id` and `pin_hash`, which never were edits. Users are never hard-deleted, so the `user_preferences` cascade needed no replacement. Test seeds give the old default values explicitly, until F7's seeding class.
- **F4 (2026-12-09).** The 10 `ENUM` columns and the 23 other columns holding a fixed set of values are `VARCHAR(32)` holding the Java enum constant's `name()`, never its ordinal: the enum is the only list of allowed values, and renaming a constant needs a data migration that rewrites stored values, like renaming a permission (§16.3). The two that may be empty (`locations.negative_policy`, `scheduled_jobs.last_status`) stay nullable. Four had no Java enum: `OverrideEffect` (GRANT, DENY; the access screen's value list now comes from it, `Screen.values(list, EnumClass)`), `ValueEntryKind` (DIRECT, ADJUSTMENT), and the inventory entry type and line tax kind, which existed (`InventoryApi.EntryType`, `TaxApi.TaxKind`) but were passed as strings. Hand-written repositories now read every one of them into its enum (`valueOf`, `RunStatus.orNull` for the nullable status) instead of carrying the name as a `String`. Not enums, so left as they are: language codes (`fr`, `en`: an ISO code that `Language.code()` maps, like country and currency codes), MIME types, audit actions, event types, and document and source types (declared at runtime).
- **F5 (2026-12-09).** Every soft-deleted table has a plain `live_key TINYINT NULL`, 1 while live and NULL once deleted, and every unique key ends with it: a deleted row's code or number is free again. The one exception is `currencies (code)`, which `companies.base_currency_code` references; MySQL 8.4 wants a foreign key to target a whole unique key, so it waits for F7 (`LIVE_KEY` and `UNIQUE` in `ALLOWED`). The generic writes set `live_key` (`EntityDefinition.softDelete(column, liveKeyColumn)`, `WriteBuilder`); so do the hand-written inserts and deletes; `MySqlTestStack` checks every row when a test class closes, and sets it on what seeds insert. The generated columns became plain ones written by the code: `product_barcodes.lookup_key` (`ProductBarcodeService.assignOnCreate`), `number_series.default_key` (decided: a column, not a lock), `scheduled_jobs.company_key` (until F7), and `name_key` became `name` in the key. `is_enabled` is on every soft-deleted table but nine, kept as F2's `NO_IS_ENABLED` (decided: documents and their lines, `commission_entries`, `sales_setup`, `inventory_setup`). The 8 tables that gained it ignore disabled rows in their lookups (exchange rates, barcode scans, commission rates, category accounts, discount limits, product sites in availability). The framework owns the rule: `DEF.enabled(...)` declares the flag; lists show disabled rows; `/meta` gives `enabledField` per resource and adds it to every lookup's `where`; `_refs` marks `"disabled": true`; `WriteExecutor` refuses a reference newly pointing at a disabled row (`422 DISABLED`) through `References`, which hand-written writes can call. `unique()` fields are checked among live rows, and F2 checks each against the schema's unique key (`UNIQUE`) and each entity's `enabled(...)` against its table. Kept on purpose: the modules' own stricter codes (`ACCOUNT_DISABLED` at posting, `SALES_STAFF_DISABLED`, `LOCATION_DISABLED`, `CUSTOMER_DISABLED`, a disabled reason code on every save), which carry params and translations; they now sit on top of the generic rule. Changed behaviour: a new product can no longer pick a disabled unit or currency, and deleted customers', products' and sites' codes can be reused. The desktop client should filter its reference pickers on `enabledField`.
- **F6 (2026-12-10).** V1 seeds the SYSTEM user and the SYSTEM company, both id 1 and each created by user 1, inserted before the foreign key between them is added; `SystemActor` became constants (`USER_ID`, `COMPANY_ID`) and the `MAX(id)+1` insert (`SystemUserService`, `EnsureSystemUserOperation`) is gone. Every table has `created_at` and `created_by NOT NULL` with a foreign key to `users`: the 24 that lacked it got it (link tables, logs, `tax_*`, `inventory_balances`, the GL set and rule tables), and the creators of the install-wide tables became `NOT NULL`. Renames: `audit_log.user_id` and `occurred_at` became `created_by` and `created_at`; `idempotency_keys.user_id` became `created_by`; `gl_journal_entries.posted_at` / `posted_by` became `created_at` / `created_by` (the API still says `postedAt` / `postedBy`). The CLI (`set-password`, `assign-role`) and the scheduler and outbox act as SYSTEM, so `AuditEntry.userId` is a `long`. `DomainEvent` gained `userId()`, written as the outbox row's `created_by` (decided: an event names who caused it, rather than the outbox writing SYSTEM). `companies.base_currency_code` is an ISO 4217 code checked by the code, like `country_code`, with no foreign key (decided): currencies become per-company rows in F7a, so that key could not hold, and `currencies (code, live_key)` is now an ordinary unique key (F5's exception is gone). Test seeds go through `TestSeed` (modules `testsupport`), which fills the standard columns from `information_schema`; test companies and users start at id 2. The README's first-user SQL names SYSTEM as creator. Found on the way: the numbering admin's `set-next` created a missing counter with `INSERT IGNORE` and no `created_by`, which silently inserted nothing; it now writes the acting user. No production path creates a working company until F11 (accepted).
- **F7a (2026-12-10).** Every table has `company_id NOT NULL` with a foreign key to `companies`, except `roles`, `role_permissions` and `discount_limits`, left for F7b (F2's `ALLOWED`). Owned by SYSTEM (1): `users`, `user_credentials`, `user_sessions`, `user_preferences`, `companies` (every row, its own included), the install-wide schedules and runs and their `audit_log` entries, which were `NULL`; `scheduled_jobs.company_key` is gone, names are unique per `(company_id, name)`. Each company's own rows: `currencies`, `units_of_measure` and the six `tax_*` tables (their codes unique per company); the child tables `gl_account_dimension_rules` and `gl_dimension_set_entries` repeat their parent's company. `products` and `sales_invoice_lines` reference `tax_categories (company_id, code)`, since a code alone is no longer unique (the first composite key, ahead of F7c). In Java, `EntityDefinition.systemScope()` replaced `globalTable()` and `onlyWhereNull()`: `companyFor(requestCompany)` gives the company every generic read and write binds, SYSTEM for a SYSTEM-scoped entity (`User`, `SystemSchedule`, `SystemScheduleRun`), the request's otherwise; `noCompanyColumn()` (`Role`, `DiscountLimit`) goes with F7b. `AuditEntry.companyId`, the scheduler's rows and `JobType.allows` are a `long`, SYSTEM meaning install-wide (`JobContext.companyId()` stays empty for a system run; its request context is in company 1, no longer 0). Hand-written queries take the company: `TaxApi.calculate` / `isCategory`, `CurrencyResolver.currency`, the base-currency and exchange-rate joins (`cu.company_id = c.id`), the GL dimension rules and set entries and the GL reports' join on them. Reads of SYSTEM-owned tables (users, sessions...) get no `company_id = 1` filter: it would filter nothing. Tests: `seed/tax.sql` became `CanadianTaxSeed`, applied by `TestSeed.company()` to every test company (decided); `TestSeed.currency` / `unit` take the company; the seeding class stays in test support, since nothing outside the tests creates a company until F11 (decided). Behaviour changes: a company sees and edits only its own currencies and units (the reference-data tests now say so), and the README's first-user SQL writes `company_id`. Left for F7c: a member of the SYSTEM company reaches the system schedules and runs through the company schedule routes too (they are company 1's rows), with `scheduler.manage` instead of `scheduler.system.manage`; the SYSTEM-company request rule closes it.
- **F7b (2026-12-10).** `roles`, `role_permissions` and `discount_limits` have `company_id NOT NULL`; role codes are unique per `(company_id, code, live_key)`. `roles` has `UNIQUE (company_id, id)`, and `role_permissions`, `user_company_roles` and `discount_limits` reference it with composite foreign keys, so the database refuses a membership holding another company's role (the second composite key, ahead of F7c). F2's `ALLOWED` is empty; its `LIVE_KEY` rule no longer asks a unique key containing `id` to end with `live_key` (F7c adds `(company_id, id)` everywhere). V2's `ADMINISTRATOR` belongs to the SYSTEM company; a working company gets its own (README SQL, `TestSeed.company()`, until F11). In Java, `Role` and `DiscountLimit` are ordinary company-scoped entities: `noCompanyColumn()` and `defineWithoutCompany` are gone, and with them every `companyColumn() != null` branch in the platform (the column is never null now). Every role query takes the company (`RoleRepository`, `AccessRepository`, `UserAccountRepository.findRoleGrants`, `PricingRepository.discountLimits`); `assign-role` looks the code up in the target company; a role change checks and audits its own company only (`RoleRepository.companiesUsing` is gone). Cross-company actions (`CrossCompanyAccessService`): `POST /access/users/{id}/assign-role {role, companies}` adds the role with that code in each company; `POST /access/users/{id}/copy-access {from, to}` replaces each target's roles (by code) and overrides with the source's, not the membership's enabled flag. One transaction; each company needs `users.access.manage` there (`.read` for `from`), else `403 CANNOT_MANAGE_COMPANY`, checked before anything else; what is added in a company must be held there, the usual `AccessChecks` hold in each. **Install administrator** (decided here, to confirm): whoever holds `users.access.manage` in the SYSTEM company, not any member of it; they may act in every company and give from what they hold in SYSTEM. Plain routes, not record actions: `ActionParam` has no list type for the companies. `MemberView` gained `companyId`. Not built: copying a role's definition to the same code in other companies (the plan's "if it becomes tedious"). Test seeds: `role(company, id, ...)`; a role used in two companies became two rows (id + 100). Docs: API_GUIDE §12, README and DEPLOYMENT (one copy of the first-user SQL, in the README; DEPLOYMENT's had been stale since F6); API_GUIDE no longer calls currencies and units install-wide (stale since F7a).
- **F7c (2026-12-10).** The 29 company-scoped tables something references have `UNIQUE (company_id, id)` (`uq_<table>_company_id_id`), and every reference between company-scoped tables is composite, `FOREIGN KEY (company_id, x_id) REFERENCES t (company_id, id)` (86 of them, the GL link tables and the self-references included; the single-column `KEY`s on those columns became `(company_id, x_id)`): the database refuses a row pointing into another company. References to `users` and `companies` stay single-column. F2's new `COMPANY_FK` rule checks it (a foreign key to any other table pairs `company_id` with `company_id`); no code wrote a mismatched row. **The SYSTEM-company request rule**: a module declares `ERPModule.servesSystemCompany()` (`users`, `system.scheduling`); `ModuleHost` hands it `Routes.alsoInSystemCompany()`, as it does `/meta` and `/home`, whose handlers mark the request; `AuthFilter` answers any other route `403 SYSTEM_COMPANY` in company 1, and there keeps only the permissions those modules and the platform declare, so `/meta`, `/home` and every check show and allow nothing else (the access rules still read the stored grants). **Schedules merged** (decided): `systemSchedule`, `systemScheduleRun`, `/scheduler/system-*` and `scheduler.system.read` / `.manage` are gone; the install-wide schedules are the SYSTEM company's `schedule` rows, with `scheduler.schedule.*` held there; `jobKey` lists every job type, `/scheduler/job-types` those the request's company may schedule (`JobType.allows`); a run's `errorDetail` needs `scheduler.schedule.manage`; labels are `schedule.value.jobKey.*` only. This closes F7a's leftover (a SYSTEM member reaching the system schedules through the company routes: that is now the only way). **User accounts stay reachable from every company** (decided, against this plan's "users are system resources"): a company's access admin still creates the users it adds. `/auth/login` marks the SYSTEM company `isSystem`; without a default, a request goes to the user's only working company before SYSTEM, and joining SYSTEM never sets it as the default. Install administrator stays as F7b put it: `users.access.manage` in SYSTEM for the cross-company actions; any SYSTEM member reaches what its roles give there. Docs: API_GUIDE §2, §4, §7, ARCHITECTURE §16.7, §16.11, §17.5, §23.4, README (`assign-role ADMIN SYSTEM ADMINISTRATOR`), CLIENT_UPDATES, the Postman collection (`companyId` 2, stale since F6; the scheduler requests in `{{systemCompanyId}}`). Follow-up: with one definition per table, `ScheduleRecord` / `ScheduleColumns` and `RunRecord` / `RunColumns` were folded into `Schedule` and `ScheduleRun`, whose fields are static constants like any entity's (`Schedule.JOB_KEY`); no behaviour change.
- **F11a (2026-12-11).** A company is filled from setup profiles (ARCHITECTURE.md §34). Files: `modules/src/main/resources/company-setup/profiles.json` and `<profile>/<resource>.json`, in `modules` rather than `app` because the module tests need them (decided). **JSON with comments** (decided: one parser, the API's own mapper, and comments where YAML's were wanted); a text may be given per language and the company gets its `defaultLanguage`'s; **references by code** (decided): a reference field may hold the target's code (its title field), looked up in the company. Profiles: `base` (the `ADMINISTRATOR` role, units of measure; the base currency is derived from `baseCurrencyCode` and named in the company's language, decided, so `base` has no currency file), `ca-tax` (the old `CanadianTaxSeed`, deleted, with French and English names) and `ca-accounts` (12 accounts and the sales and inventory setup on them); none requires another. Modules declare their resources in a new phase, `ERPModule.registerSetupSteps(CompanySetupSteps, services)`; the generic ones go through the entity's or document's create path (`EntityEndpoints.create`, `DocumentEndpoints.create`, split out of the HTTP handlers), the others through an **in-transaction method** of their service (decided over an ambient transaction): `RoleService.createForSetup` (undeclared permissions dropped with a warning, the open question below), `AccountService.createForSetup`, and `TaxSetupService` for the five `tax-*` resources, the tax tables' first write path (it writes no audit history, decided, like the missing tax admin). `CompanySetupApi.create` inserts the company (audited `CREATED`) and applies the profiles in one transaction; `setUp` fills an existing empty company. Errors are 422 with the row's place (`ca-tax/tax-rates[3].percent`). The generic writes need the route rules (record rules, documents) that modules register with their routes, so `ModuleHost.registerResources()` registers them without serving, for the CLI (`Routes.unserved()`; `ResourceCatalog.isFrozen()` guards it). CLI `create-company key=value... profiles=...`; the README's first-company SQL became that command (the first user is still SQL), likewise DEPLOYMENT and API_GUIDE §14. Tests: `TestSeed.company()` inserts the row and calls `setUp` with `ca-tax` (`WITH_ACCOUNTS` adds `ca-accounts`; the sales and inventory tests dropped their own chart and setup for it); every test looks ids up by code (`MySqlTestStack.idOf`, `TestSeed.idOf`): currencies, units, roles and accounts no longer have fixed ids (`administratorRoleId`'s offset is gone). New: `SetupProfilesTest`, `CompanySetupMySqlTest`. Behaviour changes: a test company's base currency is named by the JDK ("Dollar canadien" for a French company), and a company whose base currency is USD gets its USD row from setup. No production bug found. `TaxModule` takes a clock.

- **F11b (2026-12-11).** Install administration of companies, a new module `system.companies` (`CompaniesAdminModule`, listed last) serving the SYSTEM company (decided over routes on the company module checking SYSTEM grants by hand): `GET /system/setup-profiles`, `POST /system/companies` (the company's fields and `profiles` in one body, `201`), `POST /system/companies/{id}/apply-profiles`; permissions `system.company.create` and `system.company.setUp`, held in SYSTEM. In any other company they answer `403 SYSTEM_COMPANY_REQUIRED` whatever the roles hold, since a working company's `ADMINISTRATOR` holds every declared permission. A new company has no members (decided: no `administrators` field); the install administrator gives roles with the cross-company `assign-role`, to someone else (`requireNoSelfGain` holds for install administrators too, checked by the test). **Setup only adds** (decided: skip by code, per step, not "refuse if any exists"): `SetupStep.existing` names a row the company already has, which is skipped and reported (`Result.skipped`, with `created`), never changed. Known by the entity's unique title field (`EntitySetupStep`, which now refuses an entity without one), `EntitySetupStep.onePerCompany` for the sales and inventory setups, `code` for roles and the tax code tables, `accountNo`, a series' `documentType` and `code` (deleted ones included), and for a tax rule an overlapping rule of its jurisdiction and category. `CompanySetupApi.setUp` became `apply`, for any working company: it locks the company's row (`FOR UPDATE`), `422 NOT_A_WORKING_COMPANY` for SYSTEM, `404` for none. **Number series** (decided: a step, though no shipped profile uses it yet): `number-series.json` goes through `NumberingService.createSeriesForSetup`, the POST's checks without the permission. Not done: `retail-pos` (waits for the POS) and `demo-data`. The CLI prints what it skipped; no `apply-profiles` command (the API covers it). Found on the way, F11a's omissions: no French text for `UNKNOWN_PROFILE`, `UNKNOWN_CURRENCY` or `OVERLAPPING_RULE` (added, with `NOT_A_WORKING_COMPANY` and `SYSTEM_COMPANY_REQUIRED`). `SYSTEM_COMPANY`'s message now lists companies. Docs: ARCHITECTURE §34 (§34.5 new), §16 SYSTEM-company paragraph and error table, API_GUIDE §12b (new), §2, §4, §14, README, CLIENT_UPDATES.

---

## Ground rules while this lasts

- **Data is disposable.** Reset the dev and test databases whenever the schema changes: `./dev deps reset`. The staging database (last deployed at V23, never used for real) is dropped before its next deploy, since the squashed history won't validate against it.
- **The baseline is edited in place** from F1 until F12. "Never edit an applied migration" (§12) is suspended until then: no `ALTER TABLE` migrations on top of a schema that has never shipped. F12 restores the rule.
- **No new features.** Fixing a bug found along the way is fine; log it in the session's commit.
- **Each session ends green and merged:** `./mvnw verify -Dtests.requireDb=true -Dtests.requirePdf=true`, then the usual branch merge.

---

## What stays in the database

The general rule (asked for on 2026-12-09): validation and logic live in Java; the database keeps as little as possible besides foreign keys. Where to draw the line:

| Kept | Why |
| --- | --- |
| Primary keys, foreign keys | Asked for. |
| `NOT NULL` | Part of the column's type, not a rule. Cheap, and it catches a forgotten column in a hand-written insert. |
| `UNIQUE` keys | **Push-back: kept.** Uniqueness can't be enforced in code alone: two transactions both check "no product with code X", both see none, both insert. Only a lock on every insert, or the database, prevents that. A duplicate is already mapped to a field error (1062, §5.3), so the code checks first for a friendly message and the key is the safety net. |
| Indexes | Performance only. |

| Removed | Moves to |
| --- | --- |
| `CHECK` constraints (55) | Field validation and each module's `*Rules` (F3) |
| `ENUM` columns (10) | Java enums in `VARCHAR` (F4) |
| Column `DEFAULT`s (93 besides `version` and the timestamps), `DEFAULT CURRENT_TIMESTAMP` | Values set by the entity framework or the repository |
| `ON UPDATE CURRENT_TIMESTAMP` (5 tables) | `updated_at` bound from Java, as §8.4 already says |
| `ON DELETE CASCADE` (`user_preferences`) | An explicit delete in the code that deletes the parent |
| Generated columns (`live_key`, `lookup_key`, `company_key`, `name_key`, `default_key`) | Plain columns written by the code (F5) |

---

## F6. The SYSTEM user and company; `created_by` never null (done)

**Current state.** `created_by` is nullable on `companies`, `currencies`, `units_of_measure`, `roles`, `number_series`, `scheduled_jobs`, `user_companies`, `user_company_roles`, `user_permission_overrides`: V4 seeds a role and the first company before any user exists (ARCHITECTURE.md, "Rules to remember"). 24 tables have no `created_by` at all (logs, link tables, seeded `tax_*` tables, `inventory_balances`...). `audit_log.user_id` is `NULL` for CLI commands. The SYSTEM user is inserted with `MAX(id)+1` (Open gaps).

**Decision (proposed).**
- The first migration seeds, at fixed ids, the **SYSTEM company** (id 1) and the **SYSTEM user** (id 1, disabled, no credentials). They point at each other (`created_by = 1`, `company_id = 1`), so that one insert pair runs with foreign key checks off; nothing else does.
- Every seed row after that has `created_by = updated_by = 1`.
- The CLI commands (`set-password`, `assign-role`) act as SYSTEM, so `audit_log.user_id` becomes `NOT NULL` too.
- `SystemActor` uses the fixed id; the `MAX(id)+1` insert goes away.
- **Every table gets `created_at` and `created_by`**, logs and link tables included: one rule with no exceptions is easier to keep than a list. Tables that are never updated (posted ledger, logs) don't get `updated_*` or `version`; that list stays in "Rules to remember". `audit_log.user_id` is renamed `created_by`.

**Done when.** F2 finds no nullable or missing `created_by`, and "Rules to remember" no longer has the install-wide exception.

---

## F7. `company_id` on every table

**Current state.** 18 tables have no `company_id`: `companies`, `currencies`, `units_of_measure`, `users`, `user_credentials`, `user_sessions`, `user_preferences`, `roles`, `role_permissions`, `discount_limits`, the six `tax_*` tables, `gl_account_dimension_rules`, `gl_dimension_set_entries`. It is nullable on `scheduled_jobs`, `scheduled_job_runs` and `audit_log` (`NULL` meaning install-wide). `idempotency_keys`, `outbox`, `user_company_roles` and `user_permission_overrides` have the column but no foreign key.

**Push-back: the SYSTEM company fits some of these tables, not all.** It is right for what is truly install-wide: users, their credentials, sessions and preferences, the companies themselves, install-wide jobs (`scheduler.prune-runs`, `audit.prune`, `outbox.prune`) and their runs, and what those write to `audit_log`. It is the wrong owner for **currencies, units of measure and tax data**. If they belong to SYSTEM and are shared by every company, any company's admin who edits the dollar's rounding changes it for all, and a company can't have its own. Shared rows also break the company-consistency foreign keys below. Recommended instead: they become ordinary per-company tables, filled when a company is created from the setup profiles it chooses (F11).

**Roles: per company (decided 2026-12-09).** This reverses §16.2, where roles were install-wide so that "Accountant" meant the same in every subsidiary. Each company owns its roles and can change them without affecting the others. An accountant working for several companies still works:
- **Identity and memberships don't change.** A user is install-wide (owned by SYSTEM) and has one membership per company, with that company's roles (§16.2). Picking the company per request (§16.7) stays as it is.
- **The same role code in every company.** Roles come from the setup profiles (F11), so every company created from them has an `ACCOUNTANT` role with the same code. "Accountant in companies 1, 2 and 3" is three assignments of the role with that code.
- **Assigning across companies in one action.** The access admin gets "give this user role `ACCOUNTANT` in companies 1, 2, 3" and "copy this user's roles and overrides from company 1 to company 2". It runs as one transaction and checks, for each target company, that the requester may manage access there (or is an install administrator, a member of the SYSTEM company). The result is ordinary per-company rows, audited in each company.
- **Keeping role definitions alike is not automatic.** A change to `ACCOUNTANT` in company 1 stays in company 1. If that becomes tedious: an action "copy this role's permissions to the same code in companies ...", run on purpose, never a silent sync.
- `roles`, `role_permissions` and the assignment tables get the company's `company_id` with composite foreign keys, so a membership in company 2 can't hold a role of company 1.

**Decision (proposed).**
- Every table has `company_id BIGINT UNSIGNED NOT NULL`, foreign key to `companies`. Child tables too (`role_permissions`, `gl_dimension_set_entries`, `tax_group_lines`, lines of documents): repeating the parent's company is what makes the next point possible.
- **Company-consistency foreign keys.** Each referenced table gets `UNIQUE (company_id, id)`, and references become composite: `FOREIGN KEY (company_id, customer_id) REFERENCES customers (company_id, id)`. The database then refuses an invoice of company 2 pointing at a customer of company 1, whatever the code does; this closes the Open gap on the GL link tables (V11, V13) and covers hand-written repositories. `WriteExecutor` keeps its own check, for a readable error. References to SYSTEM-owned tables (`created_by` to `users`) stay single-column.
- **The SYSTEM company in requests.** A membership in the SYSTEM company is what "install administrator" means. A request in the SYSTEM company reaches only system resources (users, companies, install-wide jobs); a request in any other company reaches only its own. That replaces today's special cases for install-wide rows (`scheduler.system.read`, V36). The SYSTEM company is never offered as a working company in the client, and it never has books.
- `companies.company_id` is 1 (SYSTEM) for every row, the SYSTEM row included. Odd but uniform; the alternative is the only exception to F2.
- Each entity declares its scope in Java (`COMPANY` or `SYSTEM`), so `QueryTranslator`, `WriteBuilder` and `/meta` pick the right `company_id` without special cases.

**Steps (split 2026-12-09).** **F7b (done)** and **F7c (done)** as well. **F7a (done):** each entity declares its scope (`COMPANY` or `SYSTEM`); every table gets `company_id NOT NULL` with its foreign key; every hand-written repository query on these tables gets the `company_id` filter; currencies, units of measure and tax data become per-company rows. **F7b:** roles per company, with the cross-company assignment actions. **F7c:** `UNIQUE (company_id, id)` and composite foreign keys between company-scoped tables, then the SYSTEM-company request rule. Until F11 exists, the test stack and `./dev` fill a new company from the old seeds, moved into one Java seeding class.

**Done when.** F2 finds no table without a non-null `company_id` and no reference between company-scoped tables that isn't composite.

---

## F8. Permissions per action and per field

**What exists already.** More than it seems:
- **Per action:** every resource has `.read .create .update .delete`; business actions have their own (`sales.invoice.post`, `ResourceAction.permission`); so do reports, screens and job types; hand-written routes call `PermissionChecker.require`; per-record `_meta.can` tells the client what is allowed on each row (§16, §23.12).
- **Per field:** `Field.readPermission(...)` / `writePermission(...)`, declared like any permission (§16.3, §16.4), applied through `FieldAccess` by `QueryTranslator`, `WriteBuilder`, `EntityEndpoints`, `DocumentEndpoints`, `AuditHistory` (masked history), `/meta` and reference titles.

**What is missing.**
1. **Use.** Exactly one field in the codebase has a field permission (`ScheduleRun.ERROR_DETAIL`, scheduler runs). Nothing sensitive is restricted: product cost, margins, commission rates and entries, discount limits, sales staff.
2. **Coverage outside the generic routes.** To check, each with a test: reports, report and list PDFs, document prints (an invoice template could print a hidden field), exports, sales statistics, FactBoxes, KPIs and Role Center cues, hand-written repositories (GL views, posting results). Also: filtering, sorting or grouping on a field the user can't read must be refused, or the values leak through the filter.
3. **A guarantee that every route checks a permission.** A test that enumerates the registered routes and fails on one that checks none (a short explicit list for `/auth/*` and `/health`).
4. **Administration.** Role editing in `/meta` should show field permissions next to their resource, not as a flat list.

**Push-back: field permissions stay opt-in.** Declaring `read` and `write` for every field of every entity would make thousands of permissions nobody can administer. Fields stay open unless restricted (§16.3). If many fields share a reason, a **field group** (`masterdata.product.fields.cost.read` covering unit cost, last cost and margin) may be easier to administer than one permission per field; decide with the list from step 1.

**Not in scope, but next:** record-level access (a cashier sees only their store's sessions, a salesperson only their own sales). The POS (§33.12) will need it. It is its own design.

---

## F9. The event bus: how much to use it

An observation, not a refactor (2026-12-09).

**Current state.**
- Published: `EntityChanged` (every generic write), `JournalEntryPosted`, `SalesInvoicePosted`. The two domain events have **no subscribers**.
- Subscribers: 4, all synchronous, all on `EntityChanged`: the audit trail, primary barcodes (items), initial prices (pricing), and the company cache invalidation. **No async subscriber**, so the outbox has never carried a message (§18.8).
- The three module subscribers filter by entity name and changed field names as strings (`u.entity().equals(Company.DEF.name()) && u.changes().containsKey(...)`), and run on every write of every entity.
- Posting calls the GL, inventory and commissions directly, on purpose (§9, §28.1): the caller needs the result and owns the rules.

**What to decide.**
1. **A rule, written into §9:** call directly when the caller needs the result or must control the order and the failure; publish an event when the publisher shouldn't know who reacts. By that rule today's direct calls are right.
2. **Typed subscriptions:** `eventBus.onChange(Product.DEF, handler)`, or typed events per entity, so a handler doesn't match strings and a rename breaks the compile instead of the behavior.
3. **Where events should be used next:** cache invalidation for roles, memberships and overrides (check how `CachedCompanyAccess` is emptied today); emailing documents (the first async subscriber, PDF step 9); in the POS, the effects that only follow a sale (loyalty, notifications, statistics) rather than those that make it valid.
4. **Whether `SalesInvoicePosted` and `JournalEntryPosted` are worth keeping** until something listens, or are added back with their first subscriber.

---

## F10. Smaller items

Take any of these when they fit.
- **Decimal types.** Nine precisions in use: `(19,4)` 43 columns, `(19,6)` 4, `(19,2)` 4, `(19,3)` 1, `(20,10)` 2, `(9,6)` 4, `(9,2)` 2, `(7,4)` 3, `(5,2)` 5. Agree on a short list (amount, unit price, quantity, percent, rate, exchange rate), map the entity field kinds to them, and have F2 check it.
- **Jackson 2.17** is old (Open gaps): upgrade while nothing depends on its quirks.
- **`PasswordHasher.needsRehash`** is never called, so raising the iteration count never upgrades existing hashes (Open gaps): call it after a successful login.
- **Several instances** (Open gaps: in-memory login throttle, per-instance permission cache): not needed yet, but list what F7's SYSTEM company changes about them.

---

## F11. Setup profiles for a new company

_Done 2026-12-11 in two sessions, F11a and F11b (above, and ARCHITECTURE.md §34). The proposal below is kept as written; where the sessions decided otherwise (the folder is in `modules`; `base` has no currency file and no number series; `retail-pos` and `demo-data` not written) the Done entries say so._

**Decided (2026-12-09).** A new company starts from setup profiles it chooses, so each company can begin with what suits it, instead of one fixed set of seeds.

**Decision (proposed).**
- **A profile is data in the code base**, versioned with it: a folder under `app/src/main/resources/company-setup/<profile>/` holding one file per resource (currencies, units, tax, chart of accounts, number series, roles and their permissions, the sales and inventory setup...), in the same field names as the API.
- **Profiles are layers.** `base` is always applied (what every company needs to work: its currency, units, number series, setup rows, standard roles). Others add to it: `quebec-tax`, `canada-chart-of-accounts`, `retail-pos`, `demo-data`... A company chooses a list; later layers may add rows, never change ones from earlier layers, so the order doesn't matter beyond `base` first. Each profile states which others it needs.
- **Applied through the normal write paths** by a `CompanySetupService`, in the transaction that creates the company: field validation, audit, `created_by` = the person who created the company. A profile that fails validation fails the creation; nothing half-made is left.
- **Choosing.** The API to create a company takes the profile list; `GET` lists the available profiles with their descriptions and requirements, so the client can offer them. The CLI that creates the first company takes the same list.
- **Applying a profile later** (a company adds `retail-pos` when it opens a store) only adds rows whose code doesn't exist yet, and reports the ones it skipped. Possible from the start, or later; decide in the session.
- **Tests.** One test per profile applies it, with its requirements, to a fresh company and checks the company works (post an invoice, a journal). The MySQL test stack builds its companies from profiles, like production.

**Steps.** List what today's migrations seed and sort each row into a profile. Write the file format and the loader, then `CompanySetupService`, the create-company API and CLI, and move the test stack onto it. F1's seeds then leave the migrations.

**Open.** File format (JSON like the API, or YAML for comments; JSON keeps one parser). Whether permission grants in a profile name permissions that a module may not declare (a module not loaded): ignore with a warning, as for stored grants (§16.5).

---

## F12. Freeze

- Fold every decision above into ARCHITECTURE.md: "Rules to remember" (standard columns, the database line, enums, `live_key`), §5 (scope and unique keys on entities), §9 (when to use events), §16 (the SYSTEM company, roles per company and cross-company assignment, field groups), §17 (install-wide jobs), §24 (currencies and units per company), a new section for setup profiles (F11), soft delete and `is_enabled` in §5.3, and Open gaps (remove what was closed).
- Restore "never edit an applied migration", and say from which version.
- Deploy to staging on an empty database.
- Delete this file and its links.

---

## Decisions

- **2026-12-09: roles are per company** (F7), with cross-company assignment for users who work in several companies.
- **2026-12-09: soft delete stays, and every soft-deleted table also has `is_enabled`** (F5), except documents, their lines and the one-row setup tables (nine tables, confirmed in F5).
- **2026-12-09: one default number series per document type is a `default_key` column written by the code** (F5).
- **2026-12-09: a new company starts from setup profiles it chooses** (F11).

## Open questions

None.
