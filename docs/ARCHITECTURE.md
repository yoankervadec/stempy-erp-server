# Stempy ERP Server: Architecture Reference

The project's layout, layer rules and conventions, and the design of each part as built. The work in progress comes first, then the reference sections.

**Section numbers are cited from the code** (`// §23.5`, in about 160 files), so keep them stable: edit a section in place, and add a new part as a new section at the end.

_Last synced with the code: 2026-12-25 (the live carts in tables of their own, payments among the lines, §33.4, §33.5, §35.9), and before it 2026-12-23 (POS step 9d1, customer orders taken at the register, §33.8; POS step 9c, quotes at the till, §33.8; POS step 9b, back-office sales orders: the order, its posting, closing and the posted orders, §33.8, §35.9; POS step 9a, reservations allocated by a job, §30.5; POS step 7d, payments on account at the till, and the `apply-profiles` CLI command, §34; POS step 7c2, returns of sales on account and cheque limits, and 7c1, sales on account at the till, §33.15 step 7; receipt printing, §33.14; POS step 7b2, statements and the ageing, and 7b1, payments, §33.15 step 7; POS step 7a, balances and credit limits; POS step 6, units with conversions, §33.15 and §33.17; POS steps 4a to 5c, §33.15, with §33.10 and §28.7; posted invoices and the sales register, §28.12; inventory step 6, §30.11; the foundation work: §35, §16, §9, §34)._

**Stack (root `pom.xml`):** Java 25 (enforced `[25,26)`), Maven multi-module, Javalin 7, Jackson 2.23, HikariCP 7, **MySQL 8** (Connector/J), Flyway 11, slf4j + logback, JUnit 6, ArchUnit; fastexcel (xlsx), JMustache (PDF templates), PDFBox (joining PDFs, §29.8), with Gotenberg (Chromium) as a separate container for PDFs (§29). Opaque server-side sessions, not JWT (§3.4). slf4j-simple is on the **test** classpaths only, so the server has exactly one SLF4J provider.

**Contents:** [Status and to-dos](#status-and-to-dos) · 1 Principles · 2 Layout · 3 Platform · 4 Modules · 5 Entities and queries · 6 `shared` · 7 Layer rules · 8 Code skeletons · 9 Events · 10 Testing · 11 ArchUnit · 12 Checklist · 13 GL essentials · 16 Users and permissions · 17 Scheduler · 18 Outbox · 19 Tax · 20 Audit · 21 Numbering · 22 General ledger · 23 Server-driven UI · 24 Currencies and units · 25 Company · 26 Customers · 27 Preferences · 28 Sales invoices · 29 PDFs · 30 Inventory · 31 Charges · 32 Prices and discounts · 33 Point of sale · 34 Company setup · 35 Schema conventions

---

## Status and to-dos

Update this block with every merge. Each line points at its design.

### Where we are (2026-12-22)

Everything marked done below is merged into `main` and pushed.

- **The POS** (§33.15) has its core and its returns: setup, drawer sessions, the cart, pay and complete, receipts, approvals at the till (steps 4a to 4f), then returns with and without a receipt, exchanges, post-voids, price adjustments and past prices (steps 5a to 5c, V22 to V24). §33.15 keeps what each step decided, and what they taught us for the next ones. Step 6, units with conversions (§33.17), is done (6a to 6c, V25 and V26). Step 7, sales on account (decided with the user 2026-12-19), is done: 7a balances and credit limits (V27), 7b1 payments, applications and reversals (V28), 7b2 statements and the ageing (no migration), 7c1 on account at the till (V30), 7c2 returns of a sale on account and cheque limits (V31), 7d payments on account at the till (V32). Step 8, tax-exempt customers and sales (decided with the user 2026-12-22), is done: 8a exemption types, customers and back-office invoices (V33), 8b exemptions at the till (V34). Step 9, customer orders (§33.8), split with the user 2026-12-23 into 9a to 9f: 9a, reservations (V35: documents say what they want, a job allocates every minute, §30.5), is done; 9b, back-office sales orders, split into 9b1 to 9b3: 9b1, the order itself (V36), 9b2, its posting (V37), and 9b3, closing and the posted orders (V38), are done; 9c, quotes at the till (V39), is done; 9d, taking a customer order at the register, split into 9d1 (the order) and 9d2 (deposits): 9d1 (V40) and 9d2 (V41) are done; 9e, fulfilling (V42), is done; 9f, changes and the end of an order, split into 9f1 (the end: cancelling, deposits given back, the posted orders) and 9f2 (editing an open order): 9f1 (V43) and 9f2 (V44) are done: step 9 is done. Next: step 10 (transfer orders), to plan with the user.
- **The desktop client** picks up the sign-in and the POS screens from `docs/CLIENT_UPDATES.md`, newest first. Receipt printing (2026-12-22, §33.14): the server writes the whole ESC/POS job; the desktop hands it to the Mac's print queue (a USB Epson TM-T88V), tested end to end by the user 2026-12-22. Next for the client: the on-account tender, its approvals and the cheque limit (CLIENT_UPDATES.md, 2026-12-22).
- **Sales documents** were redesigned with the user on 2026-12-14, before any of it was built: a POS sale is cash and carry (posted at once) or a **customer order**, which holds one sales order per source location and, for a pickup elsewhere, transfer orders to the pickup store (§33.8, steps 9 and 10). Every posting, back office included, writes a sales register entry (§28.12, built at 3b).
- **Staff and PIN sign-in** (2026-12-12): users are app accounts for the back office; employees with a PIN and a POS role sign in at the till (§36.6, §37). What it left for later is §37.7.
- **The foundation work** (2026-12-09 to 2026-12-11) rebuilt the schema and the framework under it before the POS; its decisions live in §35, §16, §9 and §34.

**Operations (no code)**
- **Staging deploy:** `feat/deployment` was merged unfinished on 2026-12-03 (AWS trouble at the time); check `./deploy.sh push` end to end (DEPLOYMENT.md). Its database is dropped before the next deploy: the baseline (reset again 2026-12-12) won't validate against the old history (§35.7). Then create the first company with `create-company` (README).
- **Turn PDFs on in staging:** move the VM to t4g.medium, set `COMPOSE_PROFILES=pdf` in the server's `.env`, push (DEPLOYMENT.md section 9). Until then every PDF is `503 PDF_UNAVAILABLE`.

**Client asks still open (§23.15)**
- **D17 attachments and notes** (needs a file store; the logo's `MEDIUMBLOB` approach doesn't scale to documents).
- **E POS:** the server side follows §33.15; the screens are the desktop's.
- Dropped: **B7 change feed** (lists refresh on demand). Not needed yet: **keyset paging** for infinite scroll (§23.15), only if big lists get slow. Shortcuts: not planned (the menu has them).

**PDFs (§29)**
- **Emailing documents** as PDF or HTML through the outbox (§18), receipts included. (The receipt model for thermal printing was built at POS step 4e, §33.14.)
- **Outbox admin API and its screen, with the first async subscription** (likely the emails above): list messages by status and subscription, one message with its error, retry a `DEAD` one, delete rows of a removed subscription, permissions `outbox.message.read` / `.manage`; then a screen in `/meta` like the scheduler's (§17.5, §23.12). Not before: nothing subscribes yet, so the table is always empty (§18.8).
- **A list PDF doesn't write out its filter** ("Filtrée : Oui" only): a readable form of nested and / or conditions, in the user's language.
- Later, as data: per-company document templates. If request size matters: subset the fonts to Latin (§29.7).

**Modules**
- Sales loose ends (§28.11): ship-to, foreign-currency payments, tax-included prices, a "credit this invoice" form (the creditable lines route of 5b is its data), zero-rated exports.
- **Inventory (§30)**: steps 1 to 4 and 6 done; step 5 (reservations) comes with sales orders (POS step 9), step 7 (transfer orders) with POS step 10.
- **Charges (§31)**, designed 2026-12-05: delivery and assembly fees as service products on lines; built with sales orders and the POS cart (step 11).
- **Templates (§34.9)**, designed 2026-12-19: record templates (saved values for a new product, location, customer...) first, then bundle templates (several resources at once, a company's roles included). `demo-data` waits for a products setup step (§34.6).
- Then vendors, purchasing, bank, fixed assets, approvals; each new document gets printing through `DocumentPrint` (§29.6 step 7), and `sales` (§28) is the pattern to copy.

### Progress

| Part | State | Where |
| --- | --- | --- |
| `platform/db`, `platform/web` (Javalin, errors, `RequestContext`), Flyway | done | §3 |
| Sessions, login throttle, `set-password` CLI | done | §3.4 |
| Session restore (`GET /auth/session`) | done 2026-12-12 | §3.4 |
| Multi-company users and RBAC; access admin API | done 2026-11-22 / 11-28 | §16 |
| Scheduler; outbox (its own loop) | done 2026-11-23 / 11-24 | §17, §18 |
| `shared.Money`, tax calculation, audit trail | done 2026-11-24 | §6, §19, §20 |
| Document numbering and its admin API | done 2026-11-25 | §21 |
| General ledger: accounts, periods, dimensions, journal entries, reports | done 2026-11-25 | §22 |
| Server-driven UI: catalog, `/meta`, translation, layouts, documents, GL pilot | done 2026-11-26 | §23.13 steps 1 to 9 |
| ArchUnit module and layer rules | done | §11 |
| Currencies, units, company settings and exchange rates, customers, user preferences | done 2026-11-27 | §24 to §27 |
| Money fields in the entity framework | done 2026-11-29 | §5.4 |
| Sales invoices and credit notes, posted to the GL | done 2026-11-29 | §28 |
| Client asks: quick hints, list and report export | done 2026-12-03 | §23.15 |
| Client asks: bulk actions (posting sales invoices) | done 2026-12-05 | §23.15 B8 |
| Client asks: work date, company and user time zones | done 2026-12-05 | §23.15 C13 |
| Client asks: report and field drill-downs, Navigate | done 2026-12-05 | §23.15 C10 to C12 |
| PDFs: reports, lists, company print settings and logo, invoices | done 2026-12-03 / 12-04 | §29 |
| PDFs: bulk print of selected documents | done 2026-12-05 | §29.8 |
| Client asks: field importance, counts, Role Center cues | done 2026-12-05 | §23.15 D14, D15 |
| Client asks: FactBoxes, sales statistics, KPIs | done 2026-12-05 | §23.15 D16 |
| Scheduler screen in `/meta` | done 2026-12-05, replaced 2026-12-08 | §17.5, §23.12 |
| Schedules and runs as resources (`visibleWhen` on layouts, `json` fields) | done 2026-12-08 | §17.5, §23.4, §23.7 |
| Number series screen in `/meta` | done 2026-12-05 | §21.7, §23.12 |
| Screen fields, per-row `_meta` (scheduler, numbering, members) | done 2026-12-05 | §23.12 |
| Client asks: attachments | open | §23.15 D17 |
| Inventory step 1: product fields, sites, locations | done 2026-12-05 | §30.11 |
| Inventory step 2: the ledger, balances, `InventoryApi.post` | done 2026-12-05 | §30.11 |
| Inventory step 3: setup, inventory journal, GL | done 2026-12-05 | §30.11 |
| Inventory step 4: availability and the ETA | done 2026-12-05 | §30.11 |
| Pricing steps 1 and 2: dated prices, price changes, fill actions, shelf labels | done 2026-12-06 | §32.9 |
| Product barcodes and the code lookup | done 2026-12-06 | §32.8 |
| Pricing step 3: discounts, reason codes, limits per role, approvals by PIN | done 2026-12-06 | §32.9 |
| Foundation: schema baseline and conventions, SYSTEM company, `company_id` everywhere, roles per company | done 2026-12-09 / 12-10 | §35, §16 |
| Foundation: route and field permissions, events, decimal types, setup profiles; baseline frozen at V9 | done 2026-12-11 | §16.3, §16.4, §9, §35.6, §34, §35.7 |
| Tax admin routes: jurisdictions, categories, rates, groups, rules (V10) | done 2026-12-11 | §19.6 |
| Workstations: computers, peripherals, pairing, `X-Device-Key` (V11) | done 2026-12-12 | §36 |
| Staff A1: schema reset (V1 to V13), `staff` module, employees as sales staff, back-office approvals removed | done 2026-12-12 | §37, §32.7, §35.7 |
| Staff A2: POS roles, the `pos.*` permission split, employee PINs, `StaffApi.checkPin` | done 2026-12-12 | §37.5 |
| Staff B1: a workstation's store, store accounts, `WorkstationKeys`; devices after inventory | done 2026-12-12 | §36.6 |
| Staff B2: the `pos` module, POS sign-in and sign-out, POS sessions in the `AuthFilter`, `EmployeeAccess` | done 2026-12-12 | §37.6 |
| Inventory step 6: sales invoices and credit notes move stock and post COGS, one location per invoice (V14) | done 2026-12-14 | §30.11 |
| POS 4a: POS setup, tender types, stores, registers, the `pos` profile (V15) | done 2026-12-14 | §33.15 |
| POS 4b: drawer sessions, cash movements, X and Z reports (V16) | done 2026-12-14 | §33.15 |
| POS 4c: the cart, suspend, resume, void, the register catalog (V17) | done 2026-12-15 | §33.15 |
| Posted sales invoices and the sales register (V18) | done 2026-12-15 | §28.12, §33.15 step 3b |
| POS 4d: payments, complete, the customer ledger (V19) | done 2026-12-15 | §33.6, §33.15 step 4d |
| POS 4e: receipts (model and layout), reprints, the electronic journal (V20); ESC/POS printing on the desktop | done 2026-12-16 (server) | §33.14, §33.15 step 4e |
| Receipt printing: the server writes the ESC/POS job; printers on the computer (a print queue), 512-dot 80 mm paper, the test page (V29) | done 2026-12-22 | §33.14, §36.2 |
| POS 4f: approvals at the till, limits per POS role, discounts and price overrides on the cart (V21) | done 2026-12-16 | §32.7, §33.15 step 4f |
| POS 5a: returns with a receipt, refunds, the credited-line rule (V22) | done 2026-12-17 | §33.10, §28.7, §33.15 step 5a |
| POS 5b: exchanges, post-voids, returns without a receipt (V23) | done 2026-12-17 | §33.10, §33.15 step 5b |
| POS 5c: price adjustments and past prices (V24) | done 2026-12-17 | §33.10, §33.15 step 5c |
| POS 6: units with conversions, master data, sales lines, journals and prices (V25, V26) | done 2026-12-19 | §33.17, §33.15 step 6 |
| POS 7a to 7b2: balances and credit limits, payments and applications, statements and the ageing (V27, V28) | done 2026-12-19 | §33.15 step 7 |
| POS 7c1: sales on account at the till, the credit check and its approval, the balance on the receipt (V30) | done 2026-12-22 | §33.15 step 7c1 |
| POS 7c2: returns, post-voids and price adjustments given back to the account first; cheque limits per store (V31) | done 2026-12-22 | §33.15 step 7c2 |
| POS 7d: payments on account at the till, applied oldest first, on the X and Z reports and the receipt (V32) | done 2026-12-22 | §33.15 step 7d |
| POS 8a: tax exemption types, the customer's exemption, exempt back-office invoices and credit notes, the exempt sales report (V33) | done 2026-12-22 | §19.7, §33.15 step 8a |
| POS 8b: tax exemptions at the till: the cart's exemption, its invoice and credit notes, the receipt, exempt sales on the X and Z reports (V34) | done 2026-12-22 | §19.7, §33.15 step 8b |
| Sales documents redesign: customer orders holding sales and transfer orders | designed 2026-12-14 | §33.8, §35.9 |
| Vendors, AR, AP, purchasing, inventory, bank, fixed assets, approvals | open | §4.3 |
| Metrics (Micrometer) | open | §12 |

### Open gaps (cross-cutting)

Each section also ends with its own "Known gaps and limits": §5.4, §16.15, §17.9, §18.8, §19.5, §20.8, §21.11, §22.11, §23.14, §24.4, §25.6, §26.4, §27.4, §28.11.

- **Login throttling** keys failures on user + client IP. Behind Caddy the IP is now the real one (`server.behindProxy=true`, taken from `X-Forwarded-For`). Since 2026-12-12 an attempt is counted before the hash check (`LoginThrottle.reserve`), so parallel attempts stop at the limit. Still missing: a per-user cap independent of IP.
- **Only with several instances** (listed 2026-12-11; nothing needed while there is one). The scheduler and the outbox already share the database safely (leases, `SKIP LOCKED`, tested with two instances), and so do sessions and idempotency keys (MySQL). Two things are per instance:
  - **The login throttle** (`LoginThrottle`, in memory): each instance counts its own failures, so N instances allow N times the attempts. Its keys (user and IP for a login, `password-change|<user>`) name a user, never a company: users are install-wide (the SYSTEM company's rows, §35.3), so a shared store keys them install-wide too.
  - **The permission cache** (`CachedCompanyAccess`): a change made on one instance reaches the others after `auth.permissions.cacheTtl`. The SYSTEM company widens what one change touches: a cross-company `assign-role` or `copy-access` (§16.15) changes one user in several companies, and an install administrator's grants in SYSTEM decide what they may do in every company. `invalidateUser` already drops all of a user's companies, so a shared invalidation needs only per-user and "all" signals, no per-company one. The command line is already "another instance": `assign-role` (the first install administrator's `assign-role ADMIN SYSTEM ADMINISTRATOR` included) and `set-password` reach a running server only after the TTL; `create-company` needs nothing, since a new company has no members.
- **Hand-written GL lookups by id** filter on `company_id` in SQL, so another company's row is never returned or changed. A locking read can still wait on another company's locked row with that id (InnoDB locks the row before checking the condition); harmless, and short.
- **Smaller ones:** a query body's unknown top-level keys are ignored (`QuerySpecParser`: `orderBy` instead of `sort` gives an unsorted list, no error); one query per dimension set in the account ledger and the journal entry view; no upper bound on `offset`; no security headers (`X-Content-Type-Options`, `Cache-Control`); a CORS preflight skips `RequestIdFilter.after` (the request id stays in that thread's MDC); `/health/ready` hits the database on every call; period close/reopen take no `version` (the same-status check stops a double close).

**Rules to remember** (not gaps, but easy to break; the schema's in §35):
- **Never edit an applied migration** (§35.7): the baseline froze at V9 on 2026-12-11 and was reset once more, on purpose, on 2026-12-12 (V1 to V13); `MigrationChecksumsTest` fails on an edited file. A schema change is a new migration after the last (V34, 2026-12-22), registered in `MigrationChecksumsTest`.
- **The database keeps keys, `NOT NULL` and indexes** (§35.1): no `CHECK`, column `DEFAULT`, `ON UPDATE`, cascade, `ENUM` or generated column. Values, ranges and cross-column rules live in field validation and the `*Rules` / services, each with a test.
- **Every table has `company_id` and `created_by` `NOT NULL`** (§35.2, §35.3), and references between company-scoped tables are composite (`(company_id, x_id)`). Install-wide rows are the SYSTEM company's (id 1).
- **Soft-deleted tables have `live_key`, ending every unique key, and `is_enabled`** (§35.5).
- **Four decimal types** by `DecimalKind`, **`DATETIME` holding UTC**, times bound from Java (§35.6).
- **No unique `(invoice_id, line_no)` on document lines.** Line numbers follow the array's order on every save, and MySQL checks a unique key row by row (no deferred constraints), so reordering two lines would collide. `gl_journal_lines` has one because entries are written once.
- **Before merging to main:** `./mvnw verify -Dtests.requireDb=true -Dtests.requirePdf=true` (no CI).

---

## 1. Guiding principles

1. **Package-by-module at the top level, package-by-layer inside each module.** Business domains (sales, gl, inventory...) never bleed into each other; inside each, the layers are consistent.
2. **Three-layer business flow:** Orchestrator -> Operation -> Repository.
3. **`UnitOfWork` is passed explicitly** to every layer. No hidden ThreadLocal state, so every method's dependencies are visible in its signature and tests are trivial.
4. **Modules talk to each other in exactly two ways:**
   - Direct call to another module's _public API_ (an interface published in the `ServiceRegistry`, e.g. `UsersApi`).
   - Domain events (something happened, react if you care): `SalesInvoicePosted`, `JournalEntryPosted`, `EntityChanged`.
   - Entities may also declare **relations** to another module's entity (`Product.CREATED_BY_REL -> User.DEF`) for read-side filtering/sorting. That is a data dependency, so module order in `AllModules` matters (§4.1).
5. **Financial side effects are synchronous and in-transaction.** If a GL posting fails, the originating business transaction fails too. Non-critical work (emails, webhooks, search indexing) goes through the outbox and is processed asynchronously.
6. **Business code is HTTP-agnostic.** It throws `ErpException` subclasses carrying an `ErrorCategory`; only the web layer maps categories to status codes.
7. **Wiring is explicit and fails fast at startup.** Registries (`EntityRegistry`, `ServiceRegistry`, `EventBus`) are filled during startup, then frozen. No classpath scanning in production.
8. **Boundaries are enforced by tests (ArchUnit, §11), not by memory.**

---

## 2. Top-level layout

### 2.1 Maven modules

```
stempyerpserver/                 (parent POM, groupId com.lesconstructionssapete)
├── shared/      stempyerpserver-shared     Tiny generic value types, no dependencies: Money, CanadianAddress (§6).
├── platform/    stempyerpserver-platform   Infrastructure + Flyway migrations. No business logic.
├── modules/     stempyerpserver-modules    Business domains.
├── app/         (app jar)                  Main: argument dispatch; AppSettings (config sources); CLI commands.
└── docs/                                   This file, API_GUIDE.md, DEPLOYMENT.md, CLIENT_UPDATES.md, postman/.
```

**Maven dependency chain (enforced by the build):**

```
app  ->  modules  ->  platform  ->  shared
```

Because these are separate Maven artifacts, `platform` **cannot** import from `modules` and `shared` cannot import from either: the compiler enforces the top-level direction. What Maven does _not_ enforce is isolation **between** business modules (they all live in one `modules` artifact); that is ArchUnit's job (§11).

### 2.2 Java packages

Root package: `com.lesconstructionssapete.stempyerpserver`

```
com.lesconstructionssapete.stempyerpserver
├── app/            Main.java, SetPasswordCommand.java, config/AppSettings.java
├── platform/       config, db, entity, query, write, error, events, module, security, web, i18n,
│                   scheduler, audit, numbering, idempotency, pdf
├── modules/        Operation.java, AllModules.java, common/ (Entities), + one package per business module (§4.3)
└── shared/         Money, CanadianAddress
```

**Allowed dependency direction between business modules:**

```
modules.X  ->  modules.Y.events          (event contracts only)
modules.X  ->  modules.Y.<Y>Api          (explicitly public service only)
modules.X  ->  modules.Y.<Entity>.DEF    (entity relations, read side only)
```

### 2.3 Configuration

| Source                                          | Holds                                                                    |
| ----------------------------------------------- | ------------------------------------------------------------------------ |
| `app/src/main/resources/application.properties` | `server.port`, `server.cors.origins` (§23.10), `server.behindProxy` (trust `X-Forwarded-*`, DEPLOYMENT.md), `auth.*` session / login policy and permission cache, `scheduler.*` (§17.6), `outbox.*` (§18.6), `audit.retention` (§20.6), `pdf.*` (§29.6) |
| `platform/src/main/resources/db.properties`     | `database.pool.*`, `database.autonomousPool.maxSize`, `database.url.params.*` (JDBC URL), `database.mysql.performance.settings.*` (driver properties) |
| `.env` (repo root, git-ignored, optional) + environment | Secrets & per-machine: `DATABASE_HOST/PORT/NAME/USER/PASSWORD`, `TEST_DATABASE_NAME`, `PDF_URL`; in production `DATABASE_USE_SSL`, `DATABASE_SSL_MODE`, `DATABASE_ALLOW_PUBLIC_KEY_RETRIEVAL` (override the matching `database.url.params.*`). Overrides the files on a shared key. |

`app.config.AppSettings.load()` merges the three into one (a missing `.env` is fine: a container sets real environment variables) `platform.config.Settings` (typed getters: `get`, `getInt`, `getLong`, `getDuration`, `byPrefix`; a missing or malformed value fails with the key name). Each config record reads its own keys from it: `DatabaseConfig.from(settings)`, `AuthSettings.from(settings)`, `SchedulerSettings.from(settings)`. Anything absent keeps the record's default. Tests build `Settings.of(map)` / `Settings.fromClasspath("db.properties")` instead.

---

## 3. `platform/` (infrastructure)

```
platform/
├── config/                         Settings: merged config with typed getters (§2.3).
├── module/
│   ├── ERPModule.java              The contract every business module implements (see §4.1).
│   ├── ServiceRegistry.java        Startup-time lookup of platform services + modules' public APIs.
│   │                               Register under an interface; freeze(); never passed below XxxModule.
│   ├── ModuleHost.java             Runs the module phases (entities, services, handlers, jobs, routes + web server) for Main AND tests;
│   │                               startScheduler() runs jobs (server mode only).
│   └── ServiceNotFoundException.java  Wiring bug at startup (hints at module order in AllModules).
│
├── db/
│   ├── UnitOfWork.java             One transaction on one pooled connection (autocommit off).
│   │                               commit()/rollback()/close(); close() without commit = rollback.
│   │                               withSavepoint(...) / runInSavepoint(...) for "skip the failures" batches.
│   ├── UnitOfWorkFactory.java      begin()/beginReadOnly() for manual control;
│   │                               execute()/run()/executeReadOnly() = commit-on-success, rollback-on-throw.
│   ├── DataSources.java            HikariCP pool from a DatabaseConfig (autocommit off, driver properties).
│   ├── DatabaseConfig.java         Plain record: jdbcUrl, credentials, pool settings, driver properties.
│   │                               of(...) = dev defaults; withPool/withDriverProperties. toString hides password.
│   ├── DatabaseMigrator.java       Flyway migrate(DatabaseConfig) from classpath:db/migration, run before the pool is opened.
│   ├── DataAccessException.java    Unchecked SQLException wrapper; isRetryable() = deadlock / lock wait.
│   └── Jdbc.java, Timestamps.java  Repository helpers (§6, §8.4); Timestamps.wholeSeconds(clock) too.
│
├── entity/                         Declarative entity metadata (see §5)
│   ├── EntityDefinition.java       Table, fields, relations, company scope, soft delete, version, mapper.
│   ├── Field.java                  API name <-> column, type, validation, filterable/sortable,
│   │                               readOnly/internal, read/write permissions.
│   ├── FieldType.java              STRING, LONG, DECIMAL, BOOLEAN, DATE, INSTANT, enums:
│   │                               JDBC read/bind, JSON coercion, allowed operators.
│   ├── Operator.java               equals, notEquals, gt/gte/lt/lte, in, contains, startsWith, like, isNull.
│   ├── Relation.java               MANY_TO_ONE / ONE_TO_MANY, lazy target (no init cycles).
│   ├── FieldAccess.java            Per-request "may read / may write this field".
│   ├── CurrencySource.java         Where a money field's currency is: company, own field, parent's (§5.4).
│   ├── CurrencyResolver.java       Currencies id / company -> java.util.Currency; a module implements it.
│   ├── EntityRegistry.java         All entity DEFs; freeze() validates every DEF and relation target.
│   └── EntityDefinitionScanner.java  TEST-ONLY: finds classes with a DEF constant (no startup scanning).
│
├── query/                          Safe client-driven SQL (see §5), and typed server SQL (§8.4)
│   ├── QuerySpecParser.java        JSON body {where, sort, page} -> QuerySpec. Shape + limits only.
│   ├── QuerySpec.java, FilterNode.java   Parsed query (and/or/not/condition tree).
│   ├── QueryLimits.java            Caps: depth 4, 20 conditions, 3 sorts, page ≤ 200 (default 50), ...
│   ├── QueryTranslator.java        QuerySpec + EntityDefinition -> parameterized SELECT. Adds company
│   │                               and soft-delete predicates first; to-one = LEFT JOIN, to-many = EXISTS.
│   ├── QueryExecutor.java          Runs an SQLQuery, maps rows, returns entities or visible-field maps.
│   ├── Select, Update, Insert      Repositories' typed single-table reads and server writes (§8.4), from
│   │                               the entity's DEF and Condition (entity/); Statement renders and runs them.
│   └── SQLQuery.java, SQLUpdate.java, Bind.java
│
├── write/                          Generic writes (§5.3): WriteBuilder (pure checks), WriteExecutor (in the
│                                   transaction), EntityChanged (the event), FieldChanges, MoneyCurrencies (§5.4).
│
├── error/                          HTTP-agnostic business failures
│   ├── ErpException.java           Base: stable UPPER_SNAKE_CASE code + client-safe message.
│   ├── ErrorCategory.java          BAD_REQUEST, NOT_FOUND, VALIDATION, CONFLICT, FORBIDDEN, UNAUTHENTICATED,
│   │                               RATE_LIMITED, UNAVAILABLE (503).
│   ├── ResourceNotFoundException, ValidationFailedException (+ FieldError list), ConflictException,
│   │   ForbiddenException, UnauthenticatedException, RateLimitedException, BadRequestException,
│   │   ServiceUnavailableException
│   ├── Validation.java             Fluent input checks with standard codes (§7).
│   └── FieldError.java             (field, code, message) for per-field validation problems.
│
├── web/
│   ├── WebServer.java              The only class that assembles Javalin. Installs, in order:
│   │                               JSON mapper -> RequestIdFilter -> auth filter -> ExceptionMapper -> routes.
│   ├── WebServerConfig.java        host + port record.
│   ├── Routes.java                 What a module sees: get/query/post/put/patch/delete. Nothing else.
│   ├── RequestIdFilter.java, RequestIds.java   X-Request-Id in/out, MDC "requestId".
│   ├── RequestContext.java         (requestId, userId, companyId, permissions). Passed explicitly.
│   ├── RequestContexts.java        Get/set it on the Javalin ctx; require(ctx) -> 401 if missing.
│   ├── ApiError.java               RFC 7807 problem+json body + code, requestId, errors.
│   ├── ErrorTranslator.java        Pure logic: exception -> status + ApiError, and what to log.
│   ├── ExceptionMapper.java        Thin Javalin adapter over ErrorTranslator (catch-all).
│   ├── JsonMapperFactory.java      Jackson rules: BigDecimal as string, ISO dates, reject unknown props,
│   │                               reject null primitives and fractional ints.
│   ├── JsonBodies.java             Read a body; any parse problem -> generic 400 (no input echo).
│   ├── FormFields.java             A hand-written form's fields: requireObject, text, bool (into a Validation).
│   ├── RequestParams.java          Hand-written routes' {id} (bad: 404) and query parameters (bad: 400
│   │                               INVALID_PARAMETER); page(ctx) -> PageRequest, answered as Listing.
│   ├── EntityEndpoints.java        Generic QUERY / GET / POST / PATCH / DELETE routes from an EntityDefinition
│   │                               alone (§5.3). register(routes, path, DEF, permissionPrefix). Also hosts
│   │                               layouts, rules, actions, reports, screens and print declarations (§23, §29).
│   ├── DocumentEndpoints.java, Document, DocumentRules, Draft   Header + lines written whole (§23.8).
│   ├── ResourceCatalog.java, MetaRoutes.java   What the UI can show, GET /meta (§23.3, §23.6).
│   ├── RecordLayout, RecordRules, RecordMeta, ResourceAction, ActionParam, Screen, ReferenceTitles   (§23.7 to §23.12)
│   ├── Report, ReportParams, ReportExport, ListExport, PdfExport, ExportTable, TableWriter   (§23.11, §29)
│   ├── DocumentPrint.java          One record's PDF page (§29.6 step 7).
│   ├── CorsFilter.java, ErrorLocalizer.java
│   └── HealthChecks.java, HealthRoutes.java   GET /health/live, GET /health/ready (503 if a check fails).
│
├── security/                       Sessions, permissions (§3.4, §16)
│   ├── SessionAuthenticator.java   Interface: token -> Optional<Principal>. Implemented by modules.users.
│   ├── WorkstationKeys.java        Interface: device key -> workstation id in a company. Implemented by modules.devices (§36.6).
│   ├── EmployeeAccess.java         Interface: a POS session's employee -> their POS permissions now. Implemented by modules.pos (§37.6).
│   ├── CompanyAccess.java          Interface: permissions(user, company), defaultCompany(user), language;
│   │                               CachedCompanyAccess wraps it (TTL auth.permissions.cacheTtl).
│   ├── PermissionRegistry.java     Declared permissions; frozen at startup. pos.* ones are POS permissions (§37.5).
│   ├── AuthFilter.java             Bearer token -> RequestContext. No header = anonymous; bad token = 401.
│   │                               A POS session: its computer and employee checked on every request (§37.6).
│   ├── SessionTokens.java          256-bit random tokens; only SHA-256(token) is stored.
│   ├── PasswordHasher.java         PBKDF2-HMAC-SHA256, 600k iterations, self-describing format, needsRehash() (login, employee PINs).
│   ├── LoginThrottle.java          In-memory lockout per user + IP (move to Redis if replicated).
│   ├── SystemActor.java            Constants: the SYSTEM user and company (id 1, seeded by V1), for work nobody asked for in person
│   │                               (scheduled runs, outbox deliveries). Implemented by modules.users, created on first use.
│   ├── UserDirectory.java          Names users in histories and PDFs. Implemented by modules.users.
│   └── PermissionChecker.java      SINGLE choke point for permission checks.
│
├── i18n/                           Language (FR, EN), Messages (the YAML bundles), LabelKeys (§23.5).
│
├── events/                          Sync handlers + async subscriptions through the outbox (see §18)
│   ├── DomainEvent.java            Marker: companyId(), userId(), eventType(). Use immutable records, past tense.
│   ├── EventBus.java               subscribe() / subscribeAsync() at startup, freeze(), publish(uow, event):
│   │                               sync handlers in the caller's transaction, then one outbox row per
│   │                               matching async subscription. Supertype subscriptions; loop guard (depth 8).
│   ├── EventHandler.java           handle(uow, event).
│   ├── AsyncEventHandler.java      handle(delivery, event), after the commit; AsyncSubscription (key, limits).
│   └── outbox/                     Outbox (start / stop), OutboxSettings, OutboxDelivery, OutboxWriter, OutboxStatus.
│       └── internal/               OutboxDispatcher (poll, claim, deliver, retry), OutboxRepository (SQL),
│                                   JdbcOutboxWriter, OutboxPruneJob (outbox.prune). Modules never import it.
│
├── scheduler/                       Recurring jobs, DB-driven and multi-instance safe (see §17)
│   ├── Scheduler.java              Registry of job types (register, freeze) + start() / stop().
│   ├── JobType.java, Job.java      What a module registers: key, description, the job, timeout,
│   │                               parameter rules, scope (SYSTEM / COMPANY / ANY), permission, default schedule.
│   ├── JobContext.java             What a running job sees: run, trigger, company, requester,
│   │                               RequestContext to act as, parameters, isCancelled(), setResultSummary().
│   ├── DefaultSchedule.java, ParameterValidator.java, JobCancelledException.java
│   ├── SchedulerSettings.java      scheduler.* (poll interval, workers, lease, timeouts, retention, instance id).
│   ├── RunStatus, TriggerType, MisfirePolicy   enums stored as-is in the tables.
│   ├── schedule/                   Pure, no DB: CronExpression (own 5-field parser), ScheduleSpec (CRON | INTERVAL,
│   │                               validation, next fire time, preview), ScheduleType.
│   └── internal/                   The engine; modules may not use it (ArchUnit): SchedulerEngine (poll loop),
│                                   JobRunner, RunRecorder, ScheduleRepository, RunRepository, PruneRunsJob, ...
│
├── audit/                          Audit trail (see §20): AuditLog (record in the caller's transaction, history,
│                                   prune), AuditEntry / AuditRecord, AuditTrail (EntityChanged listener),
│                                   AuditHistory (masked view), AuditSettings, AuditPruneJob (audit.prune).
├── numbering/                      Document numbers (§21): DocumentTypes, DocumentNumbers, NumberPattern; internal/ = SQL
├── idempotency/                    Idempotency (Idempotency-Key on document-creating POSTs, in the document's
│                                   transaction; idempotency.prune job; §22.1)
└── pdf/                            PdfRenderer, GotenbergRenderer, PdfPages (the shared page frame), PdfFormats,
                                    PdfSettings, CompanyHeaders (§29).
```

Not built, add when needed: a file store (attachments, §23.15 D17), company-scoped key/value settings.

### 3.1 Resources owned by `platform`

```
platform/src/main/resources/
├── db.properties                 Pool + JDBC URL params (see §2.3).
├── i18n/platform.yaml            The platform's labels and error texts (§23.5).
├── pdf/                          The shared page frame, table template, fonts and their OFL licence (§29).
└── db/migration/                 Flyway, versioned; never edit an applied migration (§35.7).
```

The baseline (2026-12-09) replaced the history V1 to V36 with one file per area, froze at V9 on 2026-12-11, and was reset once more on 2026-12-12 for employees and the POS (§35.7); V14 and up are changes on it (the last is V20). Where a section below names one of the old migrations (V2 to V36), it means that history, not these files.

| Migration | Tables | Section |
| --- | --- | --- |
| V1 | users, currencies, companies, company_logos, user_credentials, user_sessions (with a POS session's columns, §37), user_preferences | §3.4, §24.2, §25.2 |
| V2 | roles, role_permissions, user_companies, user_company_roles, user_permission_overrides (roles per company, §16.2); the SYSTEM company's `ADMINISTRATOR` role | §16.6 |
| V3 | audit_log, idempotency_keys, outbox, scheduled_jobs, scheduled_job_runs, number_series, number_series_counters | §17.3, §18.3, §20.3, §21.6 |
| V4 | tax_jurisdictions, tax_categories, tax_rates, tax_groups, tax_group_lines, tax_rules (empty) | §19.3 |
| V5 | units_of_measure, exchange_rates, customers, product_categories, products, product_barcodes | §24.2, §25.3, §26.2, §32.8 |
| V6 | the `gl_*` tables | §22.8 |
| V7 | sites, locations, product_sites, the `inventory_*` tables | §30.11 |
| V8 | product_prices, price_changes, price_change_lines, reason_codes, discount_limits | §32.9 |
| V9 | commission_plans, commission_plan_rates, pos_roles, pos_role_permissions, employees, employee_sites | §37 |
| V10 | sales_setup, sales_category_accounts, the `sales_invoice*` tables, commission_entries | §28.8, §33.11 |
| V11 | the tax tables' standard columns (version, updated_*, soft delete on rates, groups, lines, rules) | §19.6 |
| V12 | workstations (with their store) | §36.3 |
| V13 | pos_store_accounts | §37 |
| V14 | inventory on sales invoices (location, costs, stock entries) | §30.11 |
| V15 | pos_setup, tender_types, pos_stores, pos_registers | §33.15 step 4a |
| V16 | pos_sessions, pos_cash_movements, pos_session_counts | §33.15 step 4b |
| V17 | pos_transactions, pos_transaction_lines; the catalog's change indexes on products and product_barcodes | §33.15 step 4c |
| V18 | posted_sales_invoices, posted_sales_invoice_lines (the posted rows moved, the drafts' posting columns dropped), sales_register_entries, sales_register_links (backfilled) | §28.12 |
| V19 | customer_ledger_entries (backfilled from the posted invoices and credit notes), pos_payments, the completion columns of pos_transactions, `unit_quantity` and `stock_quantity` on the invoice lines | §33.6, §33.15 step 4d |
| V20 | pos_receipt_prints | §33.14, §33.15 step 4e |
| V21 | the POS role's limits; discounts, price overrides and approvers on pos_transactions and their lines; approvers on pos_cash_movements and pos_receipt_prints | §32.7, §33.15 step 4f |
| V29 | receipt_printer_queue on workstations | §33.14, §36.2 |
| V30 | on_account_amount, account_due_date, account_balance on pos_transactions | §33.15 step 7c1 |
| V31 | cheque_limit on pos_stores | §33.15 step 7c2 |
| V32 | account_payment on pos_transactions | §33.15 step 7d |
| V33 | tax_exemption_types; the tax exemption on customers, sales_invoices and posted_sales_invoices | §19.7, §33.15 step 8a |
| V34 | tax_exemption_code, tax_exemption_number, tax_exemption_holder on pos_transactions | §19.7, §33.15 step 8b |
| V47 | pos_carts, pos_cart_lines (the live carts moved to them, their payments among their lines); pos_transactions keeps the finished ones as headers (line_count, returned_total, adjusted_total, lines_approved), pos_payments their payments; pos_transaction_lines dropped | §33.4, §33.5, §35.9 |

All migrations live in `platform`, including tables owned by business modules: one linear Flyway history. Revisit only if modules ever need to ship independently. A legacy MySQL dump can sit beside them as `old_schema.tmp.sql` (git-ignored via `*.tmp.*`).

### 3.2 Notes

- **Scheduler jobs are just orchestrators triggered by time.** A job calls an orchestrator like a controller would, with the `RequestContext` from its `JobContext` (SYSTEM, or the user who pressed "run now"). The scheduler opens no transaction around it: the orchestrator owns its own (`Job.transactional` for the one-transaction case). See §17.
- **Outbox writes happen inside the originating transaction**, so events are never lost or emitted for rolled-back work. Delivery is at least once, after the commit (§18).
- **`ServiceRegistry` is a composition-root tool.** Only platform services and modules' public APIs go in. Repositories, operations, orchestrators and listeners never do; an `XxxModule` resolves what it needs once and passes plain constructor arguments down.

### 3.3 Services in the `ServiceRegistry`

| Published by | Types |
| --- | --- |
| ModuleHost | `UnitOfWorkFactory`, `EventBus`, `EntityRegistry`, `EntityEndpoints`, `DocumentEndpoints` (§23.8), `ResourceCatalog` (§23.3), `Messages` (§23.5), `PermissionRegistry`, `PermissionChecker`, `AuditLog` (§20), `DocumentTypes`, `DocumentNumbers` (§21), `Idempotency` (§22.1), `PdfRenderer`, `PdfPages` (§29), `Scheduler` (job types registered in phase 4, run by `startScheduler`), `Outbox` (async subscriptions registered with the event handlers, delivered by `startOutbox`) |
| `UsersModule` | `SessionAuthenticator`, `CompanyAccess` (wrapped in `CachedCompanyAccess`), `UsersApi`, `UserDirectory` (names users in histories and PDFs) |
| `TaxModule` | `TaxApi` (§19) |
| `CompanyModule` | `CompanyApi` (§25.4), `CurrencyResolver` (§5.4), `CompanyHeaders` (§29) |
| `ItemsModule` | `ItemsApi` (§4.5) |
| `CustomersModule` | `CustomersApi` (§26) |
| `GlModule` | `GeneralLedgerApi` (§22.7) |
| `StaffModule` | `StaffApi` (§37) |

### 3.4 Authentication model

Opaque, server-side sessions (not JWT), chosen so sessions can be revoked instantly:

- `POST /auth/login` verifies the password, creates a row in `user_sessions` holding `SHA-256(token)`, and returns the token once.
- `GET /auth/session` (2026-12-12) gives the same answer without the token, for a client that kept its token across a restart (the desktop's "Stay signed in", in the OS keychain).
- Every request: `AuthFilter` -> `SessionAuthenticator.authenticate(token)` (an indexed lookup; `last_seen_at` touched at most once a minute).
- A session ends after `auth.session.idleTimeout` of inactivity or `auth.session.maxLifetime` after login, on logout, or when the password is changed.
- Failed logins are throttled per user + client IP (`auth.login.maxFailures` within `auth.login.lockout`).
- A **store account's session on a till** (2026-12-23, §37.8) lasts `auth.tillSession.maxLifetime` (90 days) from the first employee's sign-in with it, without an idle timeout, and works only with that workstation's `X-Device-Key`.
- A **POS session** (2026-12-12, §37.6) is a second row under an account session: an employee signed in at one workstation. It ends after `auth.posSession.idleTimeout` (30 minutes), and no later than the account session; logging the account out ends it too.
- A password hash made with a weaker setting than today's (`PasswordHasher.needsRehash`: fewer iterations) is replaced at the next successful login, in the transaction that creates the session (2026-12-11). The new hash is computed before it, like the check. It goes into the same `user_credentials` row (same password, same creator; not audited), and only if that row still holds the old hash, so a password changed meanwhile wins. Raising the iteration count therefore upgrades each account as it logs in.

---

## 4. `modules/` (business domains)

### 4.1 Module contract: `ERPModule`

Every module has one `XxxModule` class implementing `platform.module.ERPModule`, listed in `modules.AllModules.create(...)` (the ONE module list: Main, MySqlTestStack and ModuleEntitiesTest all use it). `platform.module.ModuleHost` drives every module through the same phases, in order:

```
0. registerPermissions(permissionRegistry)     -> permissionRegistry.freeze()
1. registerEntities(entityRegistry)            -> entityRegistry.freeze(declared)  (fails fast on a broken DEF
                                                  or a field permission no module declared)
1b. registerDocumentTypes(documentTypes)       -> documentTypes.freeze()  (fails on a bad declaration, §21)
   DatabaseMigrator.migrate(...)  ->  DataSources.create(...)  ->  UnitOfWorkFactory
2. registerServices(serviceRegistry)           -> serviceRegistry.freeze()
2b. registerSetupSteps(steps, services)        -> steps.freeze()  (what company setup writes, per resource, §34)
3. registerEventHandlers(eventBus, services)   -> eventBus.freeze()
4. registerJobs(scheduler, services)           -> scheduler.freeze(declared)  (fails on a job permission
                                                  no module declared; the platform's own jobs come first)
5. registerRoutes(routes, services)            (inside webServer.start; a CLI command that writes through
                                                  the resources' rules calls host.registerResources() instead)
   host.startScheduler(settings)               server mode only: jobs start running (CLI commands never run jobs)
```

Only `name()` and `registerEntities` are abstract; every other phase is a default no-op, so a module overrides just the phases it takes part in.

**Module order matters:** a module may only use what modules listed _before_ it registered (services, and entities it points relations at). `UsersModule` is first because most entities reference `User` through `created_by` / `updated_by`.

### 4.2 Standard module template

Copy this shape when adding a module.

```
modules/<module>/
├── <Module>Module.java              Implements ERPModule. The ONLY place that builds the module's internals.
├── <Module>Api.java                 (optional) Public interface other modules / app commands may call. Published
│                                    in the ServiceRegistry; implemented by an orchestrator.
├── <Thing>Controller.java           Web layer. Parses request (JsonBodies), RequestContexts.require(ctx),
│                                    calls orchestrator, writes response.
├── <Action>Service.java             ORCHESTRATOR (layer 1). Owns sequence, transaction boundary
│                                    (uowFactory.execute), event emission.
├── operations/                      SINGLE-OPERATION layer (layer 2). One class = one job.
│   └── <Verb><Noun>Operation.java   implements modules.Operation<I, O>; nested record Input.
├── <Thing>Repository.java           PERSISTENCE (layer 3). Select / Update on entities, else hand-written SQL through
│                                    platform.db.Jdbc (§8.4). No business rules.
├── <Thing>.java                     Entity: `extends StandardEntity`, `DEF = Entities.define(...)`, and one
│                                    Field/Relation constant per column of its OWN (standard columns are inherited).
├── events/                           PUBLIC contract with other modules.
│   └── <Thing><PastTense>Event.java
└── dto/                             Request/response records for the web layer only.
```

Plain master data (no business rules beyond field declarations) skips the controller/service/repository layers entirely: one `EntityEndpoints.register(...)` line per entity (see `masterdata.items`, §4.5, and §5.3). An entity whose writes need business rules gets a hand-written controller + orchestrator, and registers only `Action.READ` generically.

### 4.3 Module list

```
modules/
├── Operation.java    interface Operation<I, O> { O execute(UnitOfWork uow, I input); }
├── common/           Entities.define: StandardEntity.define + createdByUser/updatedByUser relations to User
├── users/            users, credentials, sessions, login/logout/me, set-password, SYSTEM user, roles,
│                     memberships and the access admin API (§16), preferences (§27),
│                     job users.purge-expired-sessions
├── masterdata/
│   ├── currencies/   currencies: each company's, ISO 4217 codes (§24)
│   ├── units/        units of measure: each company's (§24)
│   ├── items/        products + product categories (§4.5)
│   └── customers/    customers: per company, billing address, currency, language (§26)
├── company/          the company's own settings, print settings and logo, exchange rates; CompanyApi (§25).
│                     Fiscal calendars are in gl/
├── devices/          DevicesApi: workstations, their store, peripherals and pairing; X-Device-Key; store accounts (§36)
├── tax/              TaxApi: sales taxes for every province (rules, rates, document rounding; §19)
├── gl/               general ledger (§22): GeneralLedgerApi; chart of accounts, fiscal years and periods,
│                     dimensions, journal entries and reversals, trial balance and account ledger
├── pricing/          PricingApi: dated prices, price changes, job pricing.apply-price-changes (§32)
├── staff/            StaffApi: employees, POS roles, PINs, commission plans (§37)
├── sales/            sales invoices and credit notes, their setup and PDFs (§28); later quotes, orders
├── pos/              the POS: for now its sign-in and sign-out, POS sessions, EmployeeAccess (§37.6)
└── system/
    ├── scheduling/   scheduler admin API under /scheduler (schedules, run now, history; §17.5)
    └── numbering/    numbering admin API under /numbering (series, counters, set-next, history; §21.7)
```

Planned, in this order (Status): `masterdata/vendors`, `ar/` (receipts, open items, aging), `ap/` (vendor bills, payments), `purchasing/` (POs, goods receipts, 3-way match), `inventory/` (warehouses, stock moves, costing), `bank/` (statements, reconciliation, payment runs), `fixedassets/`, `approvals/` (generic workflows), and POS (§23.15 E).

### 4.4 Worked example (real): `users`

```
modules/users/
├── UsersModule.java                 ERPModule. Builds repositories, operations and orchestrators.
│                                    Publishes SessionAuthenticator, CompanyAccess (cached) + UsersApi.
├── UsersApi.java                    PUBLIC API: setPassword, assignRole. Used by the CLI commands.
├── AccessController.java            /access: users, roles, the company's members, the permission catalogue (§16.15)
├── UserAccountService.java          ORCHESTRATOR: create / change accounts, set passwords (users.user.*)
├── RoleService.java                 ORCHESTRATOR: create / change roles and their permissions (users.role.*)
├── MembershipService.java           ORCHESTRATOR: the request's company's members (users.access.*)
├── AccessChecks.java                Pure helper: no escalation, no account takeover, no lockout
├── AccessSnapshot.java              Who can do what in some companies, before / after a change
├── AccessForms.java                 Request bodies -> checked values (users, roles, members)
├── Role.java, RoleFields.java, UserFields.java
├── UsersApiService.java             Implements UsersApi by delegating to AuthService / AuthorizationService.
├── UserDirectoryService.java        Implements UserDirectory.
├── SessionCleanupService.java       Behind the users.purge-expired-sessions job.
├── AuthController.java              POST /auth/login, POST /auth/logout, GET / PATCH /auth/me,
│                                    POST /auth/me/password (own password: keeps this session, ends the others)
├── PreferencesController.java       GET / PUT / DELETE /auth/me/preferences (§27)
├── PreferencesService.java          ORCHESTRATOR: checks key, value and size; not company-scoped.
├── AuthService.java                 ORCHESTRATOR: login (two short transactions, slow hash between them,
│                                    so the pool isn't held during PBKDF2), logout, profile, setPassword.
├── SessionService.java              ORCHESTRATOR behind AuthFilter: implements SessionAuthenticator.
├── CompanyAccessService.java        ORCHESTRATOR behind AuthFilter: implements CompanyAccess
│                                    (default company, effective permissions). Runs on cache misses.
├── AuthorizationService.java        ORCHESTRATOR for access changes (assignRole); invalidates the cache
│                                    after commit.
├── CredentialVerifier.java          Pure helper (no DB): same error + same timing for every failure.
├── EffectivePermissions.java        Pure helper: the §16.5 formula.
├── AuthSettings.java                Session/login policy + permission cache TTL; AuthSettings.from(settings)
│                                    reads auth.*. (UsersModule wraps its Clock with Timestamps.wholeSeconds,
│                                    like every module that writes times: whole seconds, like a MySQL DATETIME.)
├── operations/
│   ├── FindLoginCandidateOperation.java
│   ├── CreateSessionOperation.java  also prunes the user's dead sessions
│   ├── ResolveSessionOperation.java touches last_seen_at at most once a minute
│   ├── RevokeSessionOperation.java
│   ├── SetPasswordOperation.java    replaces credential (keeps history) + revokes all sessions
│   ├── FindCredentialOperation.java, ChangeOwnPasswordOperation.java   own password: checks the credential
│   │                                is still the verified one, revokes the other sessions
│   ├── GetUserProfileOperation.java
│   ├── ListUserCompaniesOperation.java       accessible companies + the default rule (§16.7)
│   ├── LoadEffectivePermissionsOperation.java membership check + formula; warns once per stale name
│   ├── AssignRoleOperation.java     adds/re-enables membership, sets default if none, adds role
│   ├── LockAccessOperation.java     serializes access changes (locks the companies rows)
│   ├── SnapshotAccessOperation.java, LoadUserGrantsOperation.java   what the checks compare
│   ├── CreateUserOperation.java, UpdateUserOperation.java (disabling ends sessions), FindUserAccountOperation.java
│   ├── CreateRoleOperation.java, UpdateRoleOperation.java, FindRoleOperation.java
│   ├── ListMembersOperation.java, UpdateMemberOperation.java       membership, roles, overrides
│   ├── ListPreferencesOperation.java, DeletePreferenceOperation.java
│   └── PutPreferenceOperation.java  locks the user row, then the 500-key limit, then upsert
├── UserAccountRepository.java       users + user_credentials
├── PreferenceRepository.java        user_preferences
├── SessionRepository.java           user_sessions; every time bound from Java, never NOW() in SQL
├── AccessRepository.java            user_companies, roles, role_permissions, user_company_roles,
│                                    user_permission_overrides
├── RoleRepository.java              roles, role_permissions
├── User.java                        StandardEntity on a GLOBAL table (StandardEntity.defineGlobal); the
│                                    TARGET of createdByUser/updatedByUser, so it doesn't use Entities.define
└── dto/
    ├── LoginRequest.java            toString() hides the password
    ├── LoginResponse.java           toString() hides the token; lists companies + defaultCompanyId
    ├── MeResponse.java              user, the request's company, sorted permissions
    ├── CompanySummary.java
    ├── Preference.java, PreferenceList.java   key, value (any JSON), updatedAt
    └── UserProfile.java
```

Note: `CredentialVerifier` and `EffectivePermissions` show the pattern for logic shared by an orchestrator that must not touch the DB: a plain helper class, not an operation.

### 4.5 Worked example (real): `masterdata.items`

```
modules/masterdata/items/
├── ItemsModule.java                 ERPModule (name "masterdata.items"). Publishes ItemsApi.
│                                    QUERY/POST /masterdata/products, GET/PATCH/DELETE .../{id}
│                                    the same on /masterdata/product-categories
├── ItemsApi.java                    PUBLIC API: products(uow, companyId, ids) -> ProductInfo, for document lines
│                                    (§28.3); ItemsApiService implements it
├── ProductService.java              RecordRules: a new product's currency, an enabled tax category (V20)
├── Product.java                     DEF on `products`; relations category -> ProductCategory,
│                                    createdByUser / updatedByUser -> User
└── ProductCategory.java             DEF on `product_categories`
```

Mostly entity declarations, `declareEntity(...)` permissions and two `EntityEndpoints.register(...)` lines: QUERY / GET / POST / PATCH / DELETE on both entities, plus `ProductService` and the read API sales uses.

### 4.6 The reference transactional module: `sales`

`sales` (§28) is the module to copy for a new document: entities declared with `Entities.define`, the generic document routes (§23.8) with its own `DocumentRules` (defaults, calculation, validation, locks), one hand-written action (`post`) whose orchestrator takes the number, posts to the GL through `GeneralLedgerApi` in the same transaction and publishes an event, and a print declaration (§29). Its tree is in §28; the GL's is summarised in §22.

---

## 5. Entity & query framework (`platform.entity` + `platform.query`)

Entities are described once, declaratively, and that description drives SQL generation, JSON output, validation and field-level permissions.

### 5.1 Declaring an entity

```java
public class Product extends StandardEntity {     // id, companyId, version, created/updated at/by, deletedAt
  // own fields + accessors only ...

  public static final EntityDefinition<Product> DEF = Entities.define(
      "product", "products", Product::new);        // API name, table, factory

  public static final Field<Product, String> NAME = DEF.string(
      "name", "name", Product::name, Product::setName)
      .required().maxLength(255);                   // filterable and sortable unless it says otherwise

  public static final Relation<Product, ProductCategory> CATEGORY_REL = DEF.manyToOne(
      "category", () -> ProductCategory.DEF, "product_category_id");
}
```

Three ways to build a DEF, from most to least common:

| Builder | Declares | Use for |
| --- | --- | --- |
| `modules.common.Entities.define` | the 8 standard fields, soft delete on `deleted_at`, `updated_at` on patch, relations `createdByUser` / `updatedByUser` -> `User` | every business entity |
| `platform.entity.StandardEntity.define` | the same minus the two relations | `User` itself |
| `EntityDefinition.of` | nothing; declare everything by hand | tables not shaped like a business table (link tables) |

Conventions:

- The constant **must** be `public static final EntityDefinition<...> DEF`; `EntityRegistry.registerAll(Product.class, ...)` reads it.
- API names are camelCase, columns are snake_case; both are validated.
- Standard columns on business tables: `id`, `company_id`, `version`, `created_at`, `created_by`, `updated_at`, `updated_by`, `deleted_at` (§35.2). They come from `StandardEntity`; don't redeclare them. `is_enabled` is declared with `DEF.enabled(...)` and `live_key` with `softDelete(column, liveKeyColumn)` (§35.5).
- **Scope**: an entity is the request company's unless it says `systemScope()` (`User`: the SYSTEM company's rows, whatever the request's company; §35.3).
- **Every field is filterable and sortable** unless it opts out with `notFilterable()` / `notSortable()` (since 2026-12-05; before, each had to opt in). `internal()` fields never are, and of the standard fields only `deletedAt` opts out (a query only sees live rows). The id and version are filterable and sortable too.
- Field options: `required`, `notFilterable`, `notSortable`, `readOnly`, `internal`, `maxLength`, `min/max`, `pattern`, read/write permissions; `money(...)` and `rounded()` for amounts (§5.4). `Field.validate` reports through `platform.error.Validation`, so entity checks and hand-written checks use the same codes.

### 5.2 Querying

```
QUERY /masterdata/products
{ "where": { "and": [ { "field": "category.code", "op": "equals", "value": "PAINT" } ] },
  "sort":  [ { "field": "name", "dir": "asc" } ],
  "page":  { "limit": 50, "offset": 0 } }
-> { "data": [ {...} ], "page": { "limit": 50, "offset": 0 } }
```

Safety model (`QueryTranslator`): client text never reaches the SQL string (only identifiers from the DEF and `?` placeholders); the company and soft-delete predicates are added first and can't be removed; a field the caller can't read is "unknown" for filters and sorts; the query is parsed and translated **before** a connection is taken from the pool.

### 5.3 Writing (generic create / update / soft delete)

`platform.web.EntityEndpoints.register(routes, "/masterdata/products", Product.DEF, "masterdata.product")` gives:

```
QUERY  /masterdata/products              search                      .read     200 { data, page }
GET    /masterdata/products/{id}         one row                     .read     200 row | 404
POST   /masterdata/products              { field: value }            .create   201 row + Location
PATCH  /masterdata/products/{id}         { version, field: value }   .update   200 row | 404 | 409
DELETE /masterdata/products/{id}?version=N  soft delete              .delete   204 | 404 | 409
```

Permissions are `{prefix}.read/.create/.update/.delete`, declared with `PermissionRegistry.declareEntity(prefix, "products")`; `register(..., Action.READ)` limits the route set.

How a write runs (`platform.write`):

1. `WriteBuilder` (pure, before any connection): accepts only declared, non-internal fields the caller may read and write, and that the operation allows; coerces and validates each (`Field` options); reports every problem at once (422). Adds `company_id`, `created_at/by`, `updated_at/by`, `version = 0` and `live_key` from the request and the server clock (`WriteContext`), never from the body, and each left-out field's `defaultValue` (the schema has no defaults, §35.1). Updates and deletes are `... WHERE id = ? AND company_id = ? AND deleted_at IS NULL AND version = ?` with `version = version + 1`.
2. `WriteExecutor` (in the transaction): `unique()` fields are free among the company's live rows (a deleted row's code is free again, `live_key`, §35.5) -> 422 `ALREADY_EXISTS`; a value written to a many-to-one relation's foreign key points at a live row of the SAME company -> 422 `INVALID_REFERENCE` (a client can't link to another company's data; the composite foreign keys refuse it too, §35.3), and newly at an enabled one -> 422 `DISABLED`. A `rounded()` money amount has at most its currency's decimals -> 422 `TOO_MANY_DECIMALS` (§5.4). 0 rows updated -> 404 `NOT_FOUND` or 409 `VERSION_CONFLICT`.
3. `EntityChanged.Created/Updated/Deleted` is published in the same transaction (entity, id, company, user, time, and `changes`: field -> old and new value). An update first locks the row and reads the current values of the fields it changes (`SELECT ... FOR UPDATE`, one extra query); only fields whose value really changed are listed (`19.9900` equals `19.99`), and a PATCH that changes nothing carries no changes. Subscribe to `EntityChanged` for all of them (the audit trail, §20). Every route set registered with READ also gets `GET {path}/{id}/history`, the record's audit entries (§20.4).
4. The response is the row re-read as the caller sees it.

Field options for writes: `required()` (on create), `readOnly()` (server-set: audit columns, totals), `immutable()` (settable on create only), `unique()` (per company), plus `maxLength / min / max / pattern / writePermission`. `StandardEntity`'s audit and soft-delete fields are `readOnly()`.

Database constraint violations the checks can't see (a concurrent insert; a foreign key to a table without an entity) still become clean errors: `ErrorTranslator` maps MySQL 1062 -> 409 `DUPLICATE_VALUE` and 1452 -> 422 `INVALID_REFERENCE`.


### 5.4 Money fields

_Built 2026-11-29._ An amount stays a flat `DECIMAL` field: one column, a plain decimal in JSON (`"unitAmount": "19.9900"`), filtered and sorted like any number. What makes it money is its declaration: where its currency comes from, and whether it is a real amount or a price.

| Declaration | Currency | Example |
| --- | --- | --- |
| `money()` | the company's base currency | `Customer.CREDIT_LIMIT`, `JournalEntry.TOTAL` |
| `money(CURRENCY_ID)` | the currencies id in a field of the same row | `Product.UNIT_AMOUNT` |
| `money(ORDER_REL, Order.CURRENCY_ID)` | the currencies id on the row a many-to-one relation points at | a document's lines, in their header's currency |
| `.rounded()` after any of them | the same, and the amount has **at most the currency's decimals** (2 for CAD, 0 for JPY) | totals, taxes, balances, limits; not unit prices |

- **`rounded()` is enforced on every generic write**, in the transaction (`WriteExecutor`, after the unique and reference checks): the amount (written, else stored) against the currency (written, else stored, else the parent's). Changing only the currency re-checks the stored amount. Too many decimals is `422 TOO_MANY_DECIMALS` with `params: {scale, currency}`. A declared `scale(n)` stays the column's limit and is checked first, without a database. A missing amount or an unknown currency is left to `required` and `INVALID_REFERENCE`.
- **Documents check the whole draft** (`DocumentEndpoints`, before `validate`): header and every line, sent or stored. So `POST .../calculate` reports it too, and a header whose currency changes re-checks lines it didn't resend (a payment of 0.50 on an order moved to yen).
- **Rules read and write `Money`**: `draft.money("lines", i, "unitPrice")`, `draft.currency("total")`, `draft.set("lines", i, "lineAmount", amount.rounded())`. `money(...)` is null while the amount or the currency is missing. `set(..., Money)` throws `IllegalArgumentException` (a bug in the rules) for another currency, or an unrounded amount on a `rounded()` field. A draft resolves each currency once. It knows its header's currency, not that of another parent.
- **Currencies are resolved by a `CurrencyResolver`** (`platform.entity`: a currencies id to `java.util.Currency`, and a company's base currency), registered in the `ServiceRegistry` by the company module (`CompanyApiService`). `EntityEndpoints` looks it up when first needed. `ModuleHost` refuses to start if an entity declares a `rounded()` field and no module registers one.
- **Startup checks** (`EntityDefinition.validateDefinition`): the currency field belongs to the entity, or to the parent; the parent relation is a many-to-one of the entity, with its foreign key mapped as a field (`currencyKey`); a `rounded()` amount in the company's currency needs a company column.
- **`/meta`** per field: `"format": "money"`, `"currencyField": "currencyId"` or `"order.currencyId"` (the path, when the caller can read that field; absent for the company's currency) and `"rounded": true`.
- Tested in `EntityHintsTest` (declarations) and `DocumentRoutesMySqlTest` (a yen order, a currency change re-checking stored payments, a plain record `/test/prices` checked written or stored, `/meta`).

Known limits:
- A **currency stored as a code** (`companies.base_currency_code`, `gl_journal_entries.currency_code`) can't be a field's currency source yet. `JournalEntry.TOTAL` says `money()`, which is right while entries are in the base currency.
- **A generic write of the parent doesn't re-check its children.** Only `DocumentEndpoints` does, through the draft. A header changed outside its document routes leaves its lines unchecked.
- Rounding is never automatic: the server refuses, the rules round (`Money.rounded()`, §6).

---

## 6. `shared/` 

```
shared/
├── Money.java            BigDecimal amount + java.util.Currency. Never use double/float for money.
└── CanadianAddress.java  Province and postal code rules, shared by customers and the company's print settings.
```

**`Money` rules** (`shared.Money`, tests in `MoneyTest`):

- **Exact until you round.** `plus`, `minus`, `times`, `negate` keep every digit; `rounded()` rounds to the currency's minor unit (2 decimals for CAD) when a value becomes a real amount (line total, tax, balance).
- **One rounding rule:** `Money.ROUNDING = HALF_UP` (half a cent or more rounds away from zero), the rule CRA and Revenu Quebec give for sales taxes. Another mode only on purpose: `rounded(RoundingMode.DOWN)`.
- **One currency at a time.** Combining or comparing two currencies throws; conversion needs an exchange rate: `CompanyApi.toBaseCurrency` (§25.4) gives the exact amount in the company's base currency.
- **Equal by value:** `10.0 CAD` equals `10.00 CAD`.
- **`allocate(weights)` / `allocate(n)`** splits a rounded amount so the parts add up to it exactly (largest remainder; ties to the earlier part; negative amounts mirror positive ones). For instalments, cost spreading.
- **`roundKeepingTotal(exactParts)`** rounds several exact amounts so they add up to their rounded total, each within one cent of its exact value, whatever the signs, and symmetrically (a credit note mirrors its invoice line by line). The tax engine uses it for document-level rounding: line taxes that add up to the tax on the subtotal.
- **JSON:** `{"amount": "10.00", "currency": "CAD"}`, written by a serializer in `JsonMapperFactory` (`MoneyJsonTest`).
- **Database:** an `_amount DECIMAL(19,4)` column paired with a currency column (V1 conventions). Entities expose `BigDecimal`. The field's declaration says which currency it is in and whether it must be rounded, and document rules read and write it as `Money` (§5.4).

Keep this package tiny. If a class has business meaning, it belongs in a module.

`shared` sits **below** `platform`, so it can only hold code with no dependency at all. Helpers that every module repeats but that touch platform types live elsewhere:

| Helper | Where | Replaces |
| --- | --- | --- |
| `StandardEntity` | `platform.entity` | 8 fields, 8 Field constants, 16 accessors per entity |
| `Entities.define` | `modules.common` | the createdByUser / updatedByUser relations per entity |
| `Jdbc.update / queryFirst / queryList` | `platform.db` | prepare / bind / catch SQLException per repository method |
| `Select` / `Update` / `Insert` | `platform.query` | single-table SQL on an entity: column names, company and soft-delete conditions, row mapping, version, live_key and audit columns, batches |
| `ServerColumns` | `platform.write` | the columns every write fills (version, company, live_key, audit), shared by the generic writes and `Insert` / `Update` |
| `Timestamps` | `platform.db` | Instant <-> UTC DATETIME (also used by `FieldType.INSTANT`) |
| `Validation` | `platform.error` | hand-built `List<FieldError>` + throw |

---

## 7. Layer rules

| Layer            | Owns                                                                        | May call                                                          | Must NOT                                                   |
| ---------------- | --------------------------------------------------------------------------- | ----------------------------------------------------------------- | ---------------------------------------------------------- |
| **XxxModule**    | Building the module's internals, publishing its API, registering routes     | `ServiceRegistry` (startup only)                                  | Contain business logic; pass the registry deeper           |
| **Controller**   | HTTP parsing, `RequestContexts.require`, permission check, response mapping | Orchestrator                                                      | Contain business logic; touch repositories                 |
| **Orchestrator** | Sequence of steps, transaction boundary (`uowFactory`), event emission      | Operations, pure helpers, EventBus, other modules' public APIs    | Run SQL; contain step-level rules                          |
| **Operation**    | ONE unit of business logic                                                  | Repositories (its own module's), pure helpers                     | Call other operations; publish events; manage transactions |
| **Repository**   | SQL <-> domain mapping                                                      | `uow.connection()`                                                | Contain business rules; call anything but JDBC             |
| **Listener**     | Turn an event into local work                                               | Its own module's orchestrator/operations                          | Modify the source module's data                            |

If an operation "needs" another operation, that is a sign the orchestrator should call both, or the shared logic should be extracted to a helper both operations use.

Input checks: `Validation.check().required(..).maxLength(..).throwIfInvalid()`: standard codes, every field's problem in one response, at most one error per field.

Errors: throw a subclass of the matching category class (`ConflictException`, `ValidationFailedException`, ...) with a stable code, e.g. `GL_PERIOD_CLOSED`. Never put SQL, stack details or other users' data in the message.

---

## 8. Code skeletons

### 8.1 Operation interface (`modules/Operation.java`)

```java
public interface Operation<I, O> {
    O execute(UnitOfWork uow, I input);
}
```

Convention from `users`: the input is a nested `record Input(...)` on the operation class; override `toString()` on any record that holds a secret.

### 8.2 Orchestrator (owns the transaction)

```java
public class SalesOrderPostingService {
    private final UnitOfWorkFactory uowFactory;
    private final MarkOrderAsPostedOperation markPosted;
    private final GenerateOrderTransactionOperation generateTransaction;
    private final CreateItemEntriesOperation createItemEntries;
    private final EventBus eventBus;

    public SalesOrder post(long orderId, RequestContext ctx) {
        return uowFactory.execute(uow -> {
            SalesOrder order = markPosted.execute(uow, new MarkOrderAsPostedOperation.Input(orderId, ctx));
            var tx = generateTransaction.execute(uow, new GenerateOrderTransactionOperation.Input(order));
            createItemEntries.execute(uow, new CreateItemEntriesOperation.Input(order, tx));

            eventBus.publish(uow, new SalesOrderPostedEvent(order.id(), order.companyId(), tx.id()));
            return order;
        });
    }
}
```

### 8.3 Operation

```java
public class MarkOrderAsPostedOperation
        implements Operation<MarkOrderAsPostedOperation.Input, SalesOrder> {

    public record Input(long orderId, RequestContext ctx) {}

    private final SalesOrderRepository repository;

    public SalesOrder execute(UnitOfWork uow, Input in) {
        SalesOrder order = repository.findById(uow, in.ctx().companyId(), in.orderId())
            .orElseThrow(() -> new ResourceNotFoundException("SALES_ORDER_NOT_FOUND", "Sales order not found"));
        if (order.status() != OrderStatus.CONFIRMED) {
            throw new InvalidOrderStateException(order.id(), order.status()); // extends ConflictException
        }
        order.markPosted();
        repository.update(uow, order);
        return order;
    }
}
```

### 8.4 Repository

```java
public class SalesOrderRepository {
    public Optional<SalesOrder> findById(UnitOfWork uow, long companyId, long id) {
        return Jdbc.queryFirst(uow,
            "SELECT ... FROM sales_orders WHERE company_id = ? AND id = ? AND deleted_at IS NULL",
            rs -> new SalesOrder(rs.getLong("id"), ..., Timestamps.read(rs, "posted_at")),
            companyId, id);
    }

    public int markPosted(UnitOfWork uow, long id, long version, Instant now) {
        return Jdbc.update(uow, "UPDATE sales_orders SET status = ?, posted_at = ?, version = version + 1"
            + " WHERE id = ? AND version = ?", OrderStatus.POSTED, now, id, version);
    }
}
```

`Jdbc` binds parameters in order by type (Instant through `Timestamps` in UTC, enums by name, the rest via `setObject`) and wraps `SQLException` in `DataAccessException`. Drop to `uow.connection()` only for what it can't do (batches, generated keys, streaming).

**Typed reads and writes on one entity.** A read or server write of one entity's table goes through `Select` / `Update` / `Insert` (`platform.query`) rather than SQL text. Fields come from the entity (`Product.UNIT_AMOUNT`, `Product.DEF.id()`), so a mistyped column or a value of the wrong type does not compile:

```java
List<ProductBarcode> barcodes = Select.from(ProductBarcode.DEF)
    .where(ProductBarcode.PRODUCT_ID.eq(productId))      // eq, ne (null-safe), gt, ge, lt, le, contains, startsWith,
                                                         // in, isNull, isNotNull
    .orderBy(ProductBarcode.DEF.id())
    .forUpdate()                                         // or forShare(); limit(n), offset(n) after a limit
    .list(uow, companyId);                               // whole entities: every field of the DEF

Optional<BigDecimal> price = Select.from(Product.DEF)
    .where(Product.DEF.id().eq(productId))
    .first(uow, companyId, Product.UNIT_AMOUNT);         // one column; also exists(uow, companyId)

Update.of(Product.DEF).set(Product.UNIT_AMOUNT, amount).where(Product.DEF.id().eq(productId)).run(uow, ctx);
Update.softDelete(ProductBarcode.DEF).where(ProductBarcode.DEF.id().eq(id)).run(uow, ctx);
Update.touch(Account.DEF).where(Account.DEF.id().eq(id)).run(uow, ctx);   // version and updated_* only

long groupId = Insert.into(TaxGroup.DEF).set(TaxGroup.CODE, code).set(TaxGroup.DESCRIPTION, text).run(uow, ctx);

// Batches: what the builder sets is shared by every row, the lambda adds each item's own
List<Long> ids = Insert.into(TaxGroupLine.DEF)
    .set(TaxGroupLine.TAX_GROUP_ID, groupId)
    .runAll(uow, ctx, lines, (row, l) -> row.set(TaxGroupLine.TAX_RATE_ID, l.rateId()));
int[] changed = Update.of(ProductBarcode.DEF)
    .runAll(uow, ctx, barcodes, (u, b) -> u.set(ProductBarcode.IS_PRIMARY, b.id() == keep)
        .where(ProductBarcode.DEF.id().eq(b.id())));
```

- Conditions use the clients' operators (`Operator`), and a field accepts only those its `FieldType` allows, as in a client's filter (`contains` on a number is an `IllegalArgumentException`). `contains` / `startsWith` take the text literally; LIKE patterns are left to clients.
- Like `QueryTranslator`, both always filter on the company (`companyFor`, so SYSTEM-scoped entities work) and, on a soft-deleted table, on live rows; `Select.includeDeleted()` reads deleted rows too.
- A whole-entity read selects every field the DEF declares, by name: a column added to the entity is read without touching the repository.
- `Update` writes as the server: `version + 1` and `updated_at` / `updated_by` from the `WriteContext`, when the entity has them; `softDelete` also sets `deleted_at` and clears `live_key` (§35.5); `touch` sets nothing else (a change of a child row that should move the parent's version), and needs an entity with a version or `updated_at`. It refuses to run without a condition, and refuses to set the id, version, audit or company columns. Like hand-written SQL, it publishes no `EntityChanged` and writes no audit entry: the operation records what it changed.
- `Insert` fills the server's columns as a generic create does (`ServerColumns`: company, version 0, `live_key` 1, created_* and updated_*), gives a field left out its declared default, and refuses a required field without a value (`IllegalStateException`, a bug). It checks nothing else (lengths, ranges, references): the caller's rules and the database do. Not for `Company` (scoped by its own id), rows with a given id, upserts or `INSERT ... SELECT`.
- `runAll` sends one JDBC batch, which the driver rewrites into a multi-row INSERT (`rewriteBatchedStatements`). Every row must give the same SQL: set the same fields, conditions of the same shape (same `IN` sizes); otherwise `IllegalArgumentException` before anything runs. `Insert.runAll` answers the new ids in the items' order, `Update.runAll` the rows each item changed.
- An insert can set only fields the DEF declares: a column the table has but the DEF doesn't (with no database default, §35.1) must be declared first, `internal()` if clients shouldn't see it (`Period.CREATED_AT`, `PosTransaction.OPEN_KEY`).
- Joins, subqueries, aggregates, expressions, upserts, keyset paging and tables without an entity stay hand-written through `Jdbc`. Only repositories may use `Select` / `Update` / `Insert` (`ArchitectureTest`).

Bind times from Java (`Instant`), never `NOW()` in SQL, so rules don't depend on the MySQL session time zone. Optimistic locking: `UPDATE ... WHERE id = ? AND version = ?`, and 0 rows updated = conflict (`WriteExecutor` already does this generically).

### 8.5 Request lifecycle (Javalin)

```
before  -> RequestIdFilter (X-Request-Id, MDC)
        -> AuthFilter: Bearer token -> SessionAuthenticator -> caller (or anonymous / 401)
handler -> Controller: RequestContexts.require(ctx)   resolves the company (X-Company-Id / default) and
                                                      permissions via CompanyAccess, once per request
           PermissionChecker.require(rc, "x.y.z")    403 PERMISSION_DENIED
           JsonBodies.read(...), calls orchestrator
           Orchestrator: uowFactory.execute(uow -> ...)   commit on return, rollback on throw,
                                                          connection back to Hikari either way
error   -> ExceptionMapper -> ErrorTranslator -> ApiError (RFC 7807, application/problem+json)
after   -> RequestIdFilter clears the MDC
```

Use savepoints (`uow.withSavepoint(...)` / `uow.runInSavepoint(...)`) for "process N items, skip the failures" batches, so one failure doesn't abort the whole transaction.

---

## 9. Events

Two tiers, one `EventBus`:

| Tier                            | When                                                            | Mechanism                                                                                        |
| ------------------------------- | --------------------------------------------------------------- | ------------------------------------------------------------------------------------------------ |
| **Synchronous, in-transaction** | Financial postings, stock updates, anything that must be atomic | `EventBus.subscribe`: handlers run inside the caller's UoW                                       |
| **Async via outbox**            | Emails, webhooks, search index, notifications                   | `EventBus.subscribeAsync`: row written to `outbox` in the same transaction; `OutboxDispatcher` delivers it after the commit, with retries (§18) |

How a posting flows (sales invoices, §28.5):

```
DocumentEndpoints.posting (POST /sales/invoices/{id}/post)
  -> SalesPostingService (orchestrator, one transaction)
       -> operations: lock, recalculate, load setup, take the number
       -> GeneralLedgerApi.post(uow, ...)                [same transaction: a direct call, not a listener]
       -> mark posted, snapshots, audit
       -> EventBus.publish(uow, SalesInvoicePosted)      [sync handlers now, outbox rows for async ones]
  <- commit: invoice + number + journal entry + event rows all succeed, or none do
```

The first sketch had the GL listen to every module's events and build their entries. Sales posts directly instead (§28.1): the GL would otherwise have to know each module's accounts and rules. Events are for what comes after (AR open items, notifications).

**Call or publish (the rule, 2026-12-11).** Call another module directly (its `*Api`) when the caller needs the result, or must control the order and what a failure does: posting calls the GL, inventory and commissions. Publish an event when the publisher shouldn't know who reacts: the audit trail, the first price of a new product, a receivable, an email. A listener that must not fail the publisher subscribes async (§18). A module that owns a write and its consequences does them in its own service, without an event: the users module empties the permission cache itself after each change to access.

**Listening to generic writes.** `EntityChanged` is published for every write of every entity. A module listens to one entity and names its fields through their definitions, never as strings, so a renamed entity or field breaks the compile rather than the listener (ArchitectureTest, §11):

```java
eventBus.subscribe(EntityChanged.class, EntityChanged.on(Company.DEF, (uow, e) -> {
  if (e.changed(Company.TIME_ZONE)) {          // e.change(Field): its old and new value
    uow.afterCommit(cache::invalidateAll);
  }
}));
```

**After the commit.** A synchronous listener runs inside the transaction, before it commits. What must wait until the change is visible to others, such as emptying an in-memory cache, goes through `uow.afterCommit(action)`: run once the commit succeeds, in order; never for a rollback or a savepoint that rolled back; an action that throws is logged (the change stays committed). Emptied before the commit, another request could reload the old value and keep it until the cache's TTL. Work that may fail or take time is an async subscription instead.

**Published today.** `EntityChanged` (every generic write), listened to by the audit trail (all entities), primary barcodes (products, barcodes), initial prices (products), sales orders' reservations (§33.15 step 9b1) and the company cache (companies). `JournalEntryPosted` and `SalesInvoicePosted`, with no listener yet: kept (2026-12-11), tested, for their first listeners (receivables, emailing an invoice, the POS's after-sale effects). No async subscriber yet.

---

## 10. Testing

| Kind                         | Where                                      | How                                                                                      |
| ---------------------------- | ------------------------------------------ | ---------------------------------------------------------------------------------------- |
| Pure unit                    | `platform/.../security`, `query`, `entity` | `PasswordHasherTest`, `SessionTokensTest`, `LoginThrottleTest` (manual clock), `QueryTranslatorTest`, `FieldValidationTest` |
| Web plumbing                 | `platform/.../web/WebServerTest`, `AuthFilterTest` | Real Jetty on a random port; `DevAuthFilter` (test sources only) fakes identities; `FakeDataSource` fakes JDBC |
| Wiring                       | `modules/.../ModuleEntitiesTest`           | Every module's entities register and freeze; scanner proves no DEF was forgotten         |
| End-to-end against MySQL     | `AuthRoutesMySqlTest`, `ItemRoutesMySqlTest` | `MySqlTestStack`: full server started like Main (AllModules + ModuleHost), `TEST_DATABASE_NAME` (must end in `_test`) cleaned and migrated once per run, then reset to the migrated state before each class (`-Dtests.freshSchema=true`: clean + migrate per class), seeded data, real logins. Skipped if the DB is unavailable, unless `-Dtests.requireDb=true` / `STEMPY_REQUIRE_DB=true` (then they fail) |
| Scheduler, pure              | `platform/.../scheduler`                   | `CronExpressionTest` (syntax, month ends, leap years, DST gap and overlap in America/Toronto), `ScheduleSpecTest`, `SchedulesTest`, `RetryPolicyTest`, `SchedulerRegistryTest` |
| Scheduler against MySQL      | `modules/.../scheduler`, `system/scheduling` | `SchedulerStoreMySqlTest` (row locks, leases, duplicate-fire guard, SYSTEM user), `SchedulerEngineMySqlTest` (the running engine with test jobs: retries, timeouts, misfires, crash recovery, manual runs, two instances, shutdown), `BuiltInJobsMySqlTest`, `SchedulingRoutesMySqlTest` (admin API) |
| Audit                        | `platform/.../audit`, `write`, `modules/.../audit` | `FieldChangesTest`, `AuditHistoryTest`, `AuditSettingsTest` (no DB); `AuditTrailMySqlTest`, `SecurityAuditMySqlTest`; schedules in `SchedulingRoutesMySqlTest`; `audit.prune` in `BuiltInJobsMySqlTest` (§20.7) |
| Events                       | `platform/.../db`, `modules/.../company`   | `UnitOfWorkAfterCommitTest` (no DB: order, rollback, savepoints, a failing action); `CompanyCacheMySqlTest` (a company's new time zone is seen by the next request, even when a request reloaded it mid-transaction) |
| Outbox                       | `platform/.../events`, `modules/.../outbox` | `EventBusAsyncTest` (no DB), `OutboxDispatcherMySqlTest` (delivery, rollback, retries, DEAD, timeouts, leases, two instances, shutdown); `outbox.prune` in `BuiltInJobsMySqlTest` (§18.7) |
| Business modules against MySQL | `modules/...` | One `*MySqlTest` per area, listed in each section's Tests: GL (§22), customers (§26.3), company (§25.5), sales (§28), documents on a test-only order (`DocumentRoutesMySqlTest`, §23.8) |
| PDF                          | `platform/.../pdf`, sales                  | `PdfPagesTest` (HTML, no Chromium), `GotenbergRendererTest` (a fake Gotenberg, then the dev container), invoice pages in `SalesInvoicePostingMySqlTest` (§29.6) |
| Architecture                 | `modules/.../ArchitectureTest`             | ArchUnit rules (§11)                                                                     |

The MySQL tests use a **local** MySQL configured through `.env` (`./dev deps up`), not Testcontainers; the PDF tests use the dev Gotenberg container. There is no CI: before merging to main, run `./mvnw verify -Dtests.requireDb=true -Dtests.requirePdf=true`, so an unreachable dependency fails the build instead of skipping its tests.

---

## 11. Enforcing boundaries (ArchUnit) 

Maven enforces `app -> modules -> platform -> shared`. `modules/src/test/.../ArchitectureTest.java` enforces what lives together inside the `modules` artifact, on every build.

A **business module** is the package of an `ERPModule` implementation plus its subpackages (`users`, `masterdata.items`); new modules are picked up automatically. Packages outside every module (`common`, the root) are shared code; `AllModules` is the composition root and exempt.

| Rule | Why |
| --- | --- |
| A module uses another only through its `*Api` interfaces (in the module's root package) and the types nested in them (requests, results: `TaxApi.TaxRequest`), its `events` package, and its entities (classes with a `DEF`) | Services, operations, repositories and DTOs stay private to their module |
| No cycles between modules | Module order in `AllModules` is a dependency order |
| Operations never use another operation | The orchestrator calls both, or shared logic moves to a helper |
| Operations don't use `EventBus` or `UnitOfWorkFactory` | The orchestrator owns the transaction and the events |
| Operations are used only by orchestrators (`*Service`) and the module class | Controllers go through orchestrators |
| Repository classes are used only by operations (and built by the module class) | Only operations reach the database. Records nested in a repository are result shapes and may flow up |
| Only repositories use `java.sql`, `Jdbc` or `uow.connection()` | SQL lives in one layer |
| Only `ERPModule` classes see `ServiceRegistry` | The registry never travels deeper than the module class |
| Only `*Controller` classes depend on Javalin | Business code stays HTTP-free |
| Nothing in `modules` uses `platform.scheduler.internal` | The engine and its SQL can change freely; modules use `Scheduler`, `JobType`, `JobContext` and `schedule/` |
| Nothing in `modules` uses `platform.events.outbox.internal` | The dispatcher and its SQL can change freely; modules use `EventBus.subscribeAsync` and `OutboxDelivery` |
| `events` packages hold records implementing `DomainEvent` | Events are a public, immutable contract |
| Nothing in `modules` calls `EntityChanged.entity()` or `changes()` | Listeners use `EntityChanged.on(DEF, ...)`, `changed(Field)` and `change(Field)`: a rename breaks the compile, not the listener (§9) |

The rules rely on the naming conventions of §4.2 (`*Module`, `*Api`, `*Controller`, `*Service`, `*Repository`, `operations/`, `events/`). A class nested in another (a local record, a lambda) belongs to its outer class's layer. Each rule was checked against deliberate violations when it was written.

Only consider JPMS (`module-info.java`) if you have a strong reason; it adds friction with reflection-heavy libraries like Jackson.

---

## 12. Cross-cutting checklist

Decide these early; they are painful to retrofit.

- [x] **Multi-company:** every business table has `company_id`; `RequestContext` carries it; `QueryTranslator`/`WriteBuilder` always filter on it, and `WriteExecutor` rejects references to another company's rows. Hand-written repositories must do the same.
- [x] **Money:** `BigDecimal` + currency everywhere; rounding rules defined once in `shared.Money` (§6); money fields with their currency source and `rounded()` in the entity framework (§5.4); the tax engine on top (§19).
- [x] **Soft deletes** on master data (`deleted_at`, honored by the entity framework).
- [x] **Audit trail** in `audit_log`, in the writing transaction: generic writes through `EntityChanged` (old and new values), roles, memberships, passwords and schedules explicitly; per-record history with field masking (§20).
- [x] **RBAC** through `PermissionChecker` only: roles + per-user GRANT/DENY overrides, per company (§16).
- [x] **Document numbering** per company / document type, gapless or gaps allowed per series, with its admin API (§21).
- [x] **Idempotency keys** on POSTs that create financial documents (`platform.idempotency`, §22.1; first user: manual journal entries). The body is hashed in a canonical form (done 2026-12-05, §22.1).
- [x] **Optimistic locking** (`version` column) on mutable entities; enforced by `WriteBuilder` / `WriteExecutor` (version in the PATCH body, `?version=` on DELETE).
- [x] **Error format:** RFC 7807 everywhere (`ApiError` via `ExceptionMapper`).
- [ ] **Observability:** request id in MDC and printed on every log line (logback); basic metrics (Micrometer) still to do.
- [x] **Migrations:** Flyway, versioned, run at startup. Never edit an applied migration (§35.7).
- [x] **Tests:** unit + real-MySQL end-to-end + ArchUnit module/layer rules. (Testcontainers not needed: the MySQL tests use a local `_test` database.)

---

## 13. GL essentials (quick reference)

- Every journal entry: `sum(debits) == sum(credits)`. Enforce at creation.
- Posted entries are **immutable**. Fix mistakes with a reversing entry + a new correct entry.
- **Posting periods** are open/closed; posting into a closed period is rejected.
- **Sub-ledgers** (AR, AP, inventory) reconcile to a GL **control account**. Build the reconciliation report early.
- Journal lines support optional **dimensions** (cost center, department, project, location) from the start.
- Core reports: trial balance, GL detail, balance sheet, income statement, sub-ledger reconciliation.

---

## 14. Build order and progress

Moved to [Status and to-dos](#status-and-to-dos), at the top.

---

## 15. Known gaps & loose ends

Moved to [Status and to-dos](#status-and-to-dos), at the top ("Open gaps").

---

## 16. Multi-company users & permissions

_Status: built 2026-11-22 (migration V4); the access admin API 2026-11-28 (§16.15, no migration)._

### 16.1 Decisions this design rests on

- **Single instance**, on premise. No Redis: permissions are cached in memory, sessions stay in MySQL. Both sit behind interfaces, so Redis can be added later as one more implementation.
- **One user account, member of several companies.** Roles and per-user overrides are granted **per company**.
- **Method-level and field-level permissions only.** No record-level rules: the company filter stays the only mandatory row condition.
- **Permissions are declared in code**, so the code is the single source of truth and an upgrade that adds permissions is visible. Customization ships as a release; no runtime-defined permissions.
- **The company is chosen per request, not per session** (§16.7).

### 16.2 Concepts

| Concept             | Scope           | Meaning                                                                                       |
| ------------------- | --------------- | --------------------------------------------------------------------------------------------- |
| **User**            | Install-wide    | One identity: `user_no`, name, password; a row of the SYSTEM company (§35.3).                 |
| **Membership**      | User × company  | The user may work in this company. Can be disabled without touching the user or other companies. |
| **Permission**      | Install-wide    | A name declared in code, e.g. `masterdata.product.read`.                                      |
| **Role**            | Company         | A named set of permissions (`ACCOUNTANT`, `CLERK`), each company's own; code unique in it.     |
| **Role assignment** | User × company  | "Marie is ACCOUNTANT in company 1 and CLERK in company 2."                                    |
| **Override**        | User × company  | One permission explicitly GRANTed or DENIed to one user in one company.                       |

**Roles are per company** (decided 2026-12-09, reversing the first design's install-wide roles): each company owns its roles and changes them without affecting the others. An accountant of several companies still works: companies made from the same setup profiles (§34) have the same role codes, and "accountant in companies 2, 3 and 4" is one cross-company action (`assign-role`, `copy-access`, §16.15) that writes ordinary per-company rows, audited in each. Keeping definitions alike is not automatic: a change to `ACCOUNTANT` in one company stays there. Composite foreign keys (§35.3) stop a membership holding another company's role.

**The SYSTEM company** (id 1) is where install administration happens: users, companies, the install-wide schedules (§16.7). Its members with `users.access.manage` there are the **install administrators**, who may act in every company.

### 16.3 Permission names

Lowercase dot-separated segments, camelCase within a segment, validated by regex `[a-z][a-zA-Z0-9]*(\.[a-z][a-zA-Z0-9]*){2,}`:

```
<module>.<resource>.<action>                    methods / operations
<module>.<resource>.field.<field>.read|write    fields (only for sensitive fields); <field> may name a group

masterdata.product.read          list / query products
masterdata.product.create
masterdata.product.update        PATCH products
masterdata.product.delete
masterdata.product.field.cost.read     see what products cost (a field group: every cost and margin field)
sales.order.post                 a business action, not CRUD
users.role.manage
users.membership.manage
audit.history.read               see records' change history (on top of their read permission; declared by ModuleHost)
```

Rules:

- **Fields are open by default.** A field with no declared permission is visible/writable to anyone who holds the entity-level permission. Field permissions are the exception, for sensitive data (cost, salary, margins).
- Field read ≠ field write: `write` does not imply `read`; declare both when a field is restricted. A field the caller may not read can't be written either: it is unknown to them (`UNKNOWN_FIELD`).
- **Field groups** (2026-12-11): when several fields are hidden for the same reason, one permission covers them all, on any number of entities, and its `<field>` segment names the group. One exists: `masterdata.product.field.cost.read` (`ItemsApi.COST_READ`), on `product.unitCost`, `priceChangeLine.unitCost` and `.marginPercent`, `inventoryJournalLine.unitCost`. Without it, a price change's lines still get their cost (the server computes them) and its `BELOW_COST` warning still shows, without the value; an inventory journal line can't be given a unit cost, so it is posted at the average or product cost.
- **Never reuse or rename a permission name casually.** Grants are stored by name; a rename silently revokes it everywhere. Renames go through a Flyway data migration that rewrites stored grants.

### 16.4 How a module declares permissions

Phase 0 of `ERPModule` (§4.1), before entities, so `EntityRegistry.freeze()` can check that every field permission is declared:

```java
// ItemsModule
@Override
public void registerPermissions(PermissionRegistry permissions) {
  permissions
      .declareEntity("masterdata.product", "products")              // .read .create .update .delete
      .declareEntity("masterdata.productCategory", "product categories")
      .declareFieldRead("masterdata.product", "cost", "See what products cost: ...");  // masterdata.product.field.cost.read
}

// ItemsApi: the name, for the other modules' fields
String COST_READ = PermissionRegistry.fieldRead("masterdata.product", "cost");

// Product, PriceChangeLine, InventoryJournalLine: a restricted field
public static final Field<Product, BigDecimal> UNIT_COST = DEF.unitCost(...)
    .readPermission(ItemsApi.COST_READ);

// A hand-written route checks through PermissionChecker (EntityEndpoints does it for generic routes)
permissionChecker.require(rc, "sales.invoice.post");
```

- `PermissionRegistry` follows the other registries' lifecycle: register at startup, `freeze()`, then immutable. Each permission has a name and a description (English only, §16.15).
- `PermissionChecker.require` fails on an **undeclared** permission (a typo would otherwise deny everyone); `EntityEndpoints` checks that at route registration.
- **Adding a field permission** (or a field to a group) is the declaration and `.readPermission(...)` / `.writePermission(...)` on each field. The generic paths then apply it with nothing more: reads, lists, `GET {path}/new`, exports and their PDFs, filters, sorts and search (`UNKNOWN_FIELD`), writes, document lines and drafts, history (masked, document lines included), `/meta` (forms, layouts, collections, FactBox columns, lookups) and reference titles. What isn't generic must be checked by hand, with `rc.hasPermission(...)`: values a module puts in a message or its params (the price change `BELOW_COST` warning), hand-written reports, prints and FactBox reports, and hand-written repositories' answers. `FieldPermissionsMySqlTest` fails on a unit-cost or margin field without a read permission, so a new entity can't forget the cost group.
- **Every route checks a permission, first** (2026-12-11): before it looks a record up or reads the body, so a caller without it gets 403 and learns nothing (not whether an id exists, not what the body should hold). A route whose permission depends on the body (the cross-company actions, §16.15) reads the body only to know where to check. The open routes are few and listed in `RoutePermissionsMySqlTest`, which calls every registered route as a member who holds nothing.

### 16.5 Effective permissions

For a given (user, company):

```
if membership missing or disabled, or company disabled  ->  no access to that company (403)

granted = ⋃ permissions of the user's enabled roles in this company
        ∪ (all registered permissions, if any of those roles has all_permissions)
        ∪ user GRANT overrides in this company
effective = granted − user DENY overrides in this company
effective = effective ∩ registered permissions        (stale names from old releases are ignored)
```

- **DENY beats everything**, including `all_permissions`. Simple to explain, and it lets you lock one sensitive action away from one admin.
- `all_permissions` is a flag on the role, not a list. An administrator role then automatically gets permissions added by future upgrades, without a data migration.
- Stored grants referencing a permission that no longer exists are ignored at runtime and **logged once at startup** (warn), so leftovers from a removed feature are visible but harmless.

### 16.6 Schema (migration V4)

As first built (V4 of the old history); today's tables are V1 and V2 of the baseline, each with `company_id` (users and credentials in the SYSTEM company, roles, grants and assignments in their own, with composite foreign keys, §35.3) and the standard columns of §35.2.

```sql
-- Users become install-wide.
users:                 DROP company_id;  ADD default_company_id BIGINT UNSIGNED NULL  (FK companies)
user_credentials:      DROP company_id

user_companies (                                   -- membership
  user_id, company_id, is_enabled, created_at, created_by,
  PRIMARY KEY (user_id, company_id)
)

roles (
  id, code VARCHAR(50) UNIQUE, name, description,
  all_permissions BOOLEAN NOT NULL,
  is_enabled, version, created_at/by, updated_at/by, deleted_at
)

role_permissions (
  role_id, permission VARCHAR(150),
  PRIMARY KEY (role_id, permission)
)

user_company_roles (
  user_id, company_id, role_id, created_at, created_by,
  PRIMARY KEY (user_id, company_id, role_id),
  FOREIGN KEY (user_id, company_id) REFERENCES user_companies (user_id, company_id)
)

user_permission_overrides (
  user_id, company_id, permission VARCHAR(150),
  effect VARCHAR(5) NOT NULL,                   -- GRANT or DENY (AccessForms)
  created_at, created_by,
  PRIMARY KEY (user_id, company_id, permission),
  FOREIGN KEY (user_id, company_id) REFERENCES user_companies (user_id, company_id)
)

user_sessions:         DROP company_id    (see 16.7: the company is chosen per request)
```

V4 also moved each existing user into a `user_companies` row for their old company (their default) and seeded the role `ADMINISTRATOR` with `all_permissions = TRUE`, assigned to nobody (§16.10).

Permission names are stored as strings, not as foreign keys to a `permissions` table: the code is the source of truth, and a table synced from it would just be a second copy to keep consistent.

**Rule for every company-scoped table:** business codes are unique **per company** (`UNIQUE (company_id, code, live_key)`, §35.3). `users.user_no` stays install-wide unique: it is the login name. `User.DEF` is SYSTEM-scoped, so the `createdByUser` join never filters on the request's company.

### 16.7 Choosing the company: per request, not per session

The session identifies only the _user_. The client says which company each request is for with an `X-Company-Id` header:

- Header present: must be a company the user is an enabled member of, else 403 `COMPANY_ACCESS_DENIED`.
- Header absent: the user's `default_company_id` (if still a valid membership), else their only working membership, else the SYSTEM company if it is their only one; if they have several and no valid default, 400 `COMPANY_REQUIRED`.
- Single-company users never need to send the header; the client for multi-company users always sends it.
- **The SYSTEM company** (id 1, §35.2) has no books. A request there reaches only the routes of the modules that serve it (`ERPModule.servesSystemCompany`: `users`, `system.scheduling`, `system.companies`), plus `/meta` and `/home`: `ModuleHost` hands those modules `Routes.alsoInSystemCompany()`, whose handlers mark the request, and `AuthFilter` answers any other route 403 `SYSTEM_COMPANY` when it resolves the company. There the caller holds only the permissions those modules and the platform declare, so `/meta`, `/home` and every check show and allow nothing else; the access rules (`AccessChecks`, §16.6) still read the stored grants, so an install administrator gives from what SYSTEM's roles hold. Its members are the install administrators: they manage users, access in every company (cross-company actions, §16.6), the companies themselves (§34.5) and the install-wide schedules (§17.5). `/auth/login` marks it `isSystem`, for the client to keep it apart. User accounts stay reachable from every company (decided 2026-12-10): a company's access admin still creates the users it adds.

Why not a "switch company" endpoint that changes the session: two windows share one session token, so switching in one would silently change the company the other writes to. Per-request selection makes "compare company 1 and company 2 side by side" safe.

`/auth/login` returns `companies` + `defaultCompanyId` so the client can pick; `/auth/me` returns the request's company and its sorted permissions, and since §23.15 C13 the time zone moments are shown in, the company's `today` and the session's `workDate`.

### 16.8 Request flow

```
RequestIdFilter
AuthFilter
  Bearer token -> SessionAuthenticator.authenticate(token) -> Principal(userId)     (no company yet)
Controller / EntityEndpoints
  RequestContexts.require(ctx)                       first call resolves, once per request:
     company     = X-Company-Id, else the default rules (16.7)
     permissions = CompanyAccess.permissions(user, company)   cached (CachedCompanyAccess, TTL PT5M)
                   miss -> CompanyAccessService: membership check + the 16.5 formula
                   not a member -> 403 COMPANY_ACCESS_DENIED
     language    = CompanyAccess.language(user, company)      (§23.5)
  PermissionChecker.require(rc, "masterdata.product.read")    403 PERMISSION_DENIED if missing
  FieldAccess.forPermissions(rc::hasPermission)               field-level, in EntityEndpoints
```

The company is resolved **lazily**: routes that need none (`/auth/logout`, preferences) call `RequestContexts.requireUserId(ctx)` and work for a multi-company user without a default. `/auth/login` and `/health/*` are company-independent.

### 16.9 Code layout

```
platform/security/
├── PermissionRegistry.java        declare(...), declareEntity(prefix, things[, actions...]), freeze(), contains(), all()
├── PermissionChecker.java         require(rc, permission) / has(...) / requireDeclared(permission)
│                                  THE single choke point. Throws ForbiddenException("PERMISSION_DENIED").
├── CompanyAccess.java             interface: permissions(user, company), defaultCompany(user), language(...)
├── CachedCompanyAccess.java       decorator, TTL auth.permissions.cacheTtl; invalidateUser / invalidateAll
├── AuthFilter.java                session only; the company is resolved by RequestContexts (16.8)
└── SessionAuthenticator.java      Principal(userId)

modules/users/                     (full tree in §4.4)
├── CompanyAccessService.java      implements CompanyAccess
├── EffectivePermissions.java      pure: the 16.5 formula
├── operations/LoadEffectivePermissionsOperation.java   membership check + formula; warns once per stale name
├── AuthorizationService.java      assign-role (CLI); invalidates the cache after commit
└── UserAccountService, RoleService, MembershipService   the admin API (§16.15)
```

**Cache invalidation:** every access change invalidates the affected user, or everything for a role change, **after** the transaction commits. Exact on one instance. The TTL only covers changes made directly in SQL, and `assign-role` run from the CLI (another process): it reaches a running server within the TTL.

### 16.10 Bootstrapping the first administrator

Same approach as `set-password`, a CLI command on the server jar:

```
java -jar stempy.jar assign-role USER_NO COMPANY_CODE ROLE_CODE
```

Adds the membership if missing, then the role. Run once on a fresh install with `ADMINISTRATOR`; everything after that can go through the API.

### 16.11 Error codes

| Situation                                        | Status | Code                     |
| ------------------------------------------------ | ------ | ------------------------ |
| Missing permission                               | 403    | `PERMISSION_DENIED`      |
| `X-Company-Id` not an enabled membership         | 403    | `COMPANY_ACCESS_DENIED`  |
| A route the SYSTEM company doesn't reach         | 403    | `SYSTEM_COMPANY`         |
| A route only the SYSTEM company reaches (§34.5)  | 403    | `SYSTEM_COMPANY_REQUIRED` |
| Several memberships, no header, no valid default | 400    | `COMPANY_REQUIRED`       |
| `X-Company-Id` not a number                      | 400    | `INVALID_COMPANY_ID`     |

`PERMISSION_DENIED` names the missing permission in the message, which helps admins fix role setups; permission names aren't sensitive.

At login, a user with **no** enabled membership gets the usual invalid-credentials error, so the response doesn't reveal that the password was right.

### 16.12 Tests

Unit: `PermissionRegistry` (name validation, duplicates, freeze), the 16.5 formula (role union, `all_permissions`, DENY wins, stale names dropped), the cache (TTL with a manual clock, invalidation), company resolution (16.7). `EntityRegistry.freeze()` rejects an undeclared field permission. MySQL end-to-end: a user in two companies with different roles sees different fields from the same query; a DENY override; `X-Company-Id` for a non-member is 403; a role change applies on the next request; `createdByUser` resolves across companies. The admin API: `AccessAdminRoutesMySqlTest` (§16.15). Every route: `RoutePermissionsMySqlTest` (§16.4). Field permissions in use: `FieldPermissionsMySqlTest` (§16.3).

### 16.13 Implementation order

All six steps built 2026-11-22 to 2026-11-28: the registry and phase, V4, effective permissions and the cache, company resolution and `PermissionChecker`, the `assign-role` CLI, the admin API (§16.15).

### 16.14 Out of scope

Record-level rules, role inheritance/hierarchies, time-limited grants, Redis. Each can be added later without changing the model above. Record-level access is the next one needed: the POS (§33.12) needs a cashier to see only their store's sessions and a salesperson only their own sales; it is its own design. Roles became per company on 2026-12-09 (§16.2).

### 16.15 Access administration (built 2026-11-28)

How to call it: docs/API_GUIDE.md §12. Under `/access`, in `modules/users`:

| What | Routes | Permissions | Orchestrator |
| --- | --- | --- | --- |
| Permission catalogue | `GET /access/permissions`: each with its `group` (the resource, `PermissionRegistry.group`), `field`, and for a field permission the `fields` it covers (`EntityRegistry.fieldsWithPermission`), so the role editor lists field permissions under their resource | `users.role.read` or `users.access.read` | `RoleService` |
| User accounts (install-wide) | generic QUERY / GET / history on `User.DEF`; hand-written POST, PATCH, `POST {id}/password` (a `setPassword` record action) | `users.user.read` / `.manage` | `UserAccountService` |
| Roles (the request company's) | generic QUERY / GET / history on `Role.DEF`; hand-written POST, PATCH (`permissions` in the body), `GET {id}/permissions` | `users.role.read` / `.manage` | `RoleService` |
| Members of the request's company | `GET /access/members`, `GET` / `PUT /access/members/{userId}` | `users.access.read` / `.manage` | `MembershipService` |

Decisions:

- **Same shape as the GL accounts** (§22): generic reads, so `/meta`, layouts, search and history come free; hand-written writes on the same paths and bodies (`declareWrite`), because they need rules the generic writes can't run (passwords, sessions, permission rows, the checks below).
- **Install-wide data, checked in the request's company**, like currencies (§24): `users.role.manage` in one company changes a role every company uses. That's why the checks below look at every company a change reaches, not just the request's.
- **Users and roles are disabled, never deleted.** Both are referenced by `created_by` columns and audit entries everywhere. A role's `code` and a user's `userNo` can't change: the CLI and clients name them.
- **A member PUT replaces each part it sends** (`isEnabled`, `roles`, `overrides`). Memberships have no `version`: the access lock below serializes writers, and the last write wins.
- **No escalation** (`AccessChecks`, decided 2026-11-28). (1) A change may only add to someone's permissions what the acting user holds in the request's company, so only a holder of every permission can create or give an `allPermissions` role. (2) No change may give the acting user anything new in any company. This covers editing a role you hold in another company. (3) Changing an existing account (password, name, enabled) needs `users.user.manage` plus every permission the account holds, in every company it belongs to, enabled membership or not: setting someone's password is taking their access. Refused with `403 CANNOT_GRANT` / `CANNOT_MANAGE_USER`.
- **POS permissions stay out** (since 2026-12-12, §37.5): a role or an override naming a `pos.*` permission is `422 NOT_A_BACK_OFFICE_PERMISSION`, an `allPermissions` role holds none, and `GET /access/permissions` doesn't list them. POS roles give them.
- **No lockout.** A change may not leave a company where someone held `users.access.manage` with nobody who does (`409 LAST_ACCESS_MANAGER`). A company that never had a manager (a fresh one) isn't blocked. Bootstrap it with `assign-role`.
- **How the checks run.** The orchestrator takes an `AccessSnapshot` (every active member's effective permissions in the companies concerned) before and after the write, in the same transaction, and compares them. A refusal throws, so nothing is written. One rule, whatever the change was (role, override, membership, account).
- **One access change at a time.** Each starts by locking every `companies` row (`LockAccessOperation`), so two concurrent changes can't each see the other's manager still in place. This lock is taken before any consistent read, so the snapshot that follows sees what the previous change committed. Companies are few and access changes rare; other writers only take shared locks on those rows (foreign-key checks), briefly.
- **Cache.** A member or account change invalidates that user's cached access, and a role change invalidates everything, after the commit (§16.9).
- Audit: account changes `CREATED` / `UPDATED` / `PASSWORD_CHANGED` on `user` (install-wide); role changes on `role`, the permission list as one `permissions` change; member changes on `user` *in that company*: `MEMBERSHIP_GRANTED` / `MEMBERSHIP_REVOKED`, `ROLE_ASSIGNED` / `ROLE_REVOKED`, `OVERRIDES_CHANGED`.

Tests: `AccessAdminRoutesMySqlTest`.

Loose ends:

- The per-company member changes aren't shown by any history route: `GET /access/users/{id}/history` shows the install-wide entries only.
- A snapshot costs two queries per member per company, which is fine for an on-premise install. Compute it in one query if member counts grow.
- Permission descriptions (in `/access/permissions` and a role's permissions) are English only: they are written in the code. Translating them means a `permission.<name>` label per permission. Deferred 2026-11-28.
- Companies can't be created or closed through the API (§25.2): SQL only.
- Users change their own password with `POST /auth/me/password` (built 2026-11-28): the current one is checked outside any transaction and throttled like a login (key `password-change|<userId>`, whatever the address), and a stale credential (reset meanwhile) is `409 PASSWORD_CHANGED`. Their other sessions end; the one making the change stays open.

---

## 17. Scheduler

_Status: built 2026-11-23 (migration V5). How to call the admin API: docs/API_GUIDE.md §7._

Runs recurring jobs ("every 15 minutes", "daily at 07:00", "every Tuesday", "the first Monday of the month"). **Code says what, the database says when:** a module registers **job types** in code; rows of `scheduled_jobs` (**schedules**) say which job runs when, for which company, with which parameters. Each execution is a **run** in `scheduled_job_runs`.

### 17.1 Decisions this design rests on

- **The table is the source of truth, read on every poll.** There is no in-memory copy to reload: an edit through the API or with plain SQL applies within one poll (5 s). Timing changes are detected by a fingerprint (§17.3), so SQL edits need no extra step.
- **Several instances may share the database; no Redis.** Claiming a due schedule is a short transaction with `SELECT ... FOR UPDATE SKIP LOCKED` that also takes a **lease** (`locked_by`, `locked_until`). The lease is renewed while the job runs and taken over after a crash. MySQL is already a hard dependency, so a second coordination system would add a failure mode without adding a guarantee. The planned `DistributedLock (Redis)` was dropped.
- **The database clock decides "now"** (`UTC_TIMESTAMP()`, read once per transaction and bound as a parameter), so instances with drifting clocks still agree on what is due and when a lease expires.
- **An own cron parser** (`schedule/CronExpression`), not Quartz or cron-utils: a learning goal, no dependency, and the scheduler needs only next-fire-time computation. It supports standard 5-field cron plus `L`, `MON#1`, `5L` and the `@daily`-style shortcuts. It is tested against month ends, leap years and both DST transitions.
- **CRON and INTERVAL.** A CRON is evaluated in the schedule's IANA time zone (07:00 stays 07:00 local across DST). An INTERVAL is a fixed rate counted from `start_at` (else `created_at`), so it does not drift and does not depend on how long a run takes.
- **Missed fires are not replayed.** After downtime a schedule runs once (`FIRE_ONCE`) or records a `SKIPPED` run (`SKIP`), then continues from now.
- **A job is an entry point like a controller.** It calls an orchestrator with the `RequestContext` its `JobContext` provides. The scheduler opens no transaction around it, because a long job may want to commit in batches (`Job.transactional` covers the one-transaction case).
- **Who a run acts as.** A scheduled run acts as the **SYSTEM** user with every declared permission. A manual run ("run now") acts as **the user who asked**: in a company with their own permissions there (checked again when the run starts), so `created_by` and later the audit log name them.
- **SYSTEM is seeded by the first migration** (§35.2): the SYSTEM user (disabled, no credentials) and the SYSTEM company, both id 1, each created by the SYSTEM user. `SystemActor` holds the ids. The CLI commands (`set-password`, `assign-role`) act as SYSTEM too. Test seeds (`TestSeed`) start their own companies and users at id 2. `set-password SYSTEM` is refused.
- **Job types guard who may schedule them.** Because scheduled runs have every permission, a job type can name a `permission` that is required to create, change, delete or run its schedules. Its `scope` (SYSTEM, COMPANY or ANY) also limits where schedules may live: housekeeping that spans companies is SYSTEM-only. A permission no module declares fails startup.

### 17.2 Concepts

| Term | What | Where |
| --- | --- | --- |
| Job type | Key (`users.purge-expired-sessions`), description, the `Job`, timeout, parameter rules, scope, permission, optional default schedule | Code: `ERPModule.registerJobs` |
| Schedule | Job key + when (CRON / INTERVAL + time zone, window, enabled) + for whom (company or install-wide) + parameters + failure policy | `scheduled_jobs` row |
| Run | One execution or skipped fire: trigger, attempt, status, timings, instance, outcome | `scheduled_job_runs` row |
| Trigger | `SCHEDULE` (a fire time), `RETRY` (after a failure), `MANUAL` ("run now", `requested_by` set) | |
| Status | `QUEUED` (manual, waiting) -> `RUNNING` -> `SUCCEEDED` / `FAILED` / `TIMED_OUT` / `ABANDONED`; or `SKIPPED` | |

### 17.3 Tables (V5)

`scheduled_jobs` holds the configuration (see the API guide for every field) plus runtime state written only by the scheduler:

| Column | Role |
| --- | --- |
| `next_run_at` | When it is due. NULL: disabled, finished (past `end_at`), or invalid. |
| `schedule_fingerprint` | SHA-256 of the raw timing columns `next_run_at` was computed from. A mismatch means "edited": recompute. NULL for a disabled row, so re-enabling starts from now instead of catching up. |
| `retry_attempt` | Consecutive failures of the current fire. |
| `locked_by`, `locked_until` | The lease: which instance runs it, until when unless renewed. |
| `last_run_at`, `last_status` | Denormalized for lists. |

Names are unique per company among live rows (`company_id`, `name`, `live_key`); the install-wide schedules are the SYSTEM company's rows. `ScheduleForm` requires the expression for its type and `end_at > start_at`. The scheduler's own writes leave `updated_at` alone, so they do not look like edits.

`scheduled_job_runs` copies `job_key` and `company_id` so history survives edits. `fire_key = "<scheduled_for epoch>:<attempt>"`, unique per schedule, makes **the database itself refuse to run the same fire twice**, a backstop under the lease. Manual runs have no fire key. Finished runs older than `scheduler.runRetention` are pruned by `scheduler.prune-runs`.

### 17.4 How it runs

Each instance runs one poll thread (`scheduler-poll`), a fixed pool of `workerThreads` **virtual** worker threads (`scheduler-worker-N`) and a watchdog thread. The workers are virtual for one reason, not throughput: interrupting a virtual thread blocked in socket I/O closes the socket, so a timeout or shutdown also stops a job stuck in a query (the JDBC call fails and Hikari discards the connection). A platform thread blocked in a MySQL read ignores the interrupt. Every `pollInterval`:

1. **Recompute.** Read every row (the table is small) and compare fingerprints. For changed rows, compute the next fire time inside the `[start_at, end_at]` window and store it, only if the fingerprint is still the one read (the first instance wins). An invalid row is logged once per edit and gets no `next_run_at`.
2. **Reap.** Lock rows whose lease expired (`FOR UPDATE SKIP LOCKED`), mark their `RUNNING` runs `ABANDONED`, clear the lease, and apply the retry rules.
3. **Claim**, in one short transaction, at most as many runs as there are idle workers, and only job keys registered on **this** instance (during a rolling deploy each instance runs what it knows):
   - due rows: a late fire is skipped or run once by `misfire_policy`. Otherwise take the lease, move `next_run_at` to the next fire after now, and insert a `RUNNING` run;
   - then `QUEUED` manual runs whose schedule is not leased, one per schedule.
4. **Dispatch** the claims to the workers. Nothing waits in memory: what isn't claimed stays in the database for the next poll or another instance.

While a job runs, the watchdog **renews the lease** every lease/3 and **enforces the timeout** (schedule's `timeout_seconds`, else the job type's, else `scheduler.defaultTimeout`). Cancelling sets `isCancelled()` and interrupts the worker. A lost lease, or renewal failing for 2/3 of the lease (database unreachable), also cancels the job rather than let it run alongside another instance.

**Finish**, in one transaction: record the outcome on the run, release the lease (only if still ours), and for scheduled runs apply the **retry rules**. A success resets `retry_attempt`. A failure (`FAILED`, `TIMED_OUT`, `ABANDONED`) with retries left sets `next_run_at = now + retry_backoff_seconds * 2^attempt` (capped at 1 hour), unless the next regular fire comes first. Manual runs are never retried.

**Shutdown** (`Main`'s hook, before the pool closes): stop claiming, wait `shutdownGrace` for running jobs, then interrupt them. Their runs end `ABANDONED` and their leases are released, so another instance retries them at once.

**What this guarantees**
- One fire of a schedule starts at most once across all instances (lease + `fire_key`), and two runs of one schedule never overlap.
- A crashed instance's runs are detected within one lease (1 minute) and retried if the schedule allows it. A job may therefore run again after a crash in the middle: **write jobs so that re-running them is safe.**
- Edits apply within one poll; a disabled or deleted schedule stops firing (a run already in progress finishes).

### 17.5 Admin API and permissions

Module `modules/system/scheduling` (`SchedulingModule`), routes under `/scheduler`. Schedules and runs are generic resources (§23), over the request company's rows; the module serves the SYSTEM company (§16.7), where they are the install-wide ones (2026-12-10: the `systemSchedule` / `systemScheduleRun` resources of 2026-12-08, their `/scheduler/system-*` routes and the `scheduler.system.*` permissions are gone):

| Resource | Path | Rows | Read with |
| --- | --- | --- | --- |
| `schedule` (`Schedule`) | `/scheduler/schedules` | the request company's (`company_id = ?`); in SYSTEM, the install-wide ones | `scheduler.schedule.read` |
| `scheduleRun` (`ScheduleRun`) | `/scheduler/runs` | the request company's runs | `scheduler.schedule.read` |

- **Reads** are generic: `QUERY`, `/count`, `/export`, `GET /new`, `GET /{id}`, `/history`. Runs are read only (`register(READ)`), filterable by `scheduleId`, `status`, `trigger`, newest first; a run's `errorDetail` has `readPermission(scheduler.schedule.manage)`.
- **Writes** are hand-written through `SchedulingService` (`entities.writes`, `declareWrite(DELETE)` and its own `DELETE` route), `ScheduleForm`'s rules: POST / PATCH answer with the record as `GET` shows it. The company is the request's, never the body's (`scope` is gone). `jobKey` is set on create only. A create that gives no `scheduleType`, `cronExpression` or `interval` takes the job type's `DefaultSchedule` (type, expression, time zone), as the engine does for its own default rows.
- `jobKey` is `Field.oneOf` every job type (`SchedulingService.jobKeys`), set in `registerRoutes` once jobs are registered (phase 4). Which ones the request's company may schedule is `JobType.allows`: COMPANY and ANY in a working company, SYSTEM and ANY in SYSTEM; `GET /scheduler/job-types` lists only those, and a create of another answers `NOT_ALLOWED_FOR_JOB`. `parameters` is a `json` field (§23.4), checked by the job type's `ParameterValidator`.
- **`SchedulingService` is the schedules' `RecordRules`**: `canUpdate` / `canDelete` false without the job type's own permission, `canAct("runNow")` false also for a job this server doesn't have (§23.9).
- **Actions and page**: `runNow` (`POST {path}/{id}/run-now`, confirmed, an optional `ActionParam.json("parameters")`) queues a MANUAL run acting as the caller and answers with the schedule; the run shows in the page's `runs` collection (source: `scheduleRun` by `scheduleId`). `cronExpression` / `interval` are `visibleWhen` their `scheduleType` (§23.7). The `preview` custom tab is drawn by the client from `GET {path}/{id}/preview`; `POST /scheduler/preview` and `GET /scheduler/job-types` stay hand-written.
- **Audit**: a schedule's entries are under `schedule`, in its company (SYSTEM for the install-wide ones).

| Permission | Allows |
| --- | --- |
| `scheduler.schedule.read` | the request company's schedules and runs, the job types it may schedule |
| `scheduler.schedule.manage` | create, change, delete the company's schedules, and stack traces of failed runs |
| `scheduler.schedule.run` | run the company's schedules now (acting as the caller) |

Held in the SYSTEM company, they cover the install-wide schedules. On top of these, the job type's own `permission`, if any. The module edits the tables with its own repository; it never touches the engine (`platform.scheduler.internal`, enforced by ArchUnit).

**Labels** (`system.scheduling.yaml`): `schedule.*` and `scheduleRun.*` (`schedule.field.cronExpression`, `scheduleRun.section.timing`...), the enums are `enum.ScheduleType`, `enum.MisfirePolicy`, `enum.RunStatus`, `enum.TriggerType`. **A new job type needs its name** under `schedule.value.jobKey.<key>` in both languages, in the bundle of the module that registers it, whatever its scope. The platform's jobs are in `system.scheduling.yaml`. The server won't start without them, and a test module registering jobs ships them too (`test-jobs.yaml` in the modules' test resources). The `schedule` screen (`SchedulingScreen`, 2026-12-05) was dropped with the 2026-12-08 change.

### 17.6 Settings (`application.properties`)

| Key | Default | Meaning |
| --- | --- | --- |
| `scheduler.enabled` | `true` | `false`: this instance serves HTTP only |
| `scheduler.pollInterval` | `PT5S` | How often due schedules are looked for |
| `scheduler.workerThreads` | `4` | Jobs running at once on this instance |
| `scheduler.lease` | `PT1M` | Lock length without renewal; how fast a crash is detected |
| `scheduler.defaultTimeout` | `PT1H` | For job types and schedules without one |
| `scheduler.shutdownGrace` | `PT30S` | Wait for running jobs before interrupting them |
| `scheduler.runRetention` | `P90D` | History kept by `scheduler.prune-runs` |
| `scheduler.instanceId` | `host:pid:random` | Name of this instance in leases and runs |

### 17.7 Adding a job to a module

```java
// SalesModule
@Override
public void registerJobs(Scheduler scheduler, ServiceRegistry services) {
  scheduler.register(JobType.of("sales.daily-summary", "Emails yesterday's sales to the managers",
      ctx -> salesReports.sendDailySummary(ctx.requestContext(), ctx.parameters()))   // an orchestrator
      .withScope(JobType.Scope.COMPANY)                    // one schedule per company that wants it
      .withPermission("sales.report.read")                 // to schedule it, you must be allowed to read it
      .withTimeout(Duration.ofMinutes(10))
      .withParameters(p -> { /* throw ValidationFailedException.field("parameters.x", ...) */ }));
}
```

- Name it in the module's bundle, whatever its scope, or the server won't start (§17.5):
  `schedule.value.jobKey.sales.daily-summary: {en: Daily sales summary, fr: Résumé quotidien des ventes}`.
- Long loops call `ctx.throwIfCancelled()` between batches; `ctx.setResultSummary("42 invoices sent")` shows up in the history.
- A job that should exist on every install declares `.withDefaultSchedule(DefaultSchedule.cron(...))`. It is inserted on first start if no row (even a deleted one) uses the key, and never overwritten.
- Built in: `scheduler.prune-runs` (platform, daily 03:30), `outbox.prune` (platform, daily 03:45, §18), `audit.prune` (platform, daily 04:00, §20), `idempotency.prune` (platform, daily 04:15, §22.1) and `users.purge-expired-sessions` (hourly at :15), all SYSTEM-only.

### 17.8 Tests

See §10. The engine tests run the real scheduler against MySQL with test job types and a 100 ms poll. They cover two instances sharing 30 fires (each runs exactly once), crash recovery from a stale lease, retries with backoff, timeouts, both misfire policies, manual runs acting as the requester, edits made with SQL, and shutdown.

### 17.9 Known gaps and limits

- **Permissions are checked when a schedule is saved or run by hand, not at each scheduled run.** If the user who created a schedule loses the job's permission, the schedule keeps running (as SYSTEM) until someone changes it.
- **No alerting** on failures yet: `last_status`, run history and WARN logs only. Metrics (Micrometer) are still on the checklist (§12).
- **Minute granularity** for CRON (no seconds field); INTERVAL accepts whole seconds but at least `PT1M`.
- **DST:** a repeated local hour runs once, so an hourly CRON skips the extra hour in the fall. Use INTERVAL for "every N minutes of real time".
- **No calendars** (holidays, business days) and no job chaining or dependencies.
- **Every poll reads all schedules** to compare fingerprints: fine for hundreds to a few thousand rows, revisit beyond that.
- A run in progress when its schedule is deleted finishes normally; queued manual runs of it end `SKIPPED`.

---

## 18. Outbox

_Status: built 2026-11-24 (migration V6). No module uses it yet: the first consumer (emails, webhooks) plugs in with one `subscribeAsync` call._

For work that must happen **after** a business transaction but must **never break it**: emails, webhooks, search indexing, notifications. Financial side effects stay synchronous (§9).

Why not just call the email service after `commit()`? Either the process dies between the commit and the call (the email is lost), or the call happens first and the commit then fails (an email about an invoice that does not exist). The outbox removes both: inside the transaction nothing is sent, a row is **inserted** in `outbox`, and it commits or rolls back with the business data. A dispatcher delivers committed rows later, retrying until it succeeds or gives up.

### 18.1 Decisions this design rests on

- **Async event subscribers, not a separate "enqueue" API.** Business code keeps calling `eventBus.publish(uow, event)`. A module that wants to react later calls `eventBus.subscribeAsync(key, EventType.class, handler)`; publish writes one outbox row per matching async subscription (after the synchronous handlers), so one slow or failing consumer never holds up another.
- **Its own poll loop, not a scheduler job.** Scheduler INTERVALs are at least `PT1M`; an email should leave within about a second. The dispatcher reuses the scheduler's patterns (database clock, `FOR UPDATE SKIP LOCKED`, leases, graceful shutdown), not its engine.
- **At-least-once delivery, no ordering.** A crash after the handler ran but before its row was marked runs it again; parallel workers and retries reorder messages. Handlers must be idempotent (`OutboxDelivery.messageId()` is a stable idempotency key).
- **No lease renewal.** A claimed row is leased for its timeout + 30 s. Handlers are meant to be short; long work belongs in a scheduler job.
- **The event is stored as JSON with its class name** (`JsonMapperFactory`), and read back into that class. Renaming or moving an event class, or changing its fields incompatibly, strands pending rows: they go DEAD (visible, not silent).
- **Handlers act as SYSTEM** in the event's company with every declared permission, like scheduled jobs. They get no UnitOfWork (the publisher's is gone) and open their own if needed.
- **DEAD messages: table and logs only** (ERROR log, `last_error` with stack trace). No admin API yet; requeue with SQL (§18.5).

### 18.2 Using it

```java
// In a module's registerEventHandlers(eventBus, services):
eventBus.subscribeAsync("search.index-entity", EntityChanged.class,     // key: stable, stored in each row
    (delivery, event) -> searchIndexer.reindex(event.entity(), event.id()))
  .withMaxAttempts(10)                                                  // optional, default outbox.defaultMaxAttempts
  .withTimeout(Duration.ofSeconds(10));                                 // optional, default outbox.defaultTimeout
```

- Keys look like job keys (`module.what`) and are unique; never rename one while rows may be pending.
- Throwing means "retry later". `delivery.attempt()`, `maxAttempts()`, `isLastAttempt()` tell where you are.
- A handler that loops should stop when its thread is interrupted (timeout, shutdown).
- An event that can't be serialized fails the **publisher's** transaction: a programming error should be loud.

### 18.3 Table (V6)

| Column | Role |
| --- | --- |
| `subscription_key` | Which async handler |
| `event_type`, `payload` | Event class name and its JSON |
| `company_id`, `created_by` | `DomainEvent.companyId()`, `DomainEvent.userId()` (who caused it) |
| `status` | `PENDING` -> `PROCESSING` -> `SUCCEEDED` / back to `PENDING` (retry) / `DEAD` |
| `attempt` | Attempts started (incremented at claim) |
| `available_at` | Not claimed before this: the retry backoff |
| `locked_by`, `locked_until` | The lease while `PROCESSING` |
| `last_error` | Message and stack trace of the last failure |
| `created_at`, `processed_at` | Enqueued; became `SUCCEEDED` / `DEAD` |

### 18.4 How it runs

`ModuleHost.startOutbox(settings)` (server mode only) starts, on each instance, one poll thread (`outbox-poll`), a fixed pool of virtual worker threads (`outbox-worker-N`, virtual so that a timeout also stops a handler stuck in a query, as in §17.4) and a watchdog. The loop:

1. **Reap** (once per `pollInterval`): `PROCESSING` rows whose lease expired go back to `PENDING` after the backoff, or `DEAD` if that was their last attempt.
2. **Claim**, in one short transaction, at most as many `PENDING` rows with `available_at <= now` as there are idle workers, only for subscription keys registered on **this** instance: `PROCESSING`, `attempt + 1`, lease = now + timeout + 30 s.
3. **Deliver** on a worker: read the event back, call the handler; the watchdog interrupts it at its timeout. Then, in a new transaction: `SUCCEEDED`; or `PENDING` with `available_at = now + retryBackoff * 2^(attempt-1)` (capped at 1 h); or `DEAD` when attempts are used up or the row can't be read back. Each of these updates checks `locked_by` and `attempt`, so a late result never overwrites an attempt that took over after the lease expired.
4. **Sleep** until the next poll, or less: a worker finishing after a claim that filled every worker wakes the loop at once.

**Shutdown** (`Main`'s hook, after the web server and the scheduler, before the pool closes): stop claiming, wait `shutdownGrace`, then interrupt the handlers. Their rows go back to `PENDING` without counting the attempt, so another instance delivers them at once.

**Housekeeping:** the `outbox.prune` job (SYSTEM, daily 03:45 America/Toronto) deletes `SUCCEEDED` rows older than `outbox.retention` and `DEAD` rows older than `outbox.deadRetention`, in batches.

### 18.5 Operating it

```sql
-- What is stuck or dead?
SELECT id, subscription_key, status, attempt, available_at, LEFT(last_error, 200)
FROM outbox WHERE status IN ('PENDING', 'PROCESSING', 'DEAD') ORDER BY id;

-- Retry a dead message (after fixing the cause):
UPDATE outbox SET status = 'PENDING', attempt = 0, available_at = UTC_TIMESTAMP() WHERE id = ?;
```

### 18.6 Settings (`application.properties`)

| Key | Default | Meaning |
| --- | --- | --- |
| `outbox.enabled` | `true` | `false`: this instance delivers nothing (rows are still written) |
| `outbox.pollInterval` | `PT1S` | How often pending rows are looked for when idle |
| `outbox.workerThreads` | `4` | Handlers running at once on this instance |
| `outbox.defaultTimeout` | `PT30S` | For subscriptions without `withTimeout` |
| `outbox.defaultMaxAttempts` | `8` | For subscriptions without `withMaxAttempts` |
| `outbox.retryBackoff` | `PT10S` | Base of the exponential backoff |
| `outbox.shutdownGrace` | `PT15S` | Wait for running handlers before interrupting them |
| `outbox.retention` | `P7D` | `SUCCEEDED` rows kept this long |
| `outbox.deadRetention` | `P90D` | `DEAD` rows kept this long |
| `outbox.instanceId` | `host:pid:random` | Name of this instance in leases |

### 18.7 Tests

`EventBusAsyncTest` (platform, no database): subscriptions, keys, freezing, one row per matching subscription, payload JSON round trip, settings. `OutboxDispatcherMySqlTest`: delivery as SYSTEM, nothing for a rolled-back transaction, retries with backoff, DEAD, timeouts, expired and live leases of other instances, unreadable rows, two instances delivering 100 messages exactly once, shutdown. `BuiltInJobsMySqlTest`: `outbox.prune`.

### 18.8 Known gaps and limits

- **No admin API or alerting** for DEAD messages: logs and SQL only. The admin API and its client screen are planned with the first async subscription (Status, under PDFs).
- **No ordering**, and no per-key serialization (two events about one invoice may be handled in parallel).
- **Pending rows of a removed subscription wait forever** (no instance claims an unknown key). Delete them by hand.
- **CLI commands write rows but never deliver them**; a running server does.
- **No "wake on commit"**: a message waits up to `pollInterval` even on an idle server.

---

## 19. Tax

_Status: built 2026-11-24 (migration V7), calculation only; admin routes built 2026-12-11 (V10, §19.6); exemptions built 2026-12-22 (V33 and V34, §19.7). Sales calls it (§28.4) and posts the taxes through its own setup's accounts (§28.6); products check their tax category with it._

Sales taxes for every Canadian province and territory (GST, HST, QST, PST/RST), data-driven: rates and rules are rows, not code. Module `modules/tax` publishes `TaxApi`.

### 19.1 Decisions this design rests on

- **Rules, not hard-coding.** Place of supply (`CA-QC`) + tax category of the line (`STANDARD`, `ZERO_RATED`, `EXEMPT`) + document date -> `tax_rules` -> a tax group, or "no tax". The group's rates valid on that date apply. A new province or category is data.
- **Each company's own data** (§35.3). Government rates are the same everywhere, but a company starts from the `ca-tax` profile (§34) and edits its own copy (§19.6), so one company's change never reaches another.
- **Rates are percent** (`9.975000`), with validity dates. A rate change is a new row in the same group (`NS_HST_15` until 2025-03-31, `NS_HST_14` from 2025-04-01); the date picks one.
- **Rounded once per rate, on the document, then spread over the lines** with `Money.roundKeepingTotal` (§6): the document's tax is the tax on its subtotal, and the line taxes add up to it exactly, credit notes mirroring invoices line by line. A line may show a cent more or less than it would alone (e.g. three lines of 10.00 in Quebec: QST 0.99 / 1.00 / 1.00 = 2.99, not 3.00).
- **Snapshots, never recomputed.** The result carries, per line and per rate, the rate as applied (code, description, kind, percent), its base, tax and recoverable part. Documents store it; a later rate change never alters an issued document.
- **Gaps are errors, not zero tax.** No rule for a place, category and date is `TAX_RULE_NOT_FOUND` (409); only a rule with no group means "no tax". Only current rates are seeded, so a document dated before them fails instead of being taxed wrongly.
- **Before-tax prices only**; tax-included prices are not supported.

### 19.2 Using it

```java
TaxResult r = taxApi.calculate(uow, new TaxRequest(invoiceDate, "CA-QC", Money.currency("CAD"), List.of(
    new TaxLine("1", Money.of("100.00", "CAD"), "STANDARD"),
    new TaxLine("2", Money.of("-30.00", "CAD"), "STANDARD"),           // a discount line
    new TaxLine("3", Money.of("50.00", "CAD"), "STANDARD", "CA_GST"))));  // own group: GST only
r.taxTotal();   r.rates();   // per rate: base, tax, recoverable (what the document prints, what returns report)
r.lines();                   // per line, per rate: the snapshot to store
```

- Use the **caller's UnitOfWork**: the taxes are read in the transaction that saves the document.
- Line amounts are **rounded before tax** (quantity x price - discount, rounded by the caller), negative for credits and discounts; one currency per request.
- A line's own `taxGroup` replaces the rules (and their dates): the hook for exempt customers until exemption certificates exist.
- Errors: `ValidationFailedException` lists every bad field (unknown place / category / group, wrong currency, unrounded amount, duplicate key); `ConflictException` `TAX_RULE_NOT_FOUND` / `TAX_RATE_NOT_FOUND` for gaps; `IllegalStateException` for inconsistent data (overlapping rules, two rates of one kind in a group on one date).

### 19.3 Tables (V7)

Each company has its own rows (`company_id`, §35.3). No migration fills them: the Canadian data below is the `ca-tax` setup profile (§34, `company-setup/ca-tax/`), which the test stack applies to every test company. A company created without it has no tax data.

| Table | Holds |
| --- | --- |
| `tax_jurisdictions` | `CA` and `CA-AB` ... `CA-YT` (ISO 3166) |
| `tax_categories` | `STANDARD`, `ZERO_RATED` (input tax credits allowed), `EXEMPT` (none) |
| `tax_rates` (V1 + V7) | code, percent, `tax_kind` (GST / HST / QST / PST: which return), levying jurisdiction, `recoverable_percent` (100, PST 0), `is_compound`, `calculation_order`, validity |
| `tax_groups`, `tax_group_lines` | which rates go together (`QC_GST_QST` = GST_5 + QST_9_975); every version of a rate |
| `tax_rules` | (jurisdiction, category, validity) -> group, or NULL for no tax |
| `companies.base_currency_code` | ISO 4217, default CAD |

Disabled rows drop out with what refers to them (`TaxRepository`): disabling a group removes its rules, so documents get `TAX_RULE_NOT_FOUND` rather than a rule pointing nowhere.

### 19.4 Code

```
modules/tax/
├── TaxApi.java              calculate(uow, TaxRequest) + its request / result types (nested: public surface);
│                            isCategory(uow, code): an enabled category, what products and lines may name
├── TaxService.java          TaxApi: LoadTaxRuleSetOperation, then TaxCalculator
├── TaxCalculator.java       Pure: rules -> rates -> per-rate document rounding -> line snapshots
├── TaxRuleSet.java          The tax data in memory; groupFor(place, category, date), ratesOf(group, date)
├── TaxRepository.java       Live, enabled rows of the tax tables
├── TaxJurisdiction, TaxCategory, TaxRate, TaxGroup + TaxGroupLine, TaxRule
│                            The entities of the admin routes (§19.6)
├── Tax{Jurisdiction,Rate,Group,Rule}Service.java
│                            Their RecordRules / DocumentRules (§19.6)
├── TaxSetupService.java     The ca-tax profile's rows (§34), through TaxSetupRepository
├── TaxAdminRepository.java  What the rules ask: a rate or group in use, a jurisdiction's parent
├── operations/              LoadTaxRuleSet, CheckTaxRuleOverlap, CheckTaxRowInUse, FindJurisdictionParent...
└── TaxModule.java           Publishes TaxApi; the admin routes and permissions (§19.6)
```

Tests: `TaxCalculatorTest` (pure: provinces, rate change, rounding, discounts, credit notes, categories, group override, compound, errors, 1,000 random documents), `TaxApiMySqlTest` (V7's data: every province and territory, snapshots, disabled rows), `TaxAdminMySqlTest` (§19.6).

### 19.5 Known gaps and limits

- **Seeded rates must be verified** against CRA and the provinces before production. A future rate change is entered through the admin routes (§19.6), in each company.
- **Construction in BC, MB, SK:** contractors on real-property contracts usually pay PST on materials instead of charging it. Needs its own category (e.g. `REAL_PROPERTY_CONTRACT` -> GST only), not yet seeded.
- **Exemptions are per document, by kind of tax** (§19.7): no exemption on a single line (a line's `taxGroup` remains for that), no rule on where the goods are delivered; **no ITC / ITR claim reports**. Tax payable accounts live in the sales setup (§28.6); tax receivable (input tax credits) comes with purchasing.
- **No place-of-supply logic**: the caller says where the supply is made.
- **The data is read on every call** (a few small queries); cache it if it ever shows up in profiles.
- **One currency per request**: the caller converts afterwards (sales does, at posting, §28.5).
- **Gaps show at calculation only.** The admin routes refuse overlapping rules but not a gap between two rules (a day no rule covers); the first document dated in it gets `TAX_RULE_NOT_FOUND`. A rules screen showing each jurisdiction and category as a timeline would make gaps visible: a first candidate for a custom client screen (§23.12).

### 19.6 Admin routes

_Status: built 2026-12-11 (migration V10)._ Each company edits its own tax data through the generic routes (§5, §23): lists, records, history and `/meta`, so the client's generic screens show them with no code of their own. V10 gave the tables the standard columns of a table people edit (§35.2); setup (§34) still fills a new company, writing those columns itself.

| Resource | Route | Permissions | Delete |
| --- | --- | --- | --- |
| `taxJurisdiction` | `/tax/jurisdictions` | `tax.jurisdiction.read`, `.create`, `.update` | never: disabled instead |
| `taxCategory` | `/tax/categories` | `tax.category.read`, `.create`, `.update` | never: disabled instead |
| `taxRate` | `/tax/rates` | `tax.rate.*` | while no group holds it |
| `taxGroup` (document, `lines` of `taxGroupLine`) | `/tax/groups` | `tax.group.*` | while no rule names it |
| `taxRule` | `/tax/rules` | `tax.rule.*` | always |

Decisions:

- **Jurisdictions and categories are disabled, never deleted.** A place of supply and a product or line name them by code (`products` and `sales_invoice_lines` reference `tax_categories (company_id, code)`), so they have no `deleted_at`: their code keys stay whole, which those foreign keys need (MySQL 8.4 refuses a foreign key to a non-unique key). `StandardEntity.defineWithoutDelete` declares such an entity: the standard columns but `deleted_at` and `live_key`, and no DELETE route.
- **A rate change is a new rate** (§19.1). A rate's jurisdiction, kind, percent, compounding, recoverable share, calculation order and start date are create-only; its description, end date and `isEnabled` stay editable. To change a rate: close the old one (`validToDate`), create the new one from the next day, add it to the group. Issued documents keep their snapshots (§19.1), so they never depend on a rate's row.
- **Codes are create-only** everywhere (documents keep them), upper case, digits, `_` and `-` (`TaxSetupService.CODE_PATTERN`, as setup reads them).
- **A rule is for one jurisdiction and category**, both create-only; its group, dates and `isEnabled` can change.

Rules beyond the field declarations (each with its test in `TaxAdminMySqlTest`):

- `TaxRuleService`: `OVERLAPPING_RULE` on `validFromDate` when another live rule of the jurisdiction and category, enabled or not, covers some of the days (the engine refuses to choose; a disabled one counts so that enabling it again can't create an overlap); `BEFORE_START` on `validToDate`. Setup uses the same check (`CheckTaxRuleOverlapOperation`).
- `TaxRateService`: `BEFORE_START`; a delete is `409 RECORD_LOCKED` while a live line of a live group holds the rate (`_meta.can.delete` false).
- `TaxGroupService`: `DUPLICATE_RATE` on `lines[i].taxRateId`; a delete is `409 RECORD_LOCKED` while a live rule names the group.
- `TaxJurisdictionService`: `PARENT_CYCLE` on `parentId` when the parent is the jurisdiction itself or one under it.
- References: the generic checks (`INVALID_REFERENCE`, `422 DISABLED` for a new reference to a disabled row, §35.5).

Deleted rows drop out of the calculation like disabled ones (`TaxRepository`), and so do disabled group lines. A deleted rate's or group's code is free again (`live_key`).

### 19.7 Tax exemptions

_Status: built 2026-12-22 (V33), §33.15 step 8a: the types, the customer's exemption, back-office invoices and credit notes, the exempt sales report. At the till 2026-12-22 (V34), step 8b._

- **A type names kinds of tax, not groups** (`tax_exemption_types`: `code`, `name`, `exemptGst`, `exemptHst`, `exemptQst`, `exemptPst`, `numberRequired`, `isEnabled`), so one type works in every province: a status card takes GST and QST off in Quebec, HST in Ontario. `TaxRequest.exempt` (a set of `TaxKind`) drops those rates from every line; `TaxApi.exemption(uow, companyId, code)` reads a type, enabled or not. Disabled, never deleted; customers and documents keep the code (foreign keys by code, as tax categories).
- **The `ca-tax` profile seeds `FIRST_NATIONS`** (all four kinds, number required) **and `EXPORT`** (all four, no number: an optional reference such as a bill of lading). Decided with the user 2026-12-22: those are the sawmill's two cases. **Whether a sale qualifies** (bought on a reserve or delivered there, shipped outside Canada) **is training, not a rule**: the type only takes the taxes off and keeps the number.
- **The customer's exemption on file**: `customers.tax_exemption_code`, `_number`, `_expires` (the last day it holds; null: no end). A number or an expiry needs a type (`REQUIRED`); an unknown type is `UNKNOWN_TAX_EXEMPTION`; a type's required number is `REQUIRED` on the customer too. A disabled type may stay on a customer: documents no longer take it. `CustomersApi.CustomerInfo.taxExemption` and `taxExemptionOn(date)`.
- **A document's exemption**: `tax_exemption_code`, `_number`, `_holder` (whose certificate it is when not the customer's, a walk-in at the till; null: the customer) on `sales_invoices` and `posted_sales_invoices`, copied at posting. **A new draft takes its customer's** while it holds on the invoice date and its type is enabled; **a draft changing customer** whose exemption wasn't touched takes the new customer's, or none. An exemption given or removed by hand stays. **A credit note of an invoice always has the invoice's** (set on every save, `CREDIT_EXEMPTION_MISMATCH` at posting), so a credit gives back taxes as they were charged; a credit note of no invoice has its own.
- **Posting refuses** an unknown type (`UNKNOWN_TAX_EXEMPTION`), a disabled one (`TAX_EXEMPTION_DISABLED`), a missing number its type requires (`taxExemptionNumber: REQUIRED`, a draft may wait for it), and the customer's own exemption expired by the invoice date (`TAX_EXEMPTION_EXPIRED`); a credit note of an invoice is spared all but the first, since it mirrors the invoice. The draft refuses a newly chosen disabled type, and a number or holder without a type. `SalesApi.Sale.taxExemption` carries one for a sale posted at once (the till's, 8b).
- **At the till** (8b, V34): the cart has `taxExemptionCode`, `_number`, `_holder`, filled from the customer and posted on the cart's invoice and its credit notes; a walk-in's needs the holder. §33.15 step 8b.
- **Printed** under the invoice's totals: the type's name, the number and the holder. The exempted taxes are simply absent.
- **The exempt sales report** `salesTaxExemptions` (`GET /sales/reports/tax-exemptions?from&to&code`, `sales.invoice.read`, like the sales statistics): every posted invoice and credit note with an exemption, by date, with the customer, holder, type, number and the amount before tax in the base currency (credit notes below zero), each row opening its document.
- **Permissions**: `tax.exemptionType` (read, create, update: CONTROLLER through `tax.**`); `tax.exemptionType.read` added to AR_CLERK, SALES_REP and SALES_MANAGER in `standard-roles`, who pick a type on customers and invoices.
- Tests: `TaxCalculatorTest` (all kinds, one kind, a kind the place doesn't charge), `SalesTaxExemptionsMySqlTest`, `PosTaxExemptionsMySqlTest`.

---

## 20. Audit trail

_Status: built 2026-11-24 (migration V8). How to read a history: docs/API_GUIDE.md §5._

Who changed what, when, and from what to what, for every generic write and for the hand-written writes that matter for security.

### 20.1 Decisions this design rests on

- **Same transaction, no exceptions.** `AuditLog.record(uow, entry)` writes with the caller's UnitOfWork: an entry exists if and only if its change committed, and a change whose entry can't be written fails. Not the outbox: an audit trail that may miss writes is not one.
- **Old and new values, only what changed.** A generic update first locks the row and reads the current values of the fields it changes (`SELECT ... FOR UPDATE`, one extra query); `EntityChanged` carries field -> old/new, compared by value (`0.2500` equals `0.25`). A PATCH that changes nothing records nothing.
- **One sink, two producers.** `AuditTrail` (an `EntityChanged` listener, subscribed by ModuleHost before any module) records every generic create / update / delete with no module code. Hand-written writes call `AuditLog` from the operation that makes the change: role assignments and memberships (`users`), password changes (never a value), schedules (`system/scheduling`), number series and counter moves (`system/numbering`).
- **Names as clients see them.** Changes are keyed by API field names; `FieldChanges.records(before, after)` diffs two versions of any record for hand-written writes.
- **Reading respects field permissions.** A history shows `{"masked": true}` for a field the reader may not read (its `readPermission`, or an internal field): that it changed, not to what. Internal fields are never written in the first place (clients can't set them).
- **No foreign keys.** The history outlives the rows and users it names; `UserDirectory` (implemented by `users`) still names deleted users.
- **Kept 7 years, never less than 6** (`audit.retention`, a `Period`): CRA and Revenu Quebec expect records kept 6 years after the year they relate to.

### 20.2 What is recorded

| Entity | Actions | Changes | Who writes it |
| --- | --- | --- | --- |
| every generic entity (`product`, `productCategory`, ...) | `CREATED`, `UPDATED`, `DELETED` | fields set on create; fields that changed on update; none on delete | `AuditTrail` (EntityChanged) |
| `user` (in the company concerned) | `MEMBERSHIP_GRANTED` / `_REVOKED`, `ROLE_ASSIGNED` / `_REVOKED`, `OVERRIDES_CHANGED` | `enabled`, `role`, overrides old and new; a repeat records nothing | `AssignRoleOperation`, `UpdateMemberOperation` (§16.15) |
| `user` (install-wide) | `CREATED`, `UPDATED`, `PASSWORD_CHANGED` | fields; never a password | the account operations (§16.15) |
| `role` | `CREATED`, `UPDATED` | fields; `permissions` as one change | the role operations (§16.15) |
| `schedule` | `CREATED`, `UPDATED`, `DELETED` | as for generic entities, API names (`isEnabled`) | the schedule operations |
| `numberSeries` | `CREATED`, `UPDATED`, `COUNTER_SET` | §21.7 | the numbering admin operations |
| `glAccount`, `glJournalEntry`, periods | `CREATED`, `UPDATED`, `POSTED`, `REVERSED`, close / reopen | §22 | the GL services |
| `salesInvoice` | generic saves, `POSTED`, `CREDITED` | §28.5, §28.7 | `DocumentEndpoints`, the posting operations |
| `company` | `UPDATED` (also `logo`: type and size, never the bytes) | §25.2 | generic, `CompanyLogoService` |

Not recorded: logins, logouts and sessions (activity, not data), manual runs (already in run history), the scheduler's and outbox's own bookkeeping.

### 20.3 Table (V8)

`audit_log`: `company_id` (the SYSTEM company, 1, for install-wide data), `entity`, `entity_id`, `action`, `created_by` (who acted: SYSTEM for a CLI command or a scheduled run), `request_id` (ties the entry to the request's log lines, `job-run-N` or `outbox-N-M`), `changes` JSON (`{"field": {"old": ..., "new": ...}}`, NULL when none), `created_at`. Indexed for a record's history (`entity`, `entity_id`, `id`) and for pruning (`created_at`). Rows are never updated.

### 20.4 Reading it

- `GET {entity path}/{id}/history`, added by `EntityEndpoints.register` next to READ, (schedules' too, since 2026-12-08: `schedule`, §17.5): newest first, paged, the caller's company only, with who acted (`id`, `userNo`, `name`). Needs the record's read permission **and** `audit.history.read` (declared by ModuleHost; `ADMINISTRATOR` has it).
- `AuditLog.history(uow, entity, id, companyId, limit, offset)` for code; `AuditHistory.view(...)` builds the masked response.

### 20.5 Adding audit to a hand-written write

```java
// In the operation, after the write, with the same UnitOfWork:
audit.record(uow, new AuditEntry("invoice", id, companyId, AuditEntry.UPDATED, in.userId(), in.requestId(),
    in.now(), FieldChanges.records(before, after)));   // or Map.of(...) for a specific action
```

Pass `userId` and `requestId` from the `RequestContext` down to the operation's input. Skip the entry when nothing changed. Never put secrets in `changes`.

### 20.6 Settings and housekeeping

| Key | Default | Meaning |
| --- | --- | --- |
| `audit.retention` | `P7Y` | Entries older than this are deleted by `audit.prune` (SYSTEM, daily 04:00 America/Toronto, in batches); at least `P6Y`, also for the job's `retention` parameter |

`Main` passes it with `host.configureAudit(AuditSettings.from(settings))`.

### 20.7 Tests

`FieldChangesTest`, `AuditHistoryTest` (masking, users), `AuditSettingsTest` (platform, no database); `AuditTrailMySqlTest` (product lifecycle over HTTP, rejected writes leave no entry, a write fails without its entry, history: names, paging, permissions, company isolation, deleted records); `SecurityAuditMySqlTest` (roles, memberships, passwords); `SchedulingRoutesMySqlTest` (schedule changes and history); `audit.prune` in `BuiltInJobsMySqlTest`.

### 20.8 Known gaps and limits

- **A deleted schedule's history has no route** (the route checks visibility like `GET`, which hides deleted schedules); the entries are there. Generic entities don't have this limit.
- **Per-company member changes have no route**: `GET /access/users/{id}/history` shows the install-wide entries only (§16.15); read the others with SQL.
- **Changes made with plain SQL are not audited.**
- **No company-wide search** (by user, date range): only per-record histories.
- **One extra query and an earlier row lock per generic update** (the old values).

---

## 21. Document numbering

_Status: built 2026-11-25 (migration V9). How to call the admin API: docs/API_GUIDE.md §8._

Human-readable numbers for issued documents (`INV-000042`, `CO-01203012346`), defined per company as data. Some kinds of document get gapless numbers, others accept gaps.

### 21.1 Decisions this design rests on

- **Formats are data, kinds of document are code.** A module declares a *document type* (key, the parameters it can supply, optional default series). Each company has its own *number series*: prefix, pattern and mode, editable through the admin API.
- **No dates in numbers.** There is no yearly reset or date token. A new format or a fresh start is a new series.
- **Caller-supplied parameters.** A pattern can include values the caller passes (`STORE_NO`, `TERMINAL_NO`) as plain strings. Numbering doesn't check that the store or terminal exists; those tables don't exist yet.
- **Every parameter in the pattern separates the counter.** Each (series, parameter values) pair has its own counter, so each terminal counts on its own and never waits for another. Uniqueness holds because the differing values are printed in the number.
- **Parameters have a fixed width.** Without padding, store `1` + terminal `23` and store `12` + terminal `3` would print the same. A parameter token must give a width; a longer value is rejected, never truncated.
- **Two modes, chosen per series.**
  - `GAPLESS` takes the number in the caller's transaction: a rollback gives it back, and the counter row stays locked until the caller commits.
  - `GAPS_ALLOWED` takes it in its own short transaction, committed at once: a rollback loses it, and nobody waits.
  - A document type can require `GAPLESS` (journal entries, invoices).
- **Numbers are online only.** The server hands out every number; terminals don't number offline.
- **A used series is frozen.** Once a series has a counter, its pattern, mode and start value can't change; to change the format, create a new series and make it the default. Changing which parameters are printed would otherwise restart counters into duplicates.
- **Counters only move up.** An admin can set a counter's next value to continue the old system's numbering, but never lower it.
- **The document table is the backstop.** Every numbered table has `UNIQUE (company_id, <doc>_no)`.

### 21.2 Concepts

| Concept | Where | Example |
| --- | --- | --- |
| Document type | code, `registerDocumentTypes` phase | `sales.customer-order`, parameters `STORE_NO`, `TERMINAL_NO` |
| Number series | `number_series`, per company | `CO`: `CO-{STORE_NO:3}{TERMINAL_NO:2}{SEQ:6}`, `GAPS_ALLOWED`, default |
| Counter | `number_series_counters`, per series + scope | scope `STORE_NO=012;TERMINAL_NO=03`, `last_number` 12345 |

A document type can have several series in a company (`CO` in stores, `WEB` online); exactly one enabled series is the default.

### 21.3 Pattern syntax

| Token | Meaning |
| --- | --- |
| `{SEQ:n}` | The counter, zero-padded to `n` digits; grows past `n` instead of failing. Exactly one per pattern. |
| `{PARAM:n}` | A parameter of the document type, left-padded with `0` to `n` characters. `n` is required. |
| anything else | Literal text: the prefix, separators. |

| Pattern | Values | Number |
| --- | --- | --- |
| `INV-{SEQ:6}` | | `INV-000042` |
| `JE{SEQ:8}` | | `JE00000042` |
| `CO-{STORE_NO:3}{TERMINAL_NO:2}{SEQ:6}` | store `12`, terminal `3`, counter 12346 | `CO-01203012346` |

**Checked when a series is saved:**
- exactly one `{SEQ}`
- only parameters the document type declares
- each parameter at most once
- a width on every token, between 1 and 20
- literal text in printable ASCII, with no spaces and no braces
- the whole pattern at most 255 characters, and the number at most 50 at its padded widths

**Checked when a number is requested:**
- every parameter of the pattern is present
- each value is letters, digits or `-` only, at most its width

- values for parameters the pattern doesn't use are ignored, since the caller doesn't know which series it gets

The counter scope is built from the trimmed, padded values, sorted by parameter name (`STORE_NO=012;TERMINAL_NO=03`, or `''` without parameters). So `12` and `012` are the same counter. Letters are kept as given, not upper-cased.

`NumberPattern` (pure) implements all of this: `parse(text, declaredParameters)` throws `IllegalArgumentException` for a bad pattern, and `apply(values)` throws `ValidationFailedException` (`params.NAME`: `REQUIRED`, `INVALID_CHARACTERS`, `TOO_LONG`) and returns the scope and `format(counterValue)`.

### 21.4 Using it

```java
// XxxModule: declare the type (new phase, after permissions and entities, before services)
@Override
public void registerDocumentTypes(DocumentTypes types) {
  types.register(DocumentType.of("sales.customer-order", "Customer orders")
      .withParameters("STORE_NO", "TERMINAL_NO")
      .withDefaultSeries("CO", "CO-{STORE_NO:3}{TERMINAL_NO:2}{SEQ:6}", Mode.GAPS_ALLOWED));
  types.register(DocumentType.of("gl.journal-entry", "Journal entries")
      .withGaplessSeries("JE", "JE{SEQ:8}"));  // gaplessRequired() + a GAPLESS default series
}

// An operation, with the caller's UnitOfWork, just before inserting the document:
String no = documentNumbers.next(uow, NumberRequest.of(companyId, "sales.customer-order")
    .param("STORE_NO", storeNo)
    .param("TERMINAL_NO", terminalNo)
    .series("WEB"));                     // optional: the default series otherwise
```

- **Name the type for the number series' `documentType`** in the module's bundle, or the server won't start (§21.7): `numberSeries.value.documentType.sales.customer-order: {en: Customer orders, fr: Commandes clients}`.
- **Take a gapless number last**, just before the insert, so the counter row stays locked only briefly.
- **Never delete a numbered gapless document**: cancel or reverse it (credit note, reversing entry). Drafts get no number.
- **Default series on first use.** If a company has no *default* series for the type (enabled or not) and the type declares one, it is created as the default, in a short transaction of its own (committed even if the caller rolls back). A disabled default is never replaced, and a series that already uses the default's code is never promoted: both give `NUMBER_SERIES_NOT_FOUND`. Two concurrent first uses: the second insert is ignored and both read the same row.
- **Errors:**
  - unregistered type: `IllegalStateException` (a wiring bug)
  - no usable series (none, disabled, unknown code, or no default declared): `ConflictException` `NUMBER_SERIES_NOT_FOUND`
  - missing or bad parameter value: `ValidationFailedException` (`params.STORE_NO`)

### 21.5 How a number is taken

The pool runs REPEATABLE READ (set explicitly in `DataSources`), which shapes every step (`JdbcDocumentNumbers`). Every "transaction of its own" below runs on `UnitOfWorkFactory.autonomous()`, a separate small pool (§21.11):

1. **Series:** read without locks in the caller's transaction (the requested code, or the enabled default). If the company has no default and the type declares one, it is inserted (`INSERT IGNORE`) and read back with a current read (`FOR SHARE`) in a short transaction of its own; the caller's snapshot may predate it.
2. **Check:** the stored pattern is parsed against the type's parameters, and a `GAPS_ALLOWED` series of a `gaplessRequired` type is refused. Either problem is an `IllegalStateException` (data written around the admin API).
3. **Values:** `NumberPattern.apply` checks the parameters and gives the scope.
4. **Counter row:** if it doesn't exist (a non-locking read), it is created with `INSERT IGNORE ... last_number = start_value - 1` in a short transaction of its own.
   - Not in the caller's transaction: concurrent first inserts there take shared locks that deadlock when they upgrade, and an `UPDATE` that finds no row leaves a gap lock blocking the insert until the caller commits.
   - Not `INSERT ... ON DUPLICATE KEY UPDATE`, for the same deadlock.
5. **Increment:** `UPDATE ... SET last_number = last_number + 1`, then `SELECT last_number`.
   - `GAPLESS`: in the caller's transaction. The row (that series and scope only) stays locked until the caller ends; a rollback undoes the increment.
   - `GAPS_ALLOWED`: in a transaction of its own, committed at once. If the counter was missing, step 4 runs and the increment is retried once.
6. **Render:** `format(last_number)`.

### 21.6 Tables (V9)

```sql
CREATE TABLE `number_series` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `document_type` VARCHAR(100) NOT NULL,          -- DocumentType key: 'sales.customer-order'
  `code` VARCHAR(50) NOT NULL,                    -- 'CO', 'WEB'
  `description` VARCHAR(255),
  `pattern` VARCHAR(255) NOT NULL,                -- 'CO-{STORE_NO:3}{TERMINAL_NO:2}{SEQ:6}'
  `mode` VARCHAR(32) NOT NULL,                    -- Mode.name(): GAPLESS or GAPS_ALLOWED
  `start_value` BIGINT UNSIGNED NOT NULL,         -- first value of every new counter
  `is_default` BOOLEAN NOT NULL,                  -- one per (company, document_type): unique on a generated column
  -- standard columns: version, created_at/by, updated_at/by, is_enabled, deleted_at (V27)
  UNIQUE KEY `uq_number_series` (`company_id`, `document_type`, `code`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`)
);

CREATE TABLE `number_series_counters` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `series_id` BIGINT UNSIGNED NOT NULL,
  `scope` VARCHAR(255) NOT NULL,                  -- 'STORE_NO=012;TERMINAL_NO=03', '' without parameters
  `last_number` BIGINT UNSIGNED NOT NULL,
  `created_at` DATETIME NOT NULL,
  `updated_at` DATETIME NOT NULL,                 -- bound from Java on every increment
  UNIQUE KEY `uq_number_series_counters` (`series_id`, `scope`),
  FOREIGN KEY (`series_id`) REFERENCES `number_series`(`id`)
);
```

A series that has issued numbers is never deleted (only disabled): its counters and the numbers it issued must stay explainable. An unused series that isn't the default can be soft-deleted (since 2026-12-05, V27); its code is then free again (`uq_number_series` ends with `live_key`, like every unique key, §35.5). "One default per document type" is `uq_number_series_default` on `default_key`, the document type while `is_default`, else NULL, written by the code (`SeriesRepository`, `NumberSeriesAdminRepository`).

### 21.7 Admin API and permissions

Module `modules/system/numbering` (`NumberingModule`), routes under `/numbering`. How to call it: docs/API_GUIDE.md §8. Like the scheduler's admin module, it edits the V9 tables with its own repository (`NumberSeriesAdminRepository`) and never touches `platform.numbering.internal` (ArchUnit).

| Route | Does |
| --- | --- |
| `GET /numbering/document-types` | Declared types: parameters, `gaplessRequired`, default series |
| `QUERY /numbering/series`, `GET /numbering/series/new`, `GET /numbering/series/{id}`, `GET .../history` | Generic (§23), on the `NumberSeries` entity: the current company's live series |
| `POST /numbering/series` | Create; validates the pattern against the document type and `gaplessRequired`. `isDefault` left out: `true` if the type has no default yet |
| `PATCH /numbering/series/{id}` | Description, enabled, default (switches the old default off in the same transaction); pattern / mode / start value only while unused (`NUMBER_SERIES_IN_USE`, 409). `isDefault: false` is refused (`CANNOT_UNSET`): an unset default would bring the type's built-in default back. `documentType` and `code` are read-only |
| `DELETE /numbering/series/{id}?version=N` | Soft delete (`DeleteSeriesOperation`, row locked first like `PATCH`): refused once used (`NUMBER_SERIES_IN_USE`, 409) or while the default (`NUMBER_SERIES_IS_DEFAULT`, 409: make another the default first). Deleted series are invisible everywhere, numbering included (`NUMBER_SERIES_NOT_FOUND` when named) |
| `GET /numbering/series/{id}/counters` | Counters: scope, values, last number, next number as it will print |
| `POST /numbering/series/{id}/counters/set-next` | `{params, nextNumber}`; creates the counter if needed; refuses to go down (`COUNTER_CANNOT_DECREASE`, 409); answers with the series as `GET` shows it |
| `QUERY /numbering/counters` | Generic, read only, on the `NumberSeriesCounter` entity (`company_id` since V35) |

- **Permissions:** `numbering.series.read`, `numbering.series.manage`; `ADMINISTRATOR` has both. Another company's series is `404`.
- **Audit** (entity `numberSeries`): `CREATED` (with `documentType`), `UPDATED`, also on the old default when the flag moves, `DELETED`, and `COUNTER_SET` with `counters[scope].nextNumber` old/new. Ordinary number allocation is not audited; the document that gets the number is.
- **For the client** (2026-12-08, replacing the `numberSeries` screen of 2026-12-05): two resources (§23). `numberSeries` (`NumberSeries`, a standard table) is read by the generic routes and written by `NumberingService` through `EntityEndpoints.writes` (POST, PATCH) and a hand-written `DELETE` declared with `declareWrite`, so the generic form and list serve it. `NumberingService` is its `RecordRules`: `locked` `pattern`, `mode`, `startValue` once used, `canDelete` false once used or while the default; the writes check the same again. `documentType` is a string field with `Field.oneOf` the declared types' keys (set in `registerRoutes`: types are declared in phase 1b), labelled `numberSeries.value.documentType.<key>` in the bundle of the module that declares the type (the startup check covers it; test modules ship theirs in `test-numbering.yaml`, `test-numbering-types.yaml`). Its layout lists the counters through `numberSeriesCounter` (`NumberSeriesCounter`, `registerQuery` only, read only). The `setNext` action (`nextNumber`) is offered when the type has no parameters; with parameters, `set-next` takes its `params` (until actions get a `map` parameter). The hand-written `GET` list, `GET` one and history are gone; `GET .../counters` stays for the next number as printed.
- **"Used" holds until commit.** `PATCH` locks the series row first, and a counter's first insert reads that row (foreign key), so no series becomes used between the check and the update.

### 21.8 Code

```
platform/numbering/
├── DocumentType.java           key, description, parameters, gaplessRequired, default series
├── DocumentTypes.java          register() in the registerDocumentTypes phase, freeze()
├── NumberPattern.java          Pure: parse + validate against a DocumentType, scope, render
├── NumberRequest.java          companyId, type, params, optional series code
├── DocumentNumbers.java        next(uow, request); published in the ServiceRegistry
├── Mode.java                   GAPLESS | GAPS_ALLOWED
└── internal/                   JdbcDocumentNumbers, SeriesRepository, CounterRepository. Modules may not import it.

modules/system/numbering/       The admin API (§21.7): NumberingController, NumberingService, its own repository.
```

`ModuleHost` runs the phase `registerDocumentTypes(documentTypes)` after `registerEntities` and before `registerServices` (§4.1). Declared types: `gl.journal-entry`, `masterdata.customer`, `sales.invoice`, `sales.credit-note`.

### 21.9 Tests

- **`NumberPatternTest`** (pure):
  - parsing and rendering, padding, counter overflow past its width
  - every rejected pattern of §21.3
  - bad and too-long values
  - scope order
- **`DocumentNumbersMySqlTest`**, with test-only document types:
  - gapless: consecutive numbers, a rollback leaves no gap
  - gaps allowed: a rollback leaves a gap, and the next number continues
  - separate counters per scope, per series and per company
  - default series created on first use, including two concurrent first uses
  - disabled and unknown series refused; `gaplessRequired` refuses a `GAPS_ALLOWED` series
  - 20 threads on one counter: unique in both modes, consecutive with no gaps in `GAPLESS`
  - 20 threads on 20 terminals in `GAPLESS`, each holding its transaction open: none waits on another
- **`NumberingRoutesMySqlTest`**:
  - CRUD and validation
  - pattern frozen after use; one default per type
  - `set-next` only upward
  - permissions, company isolation, audit entries

### 21.10 Implementation order

All done 2026-11-25 (pattern, V9 and `DocumentNumbers`, admin API); first users: GL journal entries, then customers and sales documents.

### 21.11 Known gaps and limits

- **Store and terminal values are not checked** against any table; they're plain strings until stores and terminals exist.
- **No offline numbering**: a terminal that can't reach the server can't number a document.
- **A second connection while the caller holds one:** every `GAPS_ALLOWED` number, and for `GAPLESS` the first use of a counter or of a default series. It comes from the **autonomous pool** (`UnitOfWorkFactory.autonomous()`, `database.autonomousPool.maxSize`, 4), never from the caller's: with one pool, callers holding every connection and waiting for a second one all failed after `connectionTimeoutMs` (fixed 2026-11-26; `moreCallersThanPoolConnectionsDoNotDeadlock` runs twice as many callers as connections). An autonomous transaction never opens another one, so it always finishes. One case can still wait: a `GAPLESS` caller holding a counter's row lock while it needs an autonomous connection, with every autonomous connection busy creating that same counter (a caller whose snapshot predates the counter). The lock wait timeout (50 s) ends it; it needs a counter's very first uses to coincide.
- **A "used" series is one with a counter**, even if its only number was rolled back (the counter row was committed on its own).
- **Values that differ only in letter case share a counter** (`00a` and `00A`): the `scope` column uses the database's case-insensitive collation. Numbers still never repeat, since each call takes the next value.
- **A long gapless transaction blocks its counter** (only that scope) until it commits.
- **No date tokens or periodic reset**, by design (§21.1); a yearly restart is a new series.

---

## 22. General ledger

_Status: built 2026-11-25, steps 1 to 4 (migrations V10: accounts, fiscal years, periods; V11: dimensions; V12: idempotency keys; V13: journal entries; reports need no migration). How to call it: docs/API_GUIDE.md §9. Sales invoices post through it since 2026-11-29 (§28.5)._

The books of each company: a chart of accounts, fiscal years cut into monthly periods, balanced journal entries numbered without gaps, configurable dimensions on journal lines, and a trial balance. Module `modules/gl`, publishing `GeneralLedgerApi`. Other modules post through that API, in their own transaction (§9).

```
modules/gl/
├── GlModule.java, GeneralLedgerApi.java
├── Account*, Dimension*, Period*, Journal*, Report*   one Controller / Service / Repository (+ Form) per area
├── JournalPostingService.java     implements GeneralLedgerApi and reversals: the one posting path
├── Account, Dimension, DimensionValue, FiscalYear, Period, JournalEntry, JournalLine   entity DEFs
├── operations/                    ~20 operations (posting context, insert entry, dimension sets, trial balance...)
├── dto/                           the hand-written views (journal entry, periods, reports)
└── events/JournalEntryPosted.java
```

### 22.1 Decisions this design rests on

- **Everything is per company:** accounts, fiscal years, periods, dimensions, entries. A new company starts empty; seeding a chart from a template comes later.
- **Fiscal years are data, not a setting.** A fiscal year is created explicitly (`2026-04-01` to `2027-03-31`) and cut into 12 monthly periods. Each new year must start the day after the previous one ends, so a company's start month is whatever its first year used. No company setting, and a change of year-end is possible later (a short year) without migrating anything.
- **A posting date must fall in an OPEN period.** Closing a period blocks every posting into it. Reopening it needs its own permission (`gl.period.reopen`) and is audited. There is no "soft close".
- **Posted entries are immutable.** No drafts in this version: an entry is validated and posted in one call. A mistake is corrected by a **reversal**: a new entry with debits and credits swapped, dated in an open period, linked both ways to the original. An entry can be reversed once.
- **Gapless numbers** from §21: document type `gl.journal-entry`, `gaplessRequired`, default series `JE{SEQ:8}`. GL is numbering's first real user. A reversal gets its own number.
- **Base currency only.** Amounts are in the company's `base_currency_code` (V7), rounded to its minor unit (`Money`, §6). No exchange rates, no foreign-currency amounts on lines (as §19.5 already assumes).
- **Debit and credit columns, not signed amounts.** Each line has exactly one of `debit` / `credit` above zero. Reports compute balances; the account's type says which side is normal.
- **Configurable dimensions** (your choice over fixed columns): a company defines its own dimensions (`STORE`, `PROJECT`, `DEPARTMENT`...) and their values, as data. A line carries a set of (dimension, value) pairs. See §22.3.
- **One posting path.** Manual entries over HTTP and entries from other modules (`GeneralLedgerApi.post(uow, ...)` in the caller's transaction) go through the same validation and the same tables. An entry records its source (`MANUAL`, or e.g. `sales.invoice` + the document id and number).
- **Idempotency for manual posting.** `POST /gl/journal-entries` honours an `Idempotency-Key` header, so a client retrying after a timeout can't post twice (the §12 checklist item). Built as `platform/idempotency` (`Idempotency`, in the ServiceRegistry), reusable by later document POSTs:
  - The key row (company, user, scope, key, SHA-256 of the body's canonical form, result) is written **in the document's transaction** (`begin` / `complete`). Key and document commit or roll back together, so there is no "in progress" state to get stuck in. A concurrent request with the same key waits on the row's unique key, then replays the first result (after a commit) or runs (after a rollback).
  - A replay answers with the entry the first request posted, as it is now, with `Idempotent-Replayed: true`. The same key with a different body is `409 IDEMPOTENCY_KEY_REUSED`. "Different" is judged on `Idempotency.hash(JsonNode)`'s canonical form (2026-12-05): object keys sorted, no whitespace, arrays in order, numbers by value (`1.50` = `1.5` = `15e-1`; written with `BigDecimal.toString`, so a huge exponent stays short). Strings are compared as sent, so `"10.50"` and `"10.5"` still differ. A refused request (422, 409) leaves no key behind.
  - Keys are kept 7 days (`idempotency.prune`, daily 04:15).

### 22.2 Accounts

| Column | Meaning |
| --- | --- |
| `account_no` | Letters, digits, `.`, `-`, `_`, starting with a letter or digit, max 20, unique in the company, ignoring case (`1000`, `4010-01`). Sorting is by this text, so keep a fixed width if you want numeric order |
| `name`, `description` | Max 100 and 255 |
| `account_type` | `ASSET`, `LIABILITY`, `EQUITY`, `REVENUE`, `EXPENSE`. Normal balance: debit for ASSET / EXPENSE, credit for the others |
| `parent_id` | Optional heading account, for grouping in reports. Same company, must be a heading, no cycles |
| `is_heading` | A heading groups other accounts and never takes postings (the old system's `allow_posting = false`) |
| `manual_posting` | `false` for control accounts (accounts receivable, payable, inventory, tax): only the module that owns them may post, never a manual entry. Keeps sub-ledgers reconcilable (§13) |
| `is_enabled` | A disabled account takes no new postings; its history stays |

- Accounts are never deleted. Once an account has postings, its `account_type` and `is_heading` can't change (the history would change meaning). That rule arrives with the journal tables (step 3).
- A heading that has child accounts stays a heading (`HAS_CHILDREN`). Moving an account under itself or one of its own sub-accounts is refused (`CYCLE`).
- Reads go through the generic entity routes (§5: query, filters, history; entity `glAccount`). Writes are hand-written (`AccountService`) because the entity framework has no hook for these rules. They answer with the row as the generic `GET` shows it (`EntityEndpoints.read`) and audit with the same entity name and field names, so the generic history shows them.
- Parents and ancestors are read with shared locks while an account is created or moved, so a parent can't stop being a heading, and two concurrent moves can't build a cycle.

### 22.3 Dimensions

**What they are.** Extra tags on a journal line, beyond its account, so the same account can be reported by store, by project, by department... A company defines its dimensions (`STORE`: "Store", `PROJECT`: "Project") and each dimension's values (`STORE` = `012` "Downtown", `PROJECT` = `P-2026-014` "Smith renovation"). Values are data: when a stores table exists, it can keep the `STORE` values in step.

**How a line carries them: dimension sets.** Rather than one row per (line, dimension), a line points to a **dimension set**: an immutable, shared combination such as `{STORE=012, PROJECT=P-2026-014}`. The same combination is stored once and reused by every line that has it.
- Posting looks the set up by a hash of its sorted pairs and creates it on first use (in a short transaction of its own, like numbering's counters, §21.5).
- A line without dimensions has no set (`NULL`).
- Reports by dimension join lines to their set's entries; reports by account ignore sets entirely, so dimensions cost nothing when unused.
- Why not columns: dimensions are data you define, so the table can't have a column per dimension. Why not one row per line and dimension: every line would need several extra rows, and grouping lines by a combination would mean comparing rows.

**Rules per account** (optional): an account can require a dimension (`REQUIRED`: e.g. every expense line needs a `PROJECT`) or forbid one (`NOT_ALLOWED`: e.g. no `STORE` on bank accounts). Checked at posting.
- Replaced as a whole: `PUT /gl/accounts/{id}/dimension-rules {version, rules: {CODE: rule}}`. They are part of the account: they need `gl.account.manage`, take the account's `version`, bump it, and are audited on the account (`dimensionRules`, old and new as `{code: rule}` maps).

**Changing them later:** a dimension or value can be renamed or disabled, never deleted. A disabled value takes no new postings; its history stays. Codes are fixed from creation (`immutable`).

**As built (step 2):**
- Dimensions (`glDimension`) and values (`glDimensionValue`) are plain generic entities (§5.3): `QUERY`, `GET`, history, `POST`, `PATCH`, no `DELETE`. Dimension codes: `[A-Z][A-Z0-9_]`, max 20, unique in the company. Value codes: letters, digits, `.`, `-`, `_`, max 50, unique within their dimension. That last one is the database's unique key (the generic `unique()` is per company), so a duplicate is `409 DUPLICATE_VALUE` rather than a field error.
- Codes match ignoring case, like the unique keys: `store` finds `STORE`.
- `DimensionService.resolveSet(companyId, {dimension code: value code}, fieldPrefix)` is what posting will call. It checks every pair (`UNKNOWN_DIMENSION`, `DIMENSION_DISABLED`, `UNKNOWN_VALUE`, `VALUE_DISABLED`, `DUPLICATE_DIMENSION`, reported as `fieldPrefix.CODE`), then finds or creates the set. Creation: `INSERT IGNORE` on (company, hash) and the entries, in a short transaction of its own; a concurrent first use waits on the key and reads the same set. It has no HTTP route.

### 22.4 Fiscal years and periods

- `POST /gl/fiscal-years {startDate}` creates the year and its 12 periods (`2026-04` ... `2027-03`, each a calendar month). The first year of a company may start on the 1st of any month; later years must follow on without a gap or overlap (`NOT_CONTIGUOUS`). The company row is locked while a year is created, so two first years can't both start.
- A year is named by its calendar year (`2026`) when it starts in January, otherwise by both (`2026-2027`). Periods are named by the month they cover (`2026-04`).
- Fiscal years can't be deleted or changed yet.
- A period is `OPEN` or `CLOSED`. New periods are `OPEN`.
- **Closing** needs `gl.period.manage`. **Reopening** needs `gl.period.reopen`. Both are audited.
- **Posting vs closing, concurrently:** posting reads its period with a shared lock (`FOR SHARE`) in its transaction; closing takes an exclusive lock. So a close waits for entries being posted, and a posting never lands in a period that closed under it.
- **No year-end closing entries in this version.** Income-statement accounts are not zeroed into retained earnings; a balance sheet (later) will compute that.

### 22.5 Journal entries

An entry: company, `entry_no`, `posting_date` (and so its period), `description`, source (`source_type`, `source_id`, `source_no`), `reversal_of_id` / `reversed_by_id`, `created_at` / `created_by` (served as `postedAt` / `postedBy`: an entry is created posted). Its lines: `line_no`, account, `debit`, `credit`, `description`, dimension set.

**Checked at posting** (every problem reported at once, as a `422` or `ValidationFailedException`):
- at least two lines; each line exactly one of debit / credit above zero, rounded to the currency's minor unit
- total debit = total credit
- every account: this company's, enabled, not a heading; `manual_posting` for a manual entry
- every dimension value: this company's, enabled; the account's dimension rules met
- the posting date in an `OPEN` period of this company (`409 PERIOD_CLOSED` / `PERIOD_NOT_FOUND`)
- at most 1,000 lines per entry (a limit to revisit)

**Posting**, in one transaction: lock the period (`FOR SHARE`), validate, take the number (gapless), insert the entry and lines, audit, publish `JournalEntryPosted` (sync, for future listeners). The dimension sets are created just before, in their own short transactions.

**Reversal:** `POST /gl/journal-entries/{id}/reverse {postingDate, description}` posts the mirror entry (same accounts and dimensions, debit and credit swapped) and links both. Refused if the entry is already reversed (`ALREADY_REVERSED`) or is itself a reversal (`CANNOT_REVERSE_A_REVERSAL`). The original may sit in a closed period; the reversal's date must be in an open one.

**As built (step 3):**
- `JournalPostingService` implements `GeneralLedgerApi` and reversals; `JournalService` is the HTTP side (form, idempotency, views). Manual entries are source `MANUAL`; module entries carry their document type, id and number.
- Validation codes: `REQUIRED`, `TOO_FEW_LINES`, `TOO_MANY_LINES`, `BOTH_SIDES`, `NO_AMOUNT`, `NEGATIVE`, `OUT_OF_RANGE`, `NOT_ROUNDED`, `UNBALANCED` (only when every line's amounts are valid), `UNKNOWN_ACCOUNT`, `ACCOUNT_DISABLED`, `HEADING_ACCOUNT`, `CONTROL_ACCOUNT` (manual entries only), `DIMENSION_REQUIRED`, `DIMENSION_NOT_ALLOWED`, and the dimension codes of §22.3, as `lines[i].field`. A body that doesn't parse (unknown field, non-numeric amount) is refused before these checks.
- Refused postings take no number: the number is taken last, in the posting transaction (gapless).
- A reversal keeps the original's source (type, id, number) and its dimension sets as they are; accounts and values disabled since are accepted, since it corrects what was posted.
- The account rule of §22.2 is live: an account with postings keeps its type and stays a posting account (`HAS_POSTINGS`).
- Audit (entity `glJournalEntry`): `POSTED` (number, date, source type, total, `reversalOfId`) and `REVERSED` on the original (`reversedBy`).
- `JournalEntryPosted` (in `gl.events`) is published synchronously in the posting transaction, for the reversal too.

### 22.6 Reports

- **Trial balance** for a date range: per account, opening balance (everything before the start date), debits and credits in the range, closing balance. Headings show the sum of their children. Optional filter on one dimension value.
- **Account ledger**: the lines of one account in a date range, with a running balance and each line's dimensions.
- Computed from the lines (`SUM ... GROUP BY`), with an index on (company, account, posting date). Fine for years of entries at this size. Stored period balances only if this ever shows up in profiles.

**As built (step 4):** `GET /gl/reports/trial-balance` and `GET /gl/reports/account-ledger` (`ReportService`, permission `gl.report.read`).
- **Amounts are signed, debit-positive**: a credit balance is negative, closing = opening + debits - credits. A trial balance's totals (posting accounts only, never the headings' sums) show whether the books balance: opening and closing `0.00`, debits = credits.
- **Openings are cumulative from the first entry** for every account, revenue and expense included: with no year-end close (§22.11), they don't restart at the fiscal year.
- Trial balance rows follow the chart: account-number order, each heading before its accounts, with `level`. A heading shows the sum of everything under it. Accounts with no opening and no movement are left out (and headings with nothing left under them), unless `includeZero=true`. Disabled accounts are included: they may hold balances.
- Both reports take an optional filter on one dimension value (`dimension=STORE&value=012`), enabled or not: only lines whose set holds it count, openings included.
- The account ledger lists a posting account's lines in date, entry and line order, with the line's description (or else the entry's), dimensions and a running balance. More than 5,000 lines in the range is refused (`TOO_MANY_LINES`): narrow the dates. A heading is refused (`HEADING_ACCOUNT`): use the trial balance.
- Each report reads in one read-only transaction: one consistent snapshot.

### 22.7 Using it from another module

```java
// A module, in the transaction that posts its document (sales names accounts by id, from its setup)
JournalEntryRef je = generalLedger.post(uow, rc, JournalEntryRequest.of(invoiceDate, "Invoice " + invoiceNo)
    .source("sales.invoice", invoiceId, invoiceNo)
    .line(LineRequest.debit("1200", total).dimension("STORE", storeNo))   // accounts receivable (control)
    .line(LineRequest.credit("4000", subtotal).dimension("STORE", storeNo))
    .line(LineRequest.credit("2310", gst))
    .line(LineRequest.credit("2320", qst)));
```

- Accounts and dimension values by **code**, as people know them; the API resolves them. A module whose setup stores accounts may name them **by id** instead (`LineRequest.debit(long accountId, amount)`, since 2026-11-29, §28.6): a renumbered account stays the same account. The same checks apply, reported on `lines[i].accountId`, and an id that isn't an account of the company is `UNKNOWN_ACCOUNT_ID`. A line names its account one way only. `generalLedger.account(uow, companyId, id)` describes an account (`AccountInfo`: number, name, type code, heading, manual posting, enabled) for a module checking its own setup.
- Lines from other modules may post to control accounts (`manual_posting = false`); manual entries may not.
- In the caller's UnitOfWork: the invoice and its journal entry commit together or not at all.
- `rc` gives the company and who posted (`posted_by`, audit). Amounts are `BigDecimal`s in the company's base currency, rounded to its minor unit. No permission is checked: the calling module checked its own.
- `generalLedger.reverse(uow, rc, entryId, postingDate, description)` (since 7b1, §33.15) posts the mirror of a posted entry on that date and links them, as the GL's own reversal; the same period checks apply, and an entry already reversed is `409 ALREADY_REVERSED`. A module reversing its document's entry checks its own state first.

### 22.8 Tables (V10 to V13)

| Table | Holds |
| --- | --- |
| `gl_accounts` | §22.2; unique (company, `account_no`) |
| `gl_fiscal_years` | company, `start_date`, `end_date` |
| `gl_periods` | fiscal year, `period_no` 1-12, `start_date`, `end_date`, `status`, closed/reopened at/by; unique (company, `start_date`) |
| `gl_dimensions`, `gl_dimension_values` | §22.3; codes unique per company / per dimension |
| `gl_dimension_sets`, `gl_dimension_set_entries` | a set (company, SHA-256 of its sorted pairs, unique) and its (dimension, value) pairs |
| `gl_account_dimension_rules` | account, dimension, `rule_type` `REQUIRED` / `NOT_ALLOWED` |
| `gl_journal_entries` | §22.5; unique (company, `entry_no`) |
| `gl_journal_lines` | §22.5, plus `company_id` and `posting_date` copied from the entry for the report index |
| `idempotency_keys` (V12) | `platform/idempotency`: company, user, scope, key, request hash, result (the entry id), created at |

Amounts are `DECIMAL(19,4)` (V1 convention), always rounded to the currency's minor unit when written.

### 22.9 Admin API and permissions

| Routes | Permission |
| --- | --- |
| Accounts: generic `QUERY` / `GET` / history; hand-written `POST`, `PATCH` | `gl.account.read`, `gl.account.manage` |
| Dimensions and values (generic routes) | `gl.dimension.read`, `gl.dimension.create`, `gl.dimension.update` |
| Account dimension rules | `gl.account.read`, `gl.account.manage` |
| Fiscal years and periods: list, create a year, close a period | `gl.period.read`, `gl.period.manage` |
| Reopen a period | `gl.period.reopen` |
| Journal entries: list, get (with lines) | `gl.journal.read` |
| Post a manual entry (`Idempotency-Key`) | `gl.journal.post` |
| Reverse an entry | `gl.journal.reverse` |
| Trial balance, account ledger | `gl.report.read` |

All per company (the request's), `ADMINISTRATOR` has them all, writes audited (§20).

### 22.10 Implementation order

1. **Accounts, fiscal years, periods** (V10): tables, account and period APIs, close / reopen, tests. Done 2026-11-25.
2. **Dimensions** (V11): dimensions, values, sets, account rules, their APIs, tests. Done 2026-11-25.
3. **Posting** (V12, V13): `GeneralLedgerApi`, the posting service and its checks, numbering type `gl.journal-entry`, manual `POST` with `platform/idempotency`, reversal, `JournalEntryPosted`, tests (balance, periods, rollback leaves no number used, concurrent retries post once). Done 2026-11-25.
4. **Reports:** trial balance, account ledger, tests. Done 2026-11-25.
5. Then sales invoices posted through it (§28, 2026-11-29).

### 22.11 Known gaps and limits

- **No drafts or recurring entries**: an entry is posted when it is created.
- **No year-end close** into retained earnings, no balance sheet or income statement yet. Until then, a trial balance's revenue and expense openings include every earlier year.
- **The account ledger has no paging**: at most 5,000 lines per request.
- **Base currency only.**
- **Dimension values aren't linked to master data** (stores, projects) until those tables exist.
- **Reports compute from the lines** every time.
- **Posting may need a second connection**: dimension sets (resolved, and created on first use) and the entry's number counter (on first use) use short transactions of their own on the autonomous pool, like §21.11.
- **No test yet of a close racing a posting**: the locks are designed for it (§22.4), but only sequential close-then-post is tested.
- **No fiscal-year history route**: creating a year is audited (entity `glFiscalYear`), but only periods have a `/history` route.
- **Fiscal years can't be deleted**, even before any posting. A wrong first year is fixed with SQL for now.

---

## 23. Server-driven UI

_Status: steps 1 to 9 built 2026-11-25/26 (catalog, `GET /meta`, UI hints, translation, list and record reads, layouts, documents, GL pilot; migration V14); screens, custom tabs and secret parameters 2026-11-28 (§23.12); the client's asks since 2026-12-03 (§23.15, open ones in Status). How to call it: docs/API_GUIDE.md §11._

The desktop client (Electron + React, its own repository `stempy-erp-desktop`) should be almost entirely generic: one list page, one record modal, one record page and one action dialog serve every resource. The server already describes its entities (`EntityDefinition`, §5) and their routes (`EntityEndpoints`). This section makes it publish everything a screen needs, **per caller, per company and in the caller's language**, so the client only renders what it is told. Hand-written React is kept for screens the layouts below can't express.

### 23.1 Decisions this design rests on

- **The server decides, the client renders.** The server resolves permissions, record state (posted, locked), defaults, calculations (line amounts, taxes, totals) and every user-facing text. The client never re-implements a business rule or a permission check. It hides what the metadata leaves out and disables what it marks read-only. The server still enforces everything on every request, so the metadata is a convenience, never a security boundary.
- **Derived by default, declared when the default is wrong.** An entity registered with `EntityEndpoints` and no UI declarations still gets a working menu entry, list, filters and record modal. Hints (§23.4), layouts (§23.7) and actions (§23.9) are added only where the derived screen isn't good enough.
- **Stable codes everywhere, translated at the edge.** Resource keys, field names, enum constants, error codes and action names never change with the language. Labels and messages are resolved from them, per request.
- **Translation is server-side** (French and English to start). One set of bundles serves the menus, field labels, enum values, error messages, audit histories, report headers and printed documents (§29), so they always agree.
- **Documents are written whole.** A header with its lines and payments is one `POST` / `PATCH` body and one transaction with one `version`. The client never saves lines one by one. Errors point at `lines[2].quantity`, the convention §22.5 already uses.
- **One metadata call, cached.** `GET /meta` returns everything, with an `ETag`. The client fetches it at login, on a company switch and when the server says it changed. There is no per-screen metadata call.

### 23.2 What the client is (for reference)

Out of scope for this repository, but the contract is designed for it:
- Electron + Vite + React + TypeScript; Mantine (forms, modals, comboboxes, dates), mantine-react-table (TanStack Table, server-side sort / filter / paging), TanStack Query (cache, invalidation), TanStack Router, react-hook-form.
- Generic screens: **shell** (menu from `/meta`, company switcher, login), **list** (`QUERY`), **record** (modal or page, from the layout), **action dialog** (from an action's parameters), **report** (§23.11).
- An **override registry** keyed by resource key (`list`, `record`, per-field renderers) for screens the layouts can't express. The aim is that it stays nearly empty.
- Numbers and dates are formatted on the client with `Intl`, using the locale, `scale`, `format` and currency the metadata gives. Texts are never translated on the client.
- Global behaviour: a `401` goes back to login. A company switch refetches `/meta` and clears the query cache. An `apiVersion` the client doesn't support asks the user to update the app.

### 23.3 Resource catalog

`platform/web/ResourceCatalog`, a platform service in the ServiceRegistry, lists every resource the UI can show:

| Item | Meaning |
| --- | --- |
| `key` | The entity's name: `product`, `glAccount`. Unique (the `EntityRegistry` guarantees it), and already what audit histories use. Not the permission prefix: dimensions and their values share `gl.dimension` |
| `module` | The `ERPModule.name()` that registered it, for grouping in the menu |
| `path` | The routes' base path: `/masterdata/products` |
| `entity` | Its `EntityDefinition` |
| `permissions` | The permission each action it serves (`READ`, `CREATE`, `UPDATE`, `DELETE`) needs; `READ` also serves the history |
| `ui` | `generic` (default) or `custom` (the client uses an override) |

- `EntityEndpoints.register(...)` records its resource itself, so the generic entities need nothing new.
- A hand-written write that keeps the entity's body shape on the same path (`AccountController` + `AccountForm`: same `PATH`, same field names) declares it with its own permission: `entities.declareWrite(Account.DEF, CREATE, "gl.account.manage")`. `entities.writes(routes, PATH, Account.DEF, "gl.account.manage", create, update)` does that for POST and PATCH and registers both routes, answering with the row as GET shows it (accounts, users, roles). The generic form then works, and the hand-written rules come back as field errors like any other `422`.
- A resource without generic reads (journal entries) is declared in full with `catalog.declare(...)`, naming its routes. That resource's list uses its own `GET` with query parameters, described like a report's (§23.11), until it moves to `QUERY`.
- `ModuleHost` tells the catalog which module is registering, so modules don't repeat their name.

### 23.4 UI hints on entities and fields

All optional, all with a default:

| Hint | Default | Used for |
| --- | --- | --- |
| `DEF.titleField(f)`, `subtitleField(f)` | first `unique()` string field, else `id`; no subtitle | Pickers, reference cells, modal titles, breadcrumbs |
| `DEF.listColumns(...)` | readable fields except the housekeeping ones (`EntityDefinition.isHousekeeping`: id, version, audit and soft-delete columns) | Columns shown by default |
| `DEF.defaultSort(...)` | `id` descending | First load of a list |
| `Field.references(() -> T.DEF)` | the target of a `manyToOne` whose foreign key is the field's column | Reference pickers, `_refs` (§23.10) |
| `Field.scale(n)` | 2 for decimals, display only | Input step and display; when declared, also a rule (`TOO_MANY_DECIMALS`); at most the kind's scale |
| `Field.money()`, `money(currencyField)`, `money(parent, currencyField)`, `rounded()`, `percent()`, `multiline()` | from the type | Editors and display; `rounded()` is also a rule (§5.4) |

- Enum values come from the enum class itself (`FieldType.javaType().getEnumConstants()`); nothing is declared.
- Values known only at startup (the declared document types) are a string field with `Field.oneOf(values)` (2026-12-08), set before the routes are registered: `/meta` shows it as `enum` with labelled `values` (`<resource>.value.<field>.<value>`, `LabelKeys.fieldValue`, part of the startup check), a write of another value is `INVALID_VALUE`, and a row holding a value no longer declared reads as it is. First use: `numberSeries.documentType` (§21.7).
- **JSON values** (2026-12-08): `DEF.json(name, column, ...)` declares a `FieldType.JSON` field, a JSON object in a JSON (or text) column, read as a `JsonNode` so the API shows it nested. `/meta` type `json`; written from a JSON object only (anything else is `INVALID_VALUE`); filterable with `isNull` only, never sortable; stored text that no longer parses reads as a string. What the object may hold is the module's rule (`validateWrite` or its own write). An action parameter can be one too (`ActionParam.json`). First use: a schedule's `parameters` (§17.5).
- **Scope** (§35.3): an entity is COMPANY-scoped (every generic read and write binds the request's company) or SYSTEM-scoped (`systemScope()`, bound to the SYSTEM company whatever the request's: `User`). The 2026-12-08 `onlyWhereNull` / `globalTable()` pair is gone; the install-wide schedules are the SYSTEM company's rows of `schedule` (§17.5).
- A reference is only shown as a picker if the caller can read the target resource; otherwise it is a read-only id.
- **Disabled rows** (§35.5): an entity declares its flag with `DEF.enabled(...)` (`isEnabled` on `is_enabled`, true on create). Lists show disabled rows; `/meta` gives each resource's `enabledField`, so pickers offer enabled rows only, and adds `isEnabled = true` to every lookup's `where`; `_refs` marks a disabled target `"disabled": true`; the generic writes refuse a reference newly pointing at one (`422 DISABLED`) and keep one the row already held. Hand-written writes use the same rule through `platform/write/References`; a module may refuse more under its own code (`ACCOUNT_DISABLED` at posting).

**As built (step 3):**
- Types in `platform/entity`: `Format` (`MONEY`, `PERCENT`, `MULTILINE`), `SortKey` (`asc(f)`, `desc(f)`). Entities declare their hints in a `static { ... }` block after their fields, since a hint names fields declared after it (`UNIT_AMOUNT.scale(4).money(CURRENCY_ID)`).
- Mistakes fail at startup: a hint naming another entity's field or an internal one, a sort key that is `notSortable()`, a format or scale on the wrong type (`scale`, `money`, `percent` need decimals; `multiline` a string; `references` an integer), a currency field of another entity, a `references(...)` target that isn't registered.
- **A decimal never has more decimals than its column**: a value with more is refused (`TOO_MANY_DECIMALS`, trailing zeros don't count) instead of being rounded by the database. The limit is the declared `scale(n)`, else the kind's (§35.6: `products.unit_amount` is a `unitPrice`, `DECIMAL(19, 4)`, so 4). A declared scale may be smaller than the kind's, never larger (checked at startup): a discount percent is a `DECIMAL(9, 6)` column with `scale(2)`. Without a declaration, clients show 2 decimals. A `percent` field gets the `PERCENT` format without saying so.
- `GET /meta` adds per resource `title`, `subtitle` (or `null`), `listColumns`, `defaultSort` (`[{field, dir}]`), and per field `scale` (decimals), `format`, `currencyField` (a path, §5.4), `rounded`. A hint naming a field the caller can't read is dropped: the title falls back to the id, an empty order to id descending, empty declared columns to the defaults.
- The client opens every record in a modal (`presentation` was removed 2026-12-03, §23.15 A5).
- Declared so far: products (title `productNo`, subtitle `name`, five columns, by number, `unitAmount` money in the row's `currencyId` with 4 decimals), product categories, GL accounts (by number, `description` multiline), dimensions, dimension values (title `code`, since it is unique per dimension only), currencies and units of measure (by code).

### 23.5 Translation

**The request's language**, `RequestContext.language()` (a `platform/i18n/Language`: `FR`, `EN`), is:
- **for a signed-in request:** the user's own `users.language`, else the company's `companies.default_language` (never null), else `fr`. Resolved by `CompanyAccess.language(user, company)` and cached with the permissions (`CachedCompanyAccess`, same TTL, cleared by `invalidateUser`).
- **before sign-in** (login, a 401, a company that can't be chosen): the first supported language of `Accept-Language` (`fr-CA` counts as `fr`), else `fr`.

`Accept-Language` doesn't override a signed-in user's choice: Electron (Chromium) always sends the operating system's, which would beat the language the user picked. To change their language, the client calls `PATCH /auth/me`.

Migration V14 adds both columns (`CHAR(2)`, checked to `fr` / `en`; nullable on users, `NOT NULL DEFAULT 'fr'` on companies). `/auth/login` returns the effective language for the default company and `user.language` (the user's own choice, or null). `/auth/me` returns the request's language. `PATCH /auth/me {"language": "en" | "fr" | null}` sets or clears the user's choice; it is audited (`user`, `UPDATED`, field `language`).

**Bundles.** One YAML file per module, named after `ERPModule.name()`, in the module's resources: `i18n/<module>.yaml`, UTF-8, **every language side by side** under each key (one place to write both, and a missing translation shows right under its key). The platform has its own, `i18n/platform.yaml`, for shared texts (the standard fields, audit actions, HTTP titles, the platform's error codes). Keys come from `platform/i18n/LabelKeys`:

```yaml
# menu group: module.<module name>
module.masterdata.items:
  en: Items
  fr: Articles
# resource: plural, then singular
product:
  en: Products
  fr: Produits
product.one:
  en: Product
  fr: Produit
# a resource's own field label; else the shared field.<name> (platform.yaml)
product.field.productNo:
  en: Product no.
  fr: No de produit
# enum value: enum.<Enum simple name>.<CONSTANT>, wherever the enum is used
enum.AccountType.ASSET:
  en: Asset
  fr: Actif
# audit action, for histories
audit.action.POSTED:
  en: Posted
  fr: Comptabilisation
# an error: French only (English is the code's own message), {param} filled from the error's params
error.PERIOD_CLOSED:
  fr: "La période {period} est fermée : inscrivez dans une période ouverte ou faites-la rouvrir"
# later: layout section (§23.7), action and its confirmation (§23.9), report (§23.11)
glJournalEntry.action.reverse.confirm:
  en: "Reverse entry {entryNo}?"
  fr: "Contrepasser l'écriture {entryNo} ?"
```

Quote a text in `"..."` when it starts with `{` or contains `: ` (YAML would read it otherwise). Loading fails at startup on a key defined twice (in one file or two), a language other than `en` / `fr`, or an empty text.

**Parameters.** Any text may name values: `{name}` is replaced by the value named `name`, written for the language (`Language.locale()`: `fr-CA`, `en-CA`) by its type:

| Value | French | English |
| --- | --- | --- |
| `BigDecimal` (quantities, rates), its own decimals | `1 234,50` | `1,234.50` |
| `Money` (prices, amounts), with its currency | `1 234,50 $` | `$1,234.50` |
| `LocalDate` | `26 novembre 2026` | `November 26, 2026` |
| an enum constant | its label (`enum.Type.CONSTANT`) | idem |
| anything else (product numbers, codes, ids, counts) | as is | as is |

French separators are no-break spaces, so an amount never wraps. A text whose parameter isn't given isn't used (the English message, or the next fallback, is), so a half-filled sentence never reaches a user. `Messages.text(language, key, params)` fills any text (action confirmations, report titles later); errors go through `ErrorLocalizer`.

- `platform/i18n/Messages` loads `platform.yaml` and every module's file at startup (`ModuleHost`, in the ServiceRegistry). One merged view per language; **a key defined twice fails at startup**, so a module can't change another's text. A lookup falls back to English, then to a humanized API name (`unitAmount` is "Unit amount"). The fallback is a safety net only: the completeness test catches missing keys.
- **Errors.** `FieldError` carries `params` (`{"max": 50}`, also sent to the client as data, left out when empty), filled by `Validation`'s checks (`TOO_LONG`, `INVALID_LENGTH`, `TOO_SMALL`, `TOO_LARGE`, `TOO_MANY_DECIMALS`) or given with `v.add(field, code, message, Validation.params("accountNo", no, "date", date))` (null values left out); an `ErpException` names its own with `.param("period", name)`.
- **One set of parameter names per code**, given by every place that throws it: a French template can only use what every site provides. `UNKNOWN_ACCOUNT`, `ACCOUNT_DISABLED`, `HEADING_ACCOUNT`, `CONTROL_ACCOUNT`: `{accountNo}`; GL's dimension codes: `{dimension}` (and `{value}`, `{accountNo}`); `NOT_ROUNDED`: `{decimals}`, `{currency}`; `TOO_MANY_LINES`: `{max}`; `PERIOD_CLOSED`: `{period}`; `PERIOD_NOT_FOUND`, `NOT_CONTIGUOUS`: `{date}`; tax, numbering, scheduling and users codes: the codes and dates their messages name. When adding a site for an existing code, give the same params. `ExceptionMapper` translates the finished body (`ErrorLocalizer`): the `title` from `status.NNN`, the `detail` and each field error's `message` from `error.CODE`, with `{param}` placeholders. **English keeps the code's own messages** (more precise, often with values in them), so `error.*` and `status.*` keys have only a `fr` text. A code without a translation, or a template whose param is missing, keeps the English text. `code`, `field` and `params` never change.
- Error translations live with the code that throws them: shared codes (validation, query, auth, generic) in the platform bundle, a module's own codes (GL's `UNBALANCED`, numbering's `GAPLESS_REQUIRED`...) in its bundle.
- **History labels:** the generic history (`GET {path}/{id}/history`) adds `actionLabel` and `labels` (field name to label) to each item. `changes` is unchanged.
- **Completeness test** (`UiLabelsTest`, over `AllModules`): for every entity a module registers (a resource or not yet), its singular and plural labels, every non-internal field and every enum value have an English and a French text; every module with entities has its menu label; both languages have the same label keys; no `error.*` / `status.*` has an `en` text. A missing translation fails the build.

**As built (step 4):** as above. Not translated yet (they arrive with the screens that show them): permission descriptions (`PermissionRegistry`), document type and job type descriptions (their names are, through the number series and scheduler screens, §21.7, §17.5), report headers (§23.11, step 9). Codes whose English message names values pass them as params, and their French templates use them (2026-11-26). A few stay generic where the value isn't useful to a person (`NOT_FOUND`: "Enregistrement introuvable" rather than "product 5 not found"; `COMPANY_ACCESS_DENIED` without the company id).

### 23.6 `GET /meta`

Authenticated, no extra permission. It answers for the caller, the request's company and the locale. The ETag is a hash of the body, so a client sending `If-None-Match` gets `304` until the caller's permissions, the company, the locale or the deployment change.

```json
{
  "apiVersion": 1,
  "language": "fr",
  "menu": [
    { "module": "masterdata.items", "label": "Articles", "resources": ["product", "productCategory"] }
  ],
  "resources": [{
    "key": "product", "module": "masterdata.items", "path": "/masterdata/products", "ui": "generic",
    "label": "Produits", "labelOne": "Produit",
    "can": { "read": true, "create": true, "update": false, "delete": false, "history": true },
    "idField": "id", "versionField": "version", "title": "productNo", "subtitle": "name",
    "listColumns": ["productNo", "name", "unitAmount", "isEnabled"],
    "defaultSort": [{ "field": "productNo", "dir": "asc" }],
    "fields": [
      { "name": "productNo", "label": "No de produit", "type": "string", "required": true, "unique": true,
        "maxLength": 50, "filterable": true, "sortable": true,
        "operators": ["equals", "notEquals", "in", "isNull", "contains", "startsWith", "like"],
        "writable": { "create": true, "update": true } },
      { "name": "productCategoryId", "label": "Catégorie", "type": "reference", "ref": "productCategory",
        "required": true, "filterable": true, "writable": { "create": true, "update": true } },
      { "name": "unitAmount", "label": "Prix unitaire", "type": "decimal", "scale": 2,
        "format": "money", "currencyField": "currencyId", "min": "0" }
    ],
    "layout": { "see": "23.7" },
    "actions": [ { "see": "23.9" } ]
  }],
  "reports": [ { "see": "23.11" } ]
}
```

- A resource the caller can't read is left out, and so is its menu entry. A field the caller can't read (its `readPermission`, or `internal`) is left out.
- `writable.create` is `isCreatable()` and `FieldAccess.canWrite`; `writable.update` is `isUpdatable()` and `canWrite`. The id, version and audit fields are read-only.
- Field types on the wire: `string`, `integer`, `decimal`, `boolean`, `date`, `timestamp`, `enum` (with `values: [{value, label}]`), `reference` (with `ref`).
- Since step 4: `language` at the top, `label` on menu groups, `label` / `labelOne` on resources, `label` on fields and enum values, all in the request's language. The ETag differs per language.
- Built by `MetaRoutes` from the catalog, the layouts, the actions, the reports and `Messages`. The per-caller part (the permission filtering) is cheap, but the result is still cached per (permission set, company, locale), since many users share a role.

**As built (step 2):**
- `platform/web/ResourceCatalog` (in the ServiceRegistry) and `platform/web/MetaRoutes`. `ModuleHost.startWebServer` names each module before its `registerRoutes`, freezes the catalog after the last one, then registers `GET /meta`. A resource registered outside a module, an entity registered twice, a write declared for an entity without reads, or a registration after the freeze fails at startup.
- The body has `apiVersion`, `menu` and `resources` (`key`, `module`, `path`, `can`, `idField`, `versionField`, `fields`; the hints of §23.4 since step 3). Labels, layouts, actions and reports arrive with their steps; a client must ignore keys it doesn't know. Every object keeps a fixed key order, so equal answers hash to equal ETags across restarts.
- Each field: `name`, `type` (`ref`, `values`), `required`, `unique`, `maxLength` / `min` / `max` when set, `filterable`, `sortable`, `operators` (filterable fields), `writable {create, update}`. A field's `pattern()` is not sent: Java and JavaScript regular expressions differ, and the server reports a mismatch as a field error anyway.
- Self-references work (`glAccount.parentId` is a reference to `glAccount`). Users are not a resource yet, so `createdBy` / `updatedBy` stay integers.
- Not cached yet: the body is rebuilt per request (in memory, no database access) and hashed for the `ETag`. Add the cache when profiles show it.

### 23.7 Record layouts

How a record is laid out: sections of header fields, then tables of child rows, then read-only totals, then tabs. Declared next to the module's routes:

```java
layouts.define(SalesOrder.DEF)
    .section("general", 2, NUMBER, CUSTOMER_ID, ORDER_DATE, STATUS)        // 2 columns
    .section("delivery", 2, SHIP_TO, DELIVERY_DATE)
    .collection("lines", SalesOrderLine.DEF, c -> c
        .columns(PRODUCT_ID, DESCRIPTION, QUANTITY, UNIT_PRICE, LINE_AMOUNT)
        .footerSum(LINE_AMOUNT))
    .collection("payments", Payment.DEF, c -> c
        .columns(PAYMENT_DATE, METHOD, AMOUNT)
        .footerSum(AMOUNT))
    .summary(SUBTOTAL, TAX_TOTAL, TOTAL);                                   // read-only, server-computed
                                                                            // tabs: custom ones, then HISTORY
```

- A **collection** is a child entity reached through a `oneToMany` relation, and its name is the key its rows have in the document body (§23.8). Its columns carry the same field metadata as header fields (types, labels, `writable`, references), so a grid cell uses the same editor as a form input.
- A collection is editable when its document is written whole (§23.8) and the caller may update. Rows can be added and removed unless the collection says `.fixedRows()`.
- **Derived layout** for a resource with none declared: one section with every readable field in declaration order, then one read-only table per `oneToMany` relation whose target the caller can read, then the history tab when allowed.
- Labels: `<resource>.section.<name>`, `<resource>.collection.<name>`.
- Layouts are checked when built: every field must belong to its entity, and a collection must go through one of the entity's own one-to-many relations.

**As built (step 7):**
- `platform/web/RecordLayout` (`of(DEF).section(name, columns, fields...)`, `.collection(oneToManyRelation, c -> c.columns(...).footerSum(...).editable().fixedRows())`, `.summary(...)`, `.customTab(name, texts...)`; the HISTORY tab comes last unless `.withoutHistory()`), registered with `EntityEndpoints.layout(entity, layout)` (no separate registry). Declaring it in the module's route registration keeps `platform/web` out of the entity classes.
- In `/meta`, `resource.layout`: `derived`, `sections` (`name`, `label`, `columns`, `fields` by name; a section left empty by permissions is dropped), `collections` (`name`, `label`, `entity`, `source`, `editable`, `fixedRows`, `columns` described like fields with the child entity's labels, `footerSums`), `summary`, `tabs` (`name`, `label`; history only with `audit.history.read`). A collection whose child is a resource the caller can't read is left out.
- **Where a collection's rows come from**: a child that is itself a resource has `source: {resource, field}`; the client lists it with `QUERY {that path}` where `field` equals the record's id (products of a category, sub-accounts, a dimension's values). A child that isn't a resource has `source: null`: its rows come in the record itself, which arrives with documents (step 8).
- Derived layout (`MetaRoutes.derivedLayout`): `general` (the entity's own fields in declaration order), `record` (the created / updated at and by columns), one read-only table per one-to-many relation (the target's list columns), the history tab.
- Labels: `<resource>.section.<name>` else the shared `section.general` / `section.record`; `<resource>.collection.<name>` else the child's plural; `tab.history`. Declared layouts' labels are part of the startup check (`ResourceCatalog.missingLabels`).
- **Field lookups** (2026-12-08): `EntityEndpoints.lookup(entity, field, target, targetField, where)`: a string field (a resource's, or a line entity's for a collection's columns) that names a record of `target` by `targetField`, with fixed-value conditions; kept by `ResourceCatalog.lookupOf` and sent in `/meta` as the field's `"lookup"`, the shape of an action parameter's (the same `ActionParam`, its checks and its rendering), only to callers who can read the target and its field. Display only: the module still checks the value. First use: the sales invoice's `discountReasonCode` and the lines' `discountReasonCode` / `priceOverrideReasonCode`, on the enabled `reasonCode`s of their kind. A condition on another field of the same record (an action parameter's `lookupWhere(path, param)`) isn't offered for fields yet.
- **Conditional fields** (2026-12-08): `RecordLayout.visibleWhen(field, on, values...)`: a section field shown only while `on` holds one of `values`, sent in `/meta` on the resource's field as `"visibleWhen": {"field", "values"}` (the shape of a screen field's, §23.12), and left out when the caller can't read `on`. Checked when the layout is built: both fields in a section, `on` an enum or `oneOf` field (set `oneOf` first), each value one it can hold, one condition per field. Only a display rule: the write rules stay the module's. First use: a schedule's `cronExpression` / `interval` by `scheduleType`.
- Relations added for it (they also allow filters such as `products.productNo`): `ProductCategory.products`, `Account.children`, `Dimension.values`. Declared: products (`general`, `pricing`), categories (`general` + products), accounts (`general`, `posting` + sub-accounts). Dimensions and their values use the derived layout.

### 23.8 Documents: a header and its lines, written whole

**Contract.**
- `POST {path}` and `PATCH {path}/{id}` take the header's fields plus one array per collection: `{ "customerId": 4, "version": 7, "lines": [ { "id": 31, "quantity": 2 }, { "productId": 9, "quantity": 1 } ], "payments": [] }`.
- Replace semantics per collection: a row with an `id` is updated, a row without one is inserted, and a stored row missing from the array is deleted. A collection left out of a `PATCH` is left as it is.
- Responses are the whole document as `GET` returns it (header, collections, `_refs`, `_meta`).
- One `version`, on the header, bumped by any change to the header or any row. A stale version is `409 VERSION_CONFLICT` for the whole document.
- Errors at `lines[2].quantity`. A row's index is its position in the array sent, so the client can put the message on the cell.
- Documents that are posted as they are created honour `Idempotency-Key` (§22.1).

**Platform.** `platform/web/DocumentEndpoints` does this for parent and child entities with no business rules, using `WriteBuilder` / `WriteExecutor` per row in one transaction: an `EntityChanged` event per changed row, and child rows audited under the parent (`entity`, `id`) so the document's history shows its lines. Business documents plug in `DocumentRules<H>`:

| Hook | When | For |
| --- | --- | --- |
| `defaults(rc, uow)` | `GET {path}/new` | Today's date, company currency, default terms |
| `calculate(draft, uow)` | `POST {path}/calculate` and before every write | Line amounts, taxes (§19), totals |
| `validate(draft, uow, errors)` | before every write | Rules the field declarations can't express |
| `locked(row)` | reads, before writes | Fields and collections that can't change in this state |
| `actions(row)` | reads | Which actions (§23.9) apply in this state |

A module with a hand-written orchestrator (`JournalPostingService`) keeps its own routes. It publishes its layout, its rules for `locked` / `actions`, and its `/new` and `/calculate` if it has them.

**As built (step 8):**
- `platform/web/Document` (`of(HeaderDEF).collection(oneToManyRelation)...rules(documentRules)`) registered with `DocumentEndpoints.register(routes, path, document, permissionPrefix)` (in the ServiceRegistry): `QUERY`, `GET /new`, `GET /{id}`, `POST`, `PATCH /{id}`, `POST /calculate`, `POST /{id}/calculate`, `DELETE /{id}` (header soft delete), `GET /{id}/history`, and the resource in the catalog. A collection's child needs soft delete and a filterable field for the foreign key (the server fills it).
- `DocumentRules extends RecordRules` with `calculate(uow, rc, Draft)` and `validate(uow, rc, Draft, Validation)`. `Draft` is the whole document as it would be saved: the stored header and lines with the request laid over them, values typed; `get` / `decimal` / `size`, `set(...)` for computed values (written whatever the field's access: declare them `readOnly()`), `money(...)` / `currency(...)` / `set(..., Money)` for money fields (§5.4), `warn(...)` for non-blocking warnings (translated like errors).
- The save pipeline, in the write transaction: load the stored document, merge the request, `calculate`, the field checks (`WriteBuilder`, now with server values and `touch`) and `validate`, every problem on its path; then the header first (guarded by its version; a save of lines only is a `touch`), then the lines (removed: soft delete; changed: only what differs, their own version read in the same transaction; added). One `EntityChanged` on the header, the lines' changes under the collection's name (`{"added": [...], "changed": {"lineId": {field: {old, new}}}, "removed": [ids]}`), so the audit trail and the history show a save as one entry.
- Reads embed the lines (each with `_refs`), at most `MAX_LINES` (1,000) per collection, the same limit writes enforce. A `409 VERSION_CONFLICT` carries the whole document as `current`.
- `RecordRules` are now **enforced** on writes, generic records and documents alike: `canUpdate` / `canDelete` false is `409 RECORD_LOCKED`, a changed field in `locked` (or `"*"`) is `422 LOCKED`. The rules shown in `_meta` and the rules applied are the same.
- Tested on a test-only order (header, lines, payments; tables created by the test) in `DocumentRoutesMySqlTest`. Used by sales invoices and the sales setup (§28).
- **A new document's draft starts from the declared defaults** (2026-11-29): a new header, and every new line, get each field's `Field.defaultValue` the request didn't send, so rules and `/calculate` see what `GET /new` shows (`status` `DRAFT`, not null). Only the declared ones: a create writes the same ones for every field it leaves out (the schema has no column defaults), so the calculation shows what the save stores. `RecordRules.defaults` (today's date) stay a form's starting values only.
- `DocumentEndpoints.read(rc, document, id)` (2026-11-29) gives the document as `GET` shows it, in a read-only transaction of its own: a hand-written route of the document (an action such as a sales invoice's `post`, §28.5) answers with it after its own transaction commits.
- Known limits: the stored lines are read before the header row is locked, so a concurrent save is caught by the header's version (409), not prevented; a database check failing on a line (unique, reference) stops at the first such line.

### 23.9 Server behaviour the record screens use

- **`GET {path}/new`**: a blank record with the defaults filled in, shaped like `GET` (with `_refs` and `_meta`), for the create form. A document with a number series shows a preview of the next number, marked as a preview (§21).
- **`POST {path}/calculate`**: takes a draft (any part may be incomplete or invalid), returns it recalculated plus `warnings` (non-blocking, translated) and the `errors` a save would report, without saving anything. The client calls it after edits, debounced. It is the same idea as the scheduler's `/preview` (§17.5).
- **Per-record capabilities**: `GET` adds `_meta: { "can": { "update": false, "delete": false }, "locked": ["*"], "actions": [{ "name": "reverse", "confirm": "Contrepasser l'écriture JE00000012 ?" }] }` (`confirm`: the question already worded for this record, `null` when the action asks none). Permissions and `DocumentRules` combined: a posted journal entry is entirely locked, and offers `reverse` only to a caller holding `gl.journal.reverse` and only while it isn't reversed.
- **Actions**: `ResourceAction(name, method, pathSuffix, permission, params, confirm, scope)` in `/meta`, where `scope` is `record` (on one record) or `resource` (on the list, no row, e.g. "Create fiscal year"). A record action may also run on selected rows (`bulk`, §23.15 B8). `params` uses the field format of §23.6, so the client builds the action dialog itself. Examples: `reverse` (`postingDate`, `description`) on journal entries, `close` and `reopen` on periods.
- **Version conflicts**: the `409 VERSION_CONFLICT` body includes the current row, so the client can show what changed and offer "reload" or "apply my changes again".

**As built (step 6):**
- `platform/web/RecordRules` (`locked`, `canUpdate`, `canDelete`, `canAct`, `canPrint`, `defaults`, each given the read's `UnitOfWork`, the caller and the row) registered with `EntityEndpoints.rules(entity, rules)`; implemented by a module's `*Service`, which reads through operations (ArchUnit: only operations touch repositories). Accounts: `AccountService` (`DescribeAccountLocksOperation`: postings lock `accountType` and `isHeading`, sub-accounts lock `isHeading`). Products: `ProductService` (a new product's `currencyId` is the company's base currency). `validateWrite` (since §25) adds rules the fields can't say, checked by the generic create and update before the write (422 with its errors): exchange rates, `ExchangeRateService`. `assignOnCreate` (§26) fills fields a create body left out, in its transaction, as server values: customers' numbers, `CustomerService`; since 2026-12-23 a document's save (`DocumentEndpoints`) calls it too, on a new document once its checks passed (sales order numbers, §33.15 step 9b1).
- `_meta.can.print` (2026-12-08): the resource prints (`EntityEndpoints.print`, whose permission `ResourceCatalog.printable` keeps), the caller holds that permission, and `RecordRules.canPrint` agrees. It describes: the `DocumentPrint` refuses the same records itself (price changes: `PriceChangeService.printable`, shared by `canPrint` and `PriceChangeLabelsService`, `409 NOT_APPROVED_YET`). False on a resource that doesn't print.
- `_meta` (`RecordMeta`) on every single-record answer of `EntityEndpoints` (`GET`, `POST`, `PATCH`, and `EntityEndpoints.read` for hand-written controllers), not on lists. Rules and confirmation texts see the row without `_refs` / `_meta`.
- Confirmations fill money fields as amounts in their currency, at its decimals at least (`402,41 $`, not the stored `402.4100`), when the currency is the company's or the row's own (2026-11-29, `RecordMeta`). A line's amount in its parent's currency stays a plain number.
- `ResourceAction` (scope `RECORD` or `RESOURCE`, route, permission, `ActionParam`s, `confirm()`, `when(row -> ...)` for record actions) registered with `EntityEndpoints.action(entity, action)`; described in `/meta` (`actions`, only those the caller holds the permission for) and listed per record in `_meta.actions` when `when` holds and the entity's `RecordRules.canAct(uow, rc, row, action)` agrees (2026-12-08: what needs the caller or the database, such as a schedule's job permission). The route is the module's own. `ModuleHost` refuses to start when an action's label, confirmation or parameter label is missing in a language (`ResourceCatalog.missingActionLabels`): actions are declared with the routes, out of `UiLabelsTest`'s reach. Declared: GL `reverse`, `close`, `reopen` (step 9), the users' `setPassword` (§23.12), sales `post` (§28.5), also in bulk (§23.15 B8).
- `GET {path}/new`: every readable field at `Field.defaultValue(...)` (declared: `isEnabled` on every entity, an account's `isHeading` / `manualPosting`), then `RecordRules.defaults`, else null; `_refs`; `"_meta": {"new": true}`. Registered with the `READ` routes, before `{id}`; needs the create permission the catalog knows (generic or declared write), 404 without one. A create that leaves a field out gets the same declared default (`WriteBuilder`): the schema has no column defaults, so a `NOT NULL` column a create may leave out needs one.
- Version conflicts: `ErpException.withCurrent(record)`, sent as `current` (`ApiError`). `EntityEndpoints` attaches it on its own update / delete; hand-written writes call `EntityEndpoints.withCurrent(e, rc, entity, id)` (accounts do).

### 23.10 Lists

- **Reference titles**: `QUERY` and `GET` rows add `_refs: { "productCategoryId": { "id": 3, "title": "QUI", "subtitle": "Quincaillerie" } }`. They are loaded with one `IN` query per referenced entity per page, scoped to the company and to what the caller can read. Lists show names without extra calls.
- **Paging**: `page.hasMore`, by reading `limit + 1` rows. No total count (`COUNT(*)` on big filtered tables is the slowest part of a page).
- **Quick search**: `QUERY` accepts `"search": "text"`, meaning `startsWith` on the title field or `contains` on the subtitle, so every list has one search box without the client building a filter.
- **CORS** for the client's origins (`server.cors.origins` in `application.properties`: `app://stempy` for the packaged renderer, `http://localhost:5173` for the Vite dev server, since 2026-11-26), allowing the `QUERY` method and the `Authorization`, `Content-Type`, `X-Company-Id`, `Idempotency-Key`, `Accept-Language`, `If-None-Match` and `X-Request-Id` headers, and exposing `ETag`, `Location`, `X-Request-Id` and `Idempotent-Replayed`.
- **As built (step 5):**
  - `_refs` by `platform/web/ReferenceTitles`, for `QUERY`, `GET` and the generic writes' answers (`EntityEndpoints.row`, so hand-written controllers answering through `EntityEndpoints.read` get it too). A reference is what `/meta` calls one (`ResourceCatalog.referenceOf`: `Field.references(...)` or a many-to-one foreign key) and only when the caller can read the target resource. One `SELECT id, title[, subtitle] ... WHERE company = ? AND id IN (...)` per target entity per page (500 ids per statement), soft-deleted targets included and marked `"deleted": true`, disabled ones marked `"disabled": true` (§35.5). The target's title and subtitle follow its hints and the caller's field permissions (an unreadable title is the id). Rows with no nameable reference have no `_refs` key.
  - `hasMore` through `QueryTranslator.translate(..., lookAhead = true)`: `LIMIT n + 1`, the extra row dropped. The generic history pages the same way. Hand-written list routes (scheduler, numbering, journal entries) don't have it yet.
  - `search`: in `QuerySpec`, applied by `QueryTranslator` as `(title LIKE 'text%' OR subtitle LIKE '%text%')` after `where`, on the fields `QueryTranslator.searchFields` allows: a string title / subtitle the caller can read and that isn't `notFilterable()`. None: `422 NOT_SEARCHABLE`. `/meta` says `searchable` per resource with the same rule.
  - CORS by `platform/web/CorsFilter` (before authentication), origins from `server.cors.origins` (`WebServerConfig.corsOrigins`; `*` and trailing slashes refused at startup). No `Allow-Credentials`: the token travels in `Authorization`. The recommended desktop setup needs none of it: serve the renderer from a custom protocol (`app://stempy`) and list that origin, or call from the main process.
- **Export** (built 2026-12-03, §23.15 B6): `QUERY {path}/export?format=csv|xlsx|pdf` with the list's own body plus `columns`, translated headers and values, at most 50,000 rows (`TOO_MANY_ROWS`; 5,000 for pdf, §29.6 step 5). Registered next to every generic `QUERY` (`EntityEndpoints.register` / `registerQuery`, `DocumentEndpoints`); read in chunks of 1,000 in one read-only transaction (one snapshot), built in memory by `ListExport` (xlsx through fastexcel), then sent. Not streamed: at this cap a file is a few MB, and the connection goes back to the pool before the client reads.
- Saved views are the client's, in the user's preferences (`views.<resource>@<companyId>`, §27). A shared view (one user's view offered to a role) would bring a table back. Bulk actions and the dropped change feed: §23.15.

### 23.11 Reports

`ReportDescriptor(key, path, permission, params, columns, rowStyle, totals)` in `/meta`:
- `params` use the field format of §23.6, so the client builds the report's form (date range, account picker, dimension filter).
- `columns` are typed and labelled (`report.<key>.column.<name>`).
- `rowStyle` names a field that marks heading and indented rows (the trial balance's `level`, heading flag).
- `totals` names the totals object.

The client gets one generic report page with export (csv, xlsx, pdf: §29). The trial balance and account ledger (§22.6) were the first described.

**As built (step 9):** `platform/web/Report` (`of(key, path).permission(...).param(ActionParam...).figure(path, type, format).rows(path).level(path).emphasis(path).column(path, type, format).summedAs(totalPath).totals(path)`), declared with `EntityEndpoints.report(routes, report)` in the module's route registration. Since 2026-12-03 (§29.2) the report carries its `data((rc, params) -> answer)` and the platform serves `GET {path}?...` (the JSON) and `GET {path}/export?format=csv|xlsx` (the same answer as a file); `/meta` lists the formats in each report's `export`. `/meta` has a top-level `reports` list (those the caller holds the permission for) and each menu group a `reports` list. Labels `report.<key>`, `.param.<name>` (else `field.<name>`), `.column.<path>`, `.figure.<path>`, part of the startup check. GL declares `glTrialBalance` (rows by chart level, headings in bold, four money columns with their totals) and `glAccountLedger` (opening / debits / credits / closing as figures, the lines with their running balance).

### 23.12 Screens, custom tabs and secret parameters (built 2026-11-28)

The client asked for these once it built the access screens (§16.15). Each fills the same gap: something the client must build by hand, but whose words and permissions should still come from the server.

- **Screens** (`platform/web/Screen`, declared with `EntityEndpoints.screen(...)`): for something that is neither an entity nor a report. A screen has a key, a path where its routes start, a permission to see it (or several, any one of which will do: since 2026-12-05), named capabilities (`"can": {"manage": true}`), the texts it shows and its value lists. `/meta` has a top-level `screens` list and each menu group a `screens` list, holding only the screens the caller may see. Labels: `screen.<key>`, `.text.<name>` (else `field.<name>`), `.value.<list>.<VALUE>`, all part of the startup check, with the menu label of the screen's module (`module.<name>`).
  - **Fields** (2026-12-05, `platform/web/ScreenField`, `Screen.fields(group, ...)`, `.writableWith(group, capabilities...)`): the records a screen shows, by group, rendered in `/meta` like a resource's fields (`name`, `label`, `type`, `values`, `required`, limits, `writable`), so the client's generic inputs serve screens too. Types: the resources' (`string` to `timestamp`), `enum` from one of the screen's value lists (`oneOf`), `json`, `map` (values from a list). Extras: `multiple`, `lookup` (an `ActionParam`'s, rendered by the same code), `readOnly` / `createOnly` / `updateOnly`, `visibleWhen(field, values...)` on a `oneOf` field of the group (resource layouts have theirs since 2026-12-08, §23.7). A group is writable for callers holding one of its `writableWith` capabilities. A field's name is a text of the screen, so its label is part of the startup check; a missing value list, a bad `visibleWhen` or an unknown capability fails when the screen is declared.
  - **Per-row `_meta`** (`platform/web/RowMeta(can, locked)`): what a hand-written route answers carries the shape of a generic record's `_meta`, computed by the module's service with the checks its routes make. Members have none: what a change may do depends on the change (`CANNOT_GRANT`, `LAST_ACCESS_MANAGER`). The one screen: `member`, the company's members (`/access/members`). `numberSeries` (§21.7) and `schedule` (§17.5) were screens from 2026-12-05 to 2026-12-08, now resources: a screen is for what isn't a list of records. The routes stay hand-written; the screen only describes.
  - Decided 2026-11-28 over a read-only entity on a SQL view of `user_companies`. A membership has no id, its roles and overrides are rows of two other tables, and its audit entries are on `user`. So a generic resource would have given a list without the parts that matter and a history that doesn't match.
- **Custom tabs** (`RecordLayout.customTab(name, texts...)`): a tab on a generic record page whose content the client builds itself: a role's permissions. In `layout.tabs`, each tab is `{name, label, custom, texts}`. A built-in tab (`history`) is `custom: false` with no texts. Labels: `<resource>.tab.<name>` (else `tab.<name>`) and `<resource>.tab.<name>.<text>` (else `field.<text>`).
- **Secret parameters** (`ActionParam.secret()`, strings only): every parameter in `/meta` has `"secret": true|false`, and the client masks a secret one. First use: the password of a user's `setPassword` action.

All three are additions to the `/meta` body, so `apiVersion` stays 1.

### 23.13 Implementation order

1. This plan. Done 2026-11-25.
2. **Catalog and `GET /meta`**: `ResourceCatalog` filled by `EntityEndpoints`, `MetaRoutes` with fields, permissions (`can`, `writable`), enum values, references from relations, the menu, the ETag. Tests: two users with different roles see different resources and fields. Done 2026-11-25.
3. **UI hints** (§23.4) and their defaults; products and accounts declare theirs. Done 2026-11-25.
4. **Translation**: V14 (`users.language`, `companies.default_language`), language on `RequestContext`, `Messages`, label bundles for every module, translated errors with `params`, history labels, `PATCH /auth/me`, the completeness test. Done 2026-11-25.
5. **Lists**: `_refs`, `hasMore`, `search`, CORS. Done 2026-11-26.
6. **Records**: `_meta`, `GET /new`, actions with parameters, `409` with the current row. Done 2026-11-26.
7. **Layouts**: `RecordLayout`, declared and derived, in `/meta`. Done 2026-11-26.
8. **Documents**: `DocumentEndpoints`, `DocumentRules`, `/calculate`, tested on a test-only header-and-lines entity. Done 2026-11-26.
9. **GL pilot**: accounts (declared writes), journal entries (page with a `lines` collection, `reverse`), periods (`close`, `reopen`), trial balance and account ledger as reports. Done 2026-11-26:
   - Read-only entity definitions for the existing tables (`JournalEntry`, `JournalLine`, `FiscalYear`, `Period`, named like their audit entries), registered with `EntityEndpoints.registerQuery` (the generic `QUERY` and the catalog entry only, the hand-written routes stay). Hand-written answers go through `EntityEndpoints.decorate(rc, entity, view, collections)` for `_refs` and `_meta`: journal entries (`GET`, post, reverse) and periods (`GET`, close, reopen). Their shape is unchanged otherwise.
   - Actions: `reverse` (date + description, confirmed, only on an entry neither reversed nor a reversal), `close` / `reopen` (confirmed, by status). Layout: the entry page (general, source, the lines with debit / credit sums, history). Fiscal years: `declareWrite(CREATE)` (the body is `{startDate}`, the generic form), `GET /new` and `GET /{id}` from the generic handlers, the derived page lists their periods.
   - `QUERY` now applies the entity's **declared** default order when the body has no `sort` (undeclared entities keep id order).
   - Not generic yet: the manual journal entry form (its body names accounts by `accountNo`, lines by `debit` / `credit` with dimensions as a map), so `can.create` is false for journal entries and the client uses an override; the hand-written lists (`GET /gl/journal-entries?from=...`, `GET /gl/fiscal-years`) stay for existing callers.
10. The desktop client's asks: §23.15.

### 23.14 Known gaps and limits

- **Two languages only** (`fr`, `en`), and only for the texts the server owns. Data the users type (product names, account names) isn't translated. A third language is a `Language` constant (with its locale) and a third text under each key.
- **A company's default language** changes through `PATCH /company/companies/{id}` (§25.2), which empties the permission cache so the next request uses it. Only on the instance that took the change: others wait for the cache's TTL.
- **Labels are deployed with the code.** A company can't rename a field or hide one without a release. Per-company label and layout overrides would come later, as data.
- **Conditional fields are one condition on one enum field** (`RecordLayout.visibleWhen`, §23.7): no "and" / "or", no condition on a number or a reference, and none on a collection's columns. Beyond that, `locked` per state.
- **A `json` field has no schema in `/meta`**: the client edits it as JSON and the server checks it on save (a job type's `ParameterValidator`). A per-job-type form would need one.
- **Journal entries list through their own `GET`**, not `QUERY`, so their list has the report-style filters only until it is moved.
- **The metadata is a description, not an enforcement layer.** Every route keeps checking permissions, state and validation itself.

### 23.15 Client asks (from the desktop roadmap, 2026-12-03)

The desktop client's `docs/ROADMAP.md` ("Server asks") lists what it waits on; `docs/CLIENT_UPDATES.md` tells it what changed. The client is built ahead where it can, so several of these only switch on something it already reads. Ordered by what unblocks the most for the least server work; write each one's full spec here when it is picked up. The open ones are summarised in Status.

**A. Small, the client already reads them** (all done 2026-12-03)

1. **`like` operator on strings** (`Operator.LIKE`, offered on every `STRING` field in `/meta`). Value: a pattern where `*` is any run of characters, `?` exactly one, and `\` takes the next character literally (`\*`, `\?`, `\\`); everything else is literal, `%` and `_` included. `QueryTranslator.likePattern` escapes `!`, `%`, `_`, then maps `*` -> `%`, `?` -> `_`, as `LIKE ? ESCAPE '!'`; case-insensitive like `contains`. `INVALID_VALUE` for a non-string or a trailing lone `\`.
2. **`quickEntry` field hint** (`Field.quickEntry(boolean)`, also on a layout collection's column), sent only when declared. `false`: Enter skips the field; `true`: a multi-line text is a stop. Declared on a sales invoice's `creditedInvoiceId` and `billToAddressLine2`, a customer's `addressLine2`.
3. **`currencyField` on report columns and figures**: `Report.column(..., Format.MONEY).currency("currency")`, a path to a currency **code** at the answer's root (not an id on the row, as on fields). Both GL reports.
4. **Report and action parameter lookups**: `ActionParam.string("accountNo").lookup(Account.DEF, "accountNo")`, narrowed with `lookupWhere(path, param)` / `lookupWhereValue(path, value)`, checked when declared, sent as `lookup: {resource, field, where}` so the form offers a picker. GL: `accountNo` (headings left out), `dimension`, `value` within its dimension.
5. **`presentation` dropped**: the enum, `DEF.presentation(...)` and the `/meta` key are gone; every record opens in a modal. `apiVersion` stays 1.

**B. The NAV ergonomics planned as step 10 of §23.13**

6. **Export** (§23.10): done 2026-12-03, csv and xlsx (fastexcel), pdf since §29. The client sends its list body and visible columns; xlsx is the one for Excel (a French Excel expects `;` and `,` in a CSV).
7. ~~**Change feed**~~: dropped 2026-12-03 (lists refresh on demand). The design, if it comes back: `GET /events/stream`, SSE relaying `EntityChanged` after commit, company-scoped and permission-filtered; with one instance an in-memory hub is enough.
8. **Bulk actions**: done 2026-12-05. A record action declared with `EntityEndpoints.action` also runs on selected rows once the module calls `EntityEndpoints.bulk(routes, entity, action, (rc, id, params) -> ...)`, a handler that runs one id as the single route does, in its own transaction (it calls the same service). `platform/web/BulkActions`:
   - **Route**: `POST {path}{suffix}/bulk` (`/sales/invoices/post/bulk`), body `{"ids": [...], "params": {...}}` (`params`: what the single route takes as its body; `{}` when absent). Not `{path}/bulk{suffix}`: Javalin takes the first route that matches, and `{path}/{id}{suffix}` matches that with id `bulk`. `ResourceAction` refuses a record suffix of `/bulk`, the only one that could shadow this path.
   - **Refused whole, before any work**: a body that isn't an object (400 `INVALID_BODY`), the action's permission missing (403), `ids` missing, empty or not positive integers, or `params` not an object (422 `REQUIRED` / `INVALID_VALUE`), more than `BulkActions.MAX_IDS` (200) distinct ids (422 `TOO_MANY_IDS`, `params.max`).
   - **Then each id on its own**, one after the other, in the order sent, repeats dropped: numbers taken in a series follow that order, and one refusal undoes only its own id. The `when` condition isn't checked first: the service refuses (`ALREADY_POSTED`, `NOT_FOUND` for another company's id) like the single call.
   - **Answer**: `200 {"results": [{"id", "ok", "error"?}], "summary": {"ok", "failed"}}`, results in the order run. `error` is the problem body the single call would answer (`ErrorTranslator` then `ErrorLocalizer`, `instance` `{path}#{id}`), without `current`; an unexpected exception is that id's `INTERNAL_ERROR`, logged with the request id, and the rest still run. Successes carry no record: the client reloads the list.
   - **`/meta`**: each action has `bulk`: `{path, max, confirm}` or null. `confirm` is `{resource}.action.{name}.bulkConfirm` with `{count}` left for the client to fill; `ModuleHost` refuses to start when it is missing in a language for a bulk action that confirms.
   - Synchronous: 200 postings take a few seconds. Should the limit have to grow a lot, run it as a job (§17). Declared: sales `post`. Bulk print is a route of its own (one PDF, not one result per id): §29.8.
9. **PDFs and printing**: done 2026-12-03/04 (§29 steps 1 to 7). Receipts are thermal only (a receipt model the client prints, with POS).

**Infinite scroll** (asked 2026-12-03): works with no server change. The client asks for the next page while `page.hasMore`, at `offset + limit` (the history tab already does). Two limits: rows added or removed while scrolling shift later pages (a row seen twice or missed; the client drops repeated ids), and a deep `offset` gets slower, since MySQL reads and discards every skipped row (nothing bounds `offset`). If big lists show it, add keyset paging: `page.after` (an opaque cursor of the last row's sort values and id) answered with `page.next`, the sort made unique by appending the id.

**C. Navigation between records and reports**

10. to 12. **Drill-downs and Navigate**: done 2026-12-05. One idea, a **link** (`platform/web/Link`): a target and values taken from where the user clicked, described in `/meta` for the client to fill in from the row it already holds. No route of its own: the target checks everything again when opened.
   - **Kinds**: `Link.toReport(key).param(name, value)`, `Link.toRecord(resource, id)`, `Link.toSource(type, id)` (the resource that declared the row's document type), `Link.toList(resource).where(field, op, value)` (and-ed). Values: `Link.row(path)` (the clicked row, record or list row), `Link.param(name)` (the source report's current parameter), `Link.value(x)`. `.unless(booleanPath)` turns it off on a row (headings). `/meta` writes them as `{"report", "params"}`, `{"record", "id"}`, `{"record": {"by", "resources"}, "id"}`, `{"list", "where": {"and": [...]}}`, each value `{"row"}` / `{"param"}` / `{"value"}`.
   - **Checked at startup**: `ResourceCatalog.checkLinks()` after the catalog freezes (ModuleHost refuses to start): an unknown report or resource, a report parameter the target lacks, a `Link.param` the source report lacks, a list field that isn't filterable with that operator, a source link with no source declared. Targets are named by key because they are often another module's.
   - **Permissions**: `/meta` leaves out a link to a report the caller can't run or a resource they can't read; a source link keeps only the document types whose resource they can read.
   - **C10, reports**: `Report.rowDrillDown(link)`, and `.drillDown(link)` after a column; `/meta` `drillDown` on the report and on each column (`null` when none). GL: a trial balance row and its four amounts open `glAccountLedger` with `accountNo`, `from`, `to`, `dimension`, `value` (`unless` `isHeading`: the ledger refuses a heading); a ledger line opens its `glJournalEntry` (`entryId`); a new `sourceNo` column opens the source document (ledger lines gained `sourceId`). The ledger, not a list of journal lines, because only the report applies the trial balance's dimension filter.
   - **C11, fields**: `EntityEndpoints.drillDown(entity, field, link)`; `/meta` `fields[].drillDown` when there is one. A reference field needs none. Generated: an entries resource's number field opens its source (below).
   - **C12, Navigate**: two facts, the links built from them. `EntityEndpoints.entries(entity, type, id, no)`: this resource's rows are entries posted by documents (GL: `glJournalEntry`, `sourceType` / `sourceId` / `sourceNo`). `EntityEndpoints.source(entity, documentTypes...)`: entries of these types come from this resource (sales: `sales.invoice`, `sales.credit-note`). Then each source resource gets `/meta` `navigate: [{label, link}]`, a list link per entries resource (`type in [its types]`, `id equals` the record's id), and each entries resource's number field the source drill-down. A reversal keeps its original's source (§22.5), so Navigate lists it too. The planned `GET {path}/{id}/entries` isn't needed; counts per line come from `QUERY {path}/count` (D15). A future AR or tax module declares `entries(...)` and every document gains a line without touching it.
   - Not done: a journal lines list (NAV's G/L entries page); an account's record linking to its ledger (it would need dates); a customer's invoices (done: a FactBox, D16).
   - Tests: `LinksTest` (the `/meta` shapes, links dropped or trimmed by permissions, Navigate and the generated source drill-down from the two facts, every kind of bad link found at startup, declarations checked), `GlReportsMySqlTest` (the trial balance and ledger links as a reporter and an administrator see them), `SalesInvoicePostingMySqlTest` (an invoice's Navigate link filled in and run as the client would, the reversal included; the entry's `sourceNo` link; a ledger line's `sourceId`).
13. **Work date and time zones**: done 2026-12-05 (V25). Two zones, kept apart: **business dates are the company's**, **moments are shown in the user's**.
   - **Company time zone**: `companies.time_zone` (`NOT NULL DEFAULT 'America/Toronto'`), the `timeZone` field of `company` (§25.2), refused unless an IANA region (`shared.TimeZones.isRegion`: no fixed offset, `Etc/...` or legacy id; `UNKNOWN_TIME_ZONE`). It says what day it is for documents and postings.
   - **User time zone**: `users.time_zone`, NULL for the company's; `PATCH /auth/me {"timeZone"}`, audited like the language (`user`, `UPDATED`, field `timeZone`). It says how moments are shown to that user: "imprimé le 2026-12-05 14:05 HNE" on every PDF (`PdfFormats`, the zone's abbreviation in the page's language after a no-break space), timestamp cells and their header (`At (America/Toronto)`) in a csv or xlsx (`ExportTable.inZone`), the date in an export's or a PDF's file name.
   - **Work date**: `user_sessions.work_date`, NULL for today; `PATCH /auth/me {"workDate"}`, not audited. Per session, as in NAV: it ends at logout, and the user's other sessions keep today. It only changes defaults; posting into a closed or missing period is still refused by the GL.
   - **`RequestContext`** gains `companyZone`, `zone` (the user's, else the company's), `today` (the clock read in the company's zone when the request starts) and `chosenWorkDate`; `workDate()` is the chosen one, else today. `AuthFilter` fills them: the zones from `CompanyAccess.zones` (cached with the language in `CachedCompanyAccess`, emptied when a user changes theirs or a company's `timeZone` changes), the work date from the session row it already reads (`SessionAuthenticator.Principal.workDate`). The older constructors give UTC and no work date (tests, event deliveries); `JobRunner` gives a company's run its zones (a scheduled run shows moments in the company's).
   - **Defaults that use the work date**: a new sales invoice's `invoiceDate` (`GET /new`), and date parameters declared `ActionParam.date(...).defaultWorkDate()`, which `/meta` describes as `"default": "workDate"` for the client to fill from `GET /auth/me` (a date in `/meta` would go stale): GL `reverse.postingDate`, the GL reports' `to`.
   - **Unchanged**: the database and the JSON API keep UTC instants (`2026-12-05T19:05:00Z`), which the client shows in `timeZone`.
   - Not done: an allowed posting window per user or company (NAV's "Allow posting from / to"); new schedules still default to `America/Toronto`, not the company's zone.
   - Tests: `AuthFilterTest` (a fixed clock at 02:30 UTC on 6 December: today is the 5th in Toronto; zones; a session's work date), `TimeZonesTest`, `PdfPagesTest` (HNE / HAE / EST), `ListExportTest` (a timestamp and its header in Toronto), `RecordRoutesTest` (`"default": "workDate"`), `TimeZoneRoutesMySqlTest` (`/auth/me`, a user's own zone and the company's day, `PATCH` rules and translated errors, a work date per session and gone after logout, audit), `CompanyRoutesMySqlTest` (a company's zone checked and used at once), `SalesInvoiceDraftMySqlTest` (`/new` dated the work date, else the company's today).

**D. Larger, after the above**

14. **Field importance**: done 2026-12-05. `RecordLayout.promoted(fields...)` and `.additional(fields...)` mark fields already in a section (else, or marked twice, the layout refuses to build); the rest are standard (`RecordLayout.Importance`). `/meta` keeps each section's `fields` as before and adds `promoted` and `additional`, subsets of it in its order, so a client that ignores them still shows everything. Meaning, as in NAV: promoted fields show in a collapsed section's header, additional ones behind "Show more". First uses: a sales invoice (promoted customer, date, status; additional the customer's reference, the exchange rate, the bill-to address lines), a customer (name, phone), an account (type).
15. **Counts and the Role Center**: done 2026-12-05.
   - **`QUERY {path}/count`**: every list (`EntityEndpoints.register`, `registerQuery`, `DocumentEndpoints.register`), the list's permission and body (`where`, `search`; `sort` and `page` ignored), answering `{"count", "more"}`. `QueryTranslator.count` reuses the list's FROM and WHERE (to-many filters are `EXISTS`, to-one ones `LEFT JOIN`s, so no row counts twice) as `SELECT COUNT(*) FROM (SELECT 1 ... LIMIT 10001)`: at most `EntityEndpoints.MAX_COUNT` (10,000), then `"more": true`, so a count never reads a whole large table. `QUERY` rather than the planned `POST`, like `{path}/export`. It also counts a Navigate line (C12).
   - **Cues**: `Cue.of(key, Link.toList(...).where(...))`, declared in code by their module (`EntityEndpoints.cue`), labelled `cue.{key}` (checked at startup), their links checked with the others (`ResourceCatalog.checkLinks`). A cue's values are constants or relative dates, `Link.today()` and `Link.startOfMonth()` (`Link.Relative`, `{"relative": name}`), which only cues may use: the server fills them in. First cues: draft invoices, draft credit notes, invoices posted this month (sales); entries this month, open periods (GL).
   - **`GET /home`** (`HomeRoutes`), not `/meta.home`: counts change with every posting and `/meta` is cached. It lists the cues whose list the caller can read, grouped by module like the menu, each with its `count`, `more` and its `link` with dates filled in from the company's today, so opening it shows the rows counted. Which cues a role sees follows from its permissions; hiding or ordering them is a client preference (§27). A cue whose count fails is `"count": null` and logged; the rest still answer.
   - Not done: KPIs (a sum such as the month's sales needs base-currency amounts, since invoices are in several currencies: with D16's figures), shortcuts (the menu has them), cues chosen per role by an administrator, a cue's colour threshold.
   - Tests: `QueryTranslatorTest` (a count's SQL, its cap, a to-many filter), `RecordLayoutTest`, `MetaRoutesTest` (importance), `LinksTest` (cue declarations, their link check, relative dates only in cues, labels), `RoleCenterMySqlTest` (each cue's count equals its link's rows and `/count`, a role sees the cues of what it reads, Navigate counted with a reversal, permissions and errors).
16. **FactBoxes and KPIs**: done 2026-12-05 (V26).
   - **A FactBox is a link** (`FactBox`): `FactBox.report(name, Link.toReport(...))` shows a figures-only report's figures, `FactBox.list(name, Link.toList(...)).columns(...).limit(n)` the first rows of a list (default 5, at most 20) in the list's own order. Values come from the record (`Link.row`) or are constants. Declared with `EntityEndpoints.factbox(entity, factbox)` by the module that owns the data, on its own resource or another's (sales puts its statistics on the customer, as a NAV page extension would), so a lower module never names a higher one. `/meta` adds `layout.factboxes: [{name, label, link, columns?, limit?}]`, those the caller may open (a list's columns cut to the fields they read). Label `{resource}.factbox.{name}`; links checked at startup like the others, plus: a report FactBox's report is figures-only, a list's columns are fields of its resource.
   - **Reports**: `figuresOnly()` (figures, no rows or columns, no export route; `/meta` `"export": []`), `hidden()` (described in `/meta.reports` with `"hidden": true`, left out of the menu: opened from a record), and `.figure(...).drillDown(link)` (`figures[].drillDown` in `/meta`).
   - **Base amounts** (V26): `sales_invoices.base_subtotal` (revenue) and `base_total` (receivables), in the base currency, written at posting from the entry's rounded amounts (`InvoiceJournal.Output.byAccount`), positive on a credit note too; not API fields. V26 fills documents posted before it: `round(total x rate, 2)` (the receivables by construction) and the entry's lines on revenue accounts.
   - **Sales statistics** (`SalesStatisticsService`, permission `sales.invoice.read`): `salesStatistics` (`GET /sales/reports/statistics?from&to`, in the menu): net sales (invoices' revenue less credit notes', excluding tax, by document date), invoices and credit notes posted, each count opening its list. `salesCustomerStatistics` (`GET /sales/reports/customer-statistics?customerId`, hidden): sales this calendar year and last (the company's today), posted invoices and open drafts (each opening its list), last invoice date. A cancelled invoice and its credit note both count: they cancel out.
   - **FactBoxes**: on the customer, "Ventes" (their statistics) and "Dernières factures" (5 newest); on a sales invoice, its customer's statistics.
   - **KPIs** (`Kpi.of(key, reportLink, figure)`, `EntityEndpoints.kpi`): a report's figure, its parameters constants or relative dates. `GET /home` runs it for whoever may run the report and adds each group's `kpis: [{key, label, value, type, format, currency, link}]` (`value: null` when it fails, logged). First: `salesThisMonth`, "Ventes du mois".
   - Not done: a GL account FactBox, item FactBoxes (with inventory), GL KPIs.
   - Tests: `FactBoxesTest` (declarations, `/meta` per permission, hidden and figures-only reports, figure drill-downs, a KPI on `/home` with filled dates, startup checks), `SalesStatisticsMySqlTest` (base amounts equal the entry's receivables, V26's backfill gives the same, a customer's figures across USD and CAD and two years, a period's, the KPI equal to its report, the FactBoxes run as the client does, none without invoice access).
17. **Attachments and notes**: the `ATTACHMENTS` / `NOTES` tabs of §23.7, with a file store and upload route (none exists yet).

**E. POS**: designed 2026-12-06 and built from 2026-12-14: §33, its steps in §33.15, with §32 for prices.

**Client-only, nothing to build here:** saved views (preferences), multi-window, deep links, copy, focus, offline (never: always online). The GL manual journal entry stays a client override until its body moves to the generic document form (§23.13 step 9).

---

## 24. Currencies and units of measure

_Status: built 2026-11-27 (migration V16 of the old history); each company's own rows since 2026-12-10 (§35.3)._

Two plain master-data modules, served entirely by the generic entity routes (§5.3):

```
modules/masterdata/currencies/   CurrenciesModule ("masterdata.currencies"), Currency    /masterdata/currencies
modules/masterdata/units/        UnitsModule ("masterdata.units"), UnitOfMeasure         /masterdata/units-of-measure
```

### 24.1 Decisions this design rests on

- **Each company's own rows** (decided 2026-12-09, reversing the first design's install-wide tables): shared rows would let any company's admin change the dollar's rounding for all, and would break the company-consistency keys (§35.3). Codes are unique within the company. A company gets its base currency when it is created (named in its language) and its units from the `base` setup profile (§34); a company whose base currency is USD gets its USD row from setup.
- **QUERY, GET, POST, PATCH; no DELETE.** A currency or unit is disabled (`isEnabled: false`), never deleted, so products, companies and journal entries never point at a removed row. A new or changed reference to a disabled one is refused (`DISABLED`, §35.5); one already held stays. Permissions are `masterdata.currency.{read,create,update}` and `masterdata.unitOfMeasure.{read,create,update}`; no `.delete` is declared.
- **A currency's code is ISO 4217 and fixed.** `Currency.CODE` is `immutable()` and its pattern is the alternation of every JDK currency with a minor unit, so anything `shared.Money` would refuse (`ZZZ`, `XAU`, `usd`) is `INVALID_FORMAT` at the door. Fixed because `companies.base_currency_code` and `gl_journal_entries.currency_code` hold the code by value.
- **`companies.base_currency_code` is an ISO code checked by the code**, like `country_code`, with no foreign key (decided 2026-12-10): it is set before the company has any currency row.
- **A unit's code can be corrected** (`[A-Z][A-Z0-9]{0,9}`): products point at the id.
- **Modules before `masterdata.items`** in `AllModules`: `Product` declares `unitOfMeasure` and `currency` many-to-one relations, so an unknown id is a field error (`INVALID_REFERENCE`) before the insert, and lists can filter and sort on `currency.code`.

### 24.2 Tables

`currencies` (V1) and `units_of_measure` (V5), with the standard columns, `is_enabled` and `live_key` (§35.2, §35.5); `UNIQUE (company_id, code, live_key)`.

### 24.3 Tests

`ReferenceDataRoutesMySqlTest`: each company sees and edits only its own rows, ISO and unit code formats, a currency's code fixed and its name and state changeable, a currency created by SYSTEM renamed by a user, no DELETE, read-only callers.

### 24.4 Known gaps and limits

- **Nothing stops disabling a currency still used as the company's base currency.**

---

## 25. Company: settings and exchange rates

_Status: built 2026-11-27 (migration V17). How to call it: docs/API_GUIDE.md §10._

```
modules/company/
├── CompanyModule.java          ERPModule ("company"). Generic routes for both entities; publishes CompanyApi;
│                               empties the permission cache when a company's default language changes
├── CompanyApi.java             PUBLIC API: baseCurrency, exchangeRate, toBaseCurrency
├── CompanyApiService.java      implements it (orchestrator, in the caller's transaction); also CurrencyResolver
├── CompanyHeaderService.java   implements the platform's CompanyHeaders: what PDFs print about the company (§29)
├── CompanyLogoController.java, CompanyLogoService.java   the logo routes (§25.2)
├── CompanySettingsRules.java   the print settings' address and tax number checks
├── ExchangeRateService.java    the exchange rates' RecordRules.validateWrite
├── CompanyRepository.java      companies.base_currency_code, currencies, exchange_rates lookups
├── operations/                 FindBaseCurrency, FindCurrencyCode, CheckRateDateTaken, FindExchangeRate
├── Company.java                DEF on companies, company column = id
└── ExchangeRate.java           DEF on exchange_rates
```

After `masterdata.currencies` in `AllModules` (rates point at currencies), before the modules that will convert amounts.

### 25.1 Decisions this design rests on

- **Exchange rates are per company.** Each company keeps its own (its own source, its own base currency). A rate says what one unit of a currency is worth in the base currency, from its starting date until the next rate of that currency starts: no end dates, so no gaps or overlaps to check.
- **Generic routes plus one platform hook.** Both entities are plain records on `EntityEndpoints`. The rules the field declarations can't say go in `RecordRules.validateWrite`, which the generic create and update run in their transaction, before the SQL, on the record as it would be saved (for an update, the current row with the patch applied). Errors answer 422 like the field checks and nothing is written.
- **Base currency fixed through the API.** Amounts already posted are in it (§22), so it is set when the company is made (SQL today, with the code and the enabled flag).

### 25.2 The company's settings

`/company/companies`, permission `company.settings.read` / `.update`. The entity's company column is `id`, so every read and write is scoped to the request's company: QUERY returns one row, another company's id is 404.

| Field | API |
| --- | --- |
| `code`, `baseCurrencyCode`, `isEnabled`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | read-only |
| `description` | max 255 |
| `defaultLanguage` | `fr` or `en`: what the server writes in for users who chose no language of their own |
| `timeZone` | an IANA region (`America/Toronto`, the default): the company's day for documents and postings, and how moments are shown to users who chose no zone of their own (V25, §23.15 C13); `UNKNOWN_TIME_ZONE` otherwise |
| `legalName`, `phone`, `email`, address (`addressLine1`, `addressLine2`, `city`, `provinceCode`, `postalCode`, `countryCode`), `gstNumber`, `qstNumber` | print settings (V24, §29.4): optional; a Canadian address checked as a customer's (`shared.CanadianAddress`, `CompanySettingsRules`); GST `[0-9]{9} ?RT ?[0-9]{4}`, QST `[0-9]{10} ?TQ ?[0-9]{4}` |

**Logo** (V24, `company_logos`, one row per company, its own table so the settings' reads never load it): `GET` / `PUT` / `DELETE /company/companies/{id}/logo` (`CompanyLogoController`, `CompanyLogoService`). PNG or JPEG, at most 500 KB and 4,000 pixels a side; the declared type must match the file's signature, the size in pixels is read from the header before anything is decoded (a small file claiming a huge image is refused cheaply), then it must decode whole. Audited on the company as a change of `logo` (type and size, never the bytes). `CompanyHeaderService` (the platform's `CompanyHeaders`) gives PDFs the legal name, the logo, the address lines, contacts and tax numbers.

No POST or DELETE: making or closing a company is install-level work, and no install-level permission exists yet.

### 25.3 Exchange rates

`/company/exchange-rates`, permissions `company.exchangeRate.{read,create,update,delete}`; soft delete.

| Field | Rules |
| --- | --- |
| `currencyId` | required, a live currency, fixed once created; never the company's base currency (`BASE_CURRENCY`) |
| `startingDate` | required; one live rate per currency and date (`RATE_EXISTS`) |
| `rate` | required, above zero, at most 10 decimals (`DECIMAL(20, 10)`) |

Table (V17): `exchange_rates` with the standard columns, `rate` above zero (field validation), and a unique key on `(company_id, currency_id, starting_date, live_key)`, where `live_key` is 1 while the row is live and NULL once deleted, written by the code (§35.5). A concurrent duplicate that passes `RATE_EXISTS` hits the key (409 `DUPLICATE_VALUE`); a deleted rate can be entered again. `companies` has the `version`, `created_by`, `updated_at` and `updated_by` columns the generic update needs.

### 25.4 Using it from another module

```java
CompanyApi company = services.get(CompanyApi.class);                    // in registerServices / registerRoutes
Money cad = company.toBaseCurrency(uow, rc.companyId(), Money.of("100.00", "USD"), invoiceDate).rounded();
BigDecimal rate = company.exchangeRate(uow, rc.companyId(), Money.currency("USD"), invoiceDate);
```

- `exchangeRate` is 1 for the base currency, else the latest live rate starting on or before the date; `ConflictException` `EXCHANGE_RATE_NOT_FOUND` (params `currency`, `date`) when there is none.
- `toBaseCurrency` is exact (amount x rate): round it when it becomes a real amount (`Money.rounded()`, §6). Store the rate used on the document: rates can be changed or deleted afterwards.
- No permission is checked; the calling module checked its own.

### 25.5 Tests

`CompanyRoutesMySqlTest`: one company per caller, read-only fields, language validated and in effect at once, rates scoped by company, `RATE_EXISTS` / `BASE_CURRENCY` / `INVALID_REFERENCE`, rate bounds and decimals, moving a rate's date, currency fixed, re-entering a deleted rate, read-only callers, and `CompanyApi` lookups by date and conversion.

### 25.6 Known gaps and limits

- **One rate type.** No separate buy / sell / average rates, and no rate between two foreign currencies (convert through the base currency).
- **No automatic rate download** (Bank of Canada): a scheduled job (§17) can fill the table later.
- **Only sales uses the rates** (§28.5: posting converts at the invoice date's rate). GL and tax stay in one currency (§19.5, §22.11).

---

## 26. Customers

_Status: built 2026-11-27 (migration V18). How to call it: docs/API_GUIDE.md §5._

```
modules/masterdata/customers/
├── CustomersModule.java   ERPModule ("masterdata.customers"). QUERY / GET / POST / PATCH / DELETE /masterdata/customers
├── CustomersApi.java      PUBLIC API: customer(uow, companyId, id) -> CustomerInfo, for documents (§28); CustomersApiService
├── Customer.java          DEF on customers
├── CustomerService.java   RecordRules: a new customer's number and currency, address rules
├── AddressRules.java      pure helper: Canadian province codes and postal codes
├── CustomerRepository.java  whether a number is taken
└── operations/TakeCustomerNumberOperation.java   the next free number of the series
```

After `company` in `AllModules` (it uses `CompanyApi`), which comes after `masterdata.currencies`.

### 26.1 Decisions this design rests on

- **Plain master data on the generic routes**, per company, soft delete; `CustomerService` only adds `defaults` and `validateWrite` (§25.1).
- **One address, the billing one.** Ship-to addresses come with sales, as their own resource.
- **Addresses use codes, not names.** `countryCode` is ISO 3166-1 alpha-2 (the JDK's list, as a pattern), `provinceCode` the ISO 3166-2 subdivision without its country, so `countryCode + "-" + provinceCode` is a tax place of supply (`CA-QC`, §19). A Canadian address must have one of the 13 provinces and territories (`UNKNOWN_PROVINCE`) and a postal code written `A1A 1A1` (`INVALID_FORMAT`); other countries are taken as typed. `validateWrite` sees the whole address, so a PATCH of the province alone is checked against the stored country.
- **Numbers come from a series, gaps allowed.** Document type `masterdata.customer`, default series `CA` with pattern `CA{SEQ:6}` and mode `GAPS_ALLOWED` (§21), so `CA000123`; each company can change its series under `/numbering`. A create that leaves `customerNo` out (or null) gets the next number through `RecordRules.assignOnCreate`, a hook of the generic create: after the body's own checks (an invalid body takes no number), in the create's transaction, as a server value. A rule that then refuses the record (`validateWrite`) loses that number, as the mode allows.
- **A typed-in number is kept** (customers imported from the old system), and the series skips numbers already taken instead of failing, up to 1,000 in a row (then the counter should be moved past the imports, `set-next`).
- **Numbers are fixed.** `customerNo` is immutable, and unique among the company's live customers (the platform's rule for every unique field, §35.5): a deleted customer's number may be typed in again. Numbers from the series never come back on their own.
- **Billed in a currency** (`currencyId`, the company's base currency by default, `GET /new`), **written to in a language** (`language`, null for the company's default), with an optional **credit limit** in the base currency (2 decimals; since 7a, NULL means the customer doesn't buy on account, and posting a back-office invoice checks it, §33.15 step 7) and optional **payment terms** in net days (`paymentDays`, V27; NULL: the sales setup's `defaultPaymentDays`).

### 26.2 Table (V18)

`customers`: the standard columns, `customer_no`, `name`, `contact_name`, `email`, `phone`, `address_line1`, `address_line2`, `city`, `province_code`, `postal_code`, `country_code` (default `CA`), `currency_id` (FK `currencies`), `language` (`fr` / `en` / NULL), `credit_limit` (`DECIMAL(19, 4)`, NULL = no account, never negative), `payment_days` (V27, `SMALLINT`, NULL = the company's default), `notes`, `is_enabled`. Unique `(company_id, customer_no)`; an index on `(company_id, name)` for searches.

### 26.3 Tests

`CustomerRoutesMySqlTest`: defaults (`/new` in each company's currency), numbers from each company's series (in order, skipping a typed-in one, none taken by an invalid body), numbers fixed, unique per company and never reused, field formats (email, phone, language, country, credit limit), Canadian addresses on create and on update (merged with the stored row), reads per company and through `currency.code`, read-only callers.

### 26.4 Known gaps and limits

- **No ship-to addresses or contacts** yet.
- **A customer a document points at can't be deleted** (since 2026-11-29): later modules register a check with `CustomersApi.addUsageCheck` at startup (sales: any live invoice, draft or posted), and `CustomerService.canDelete` asks them, so the delete is `409 RECORD_LOCKED` and `_meta.can.delete` false. Disable the customer instead. The generic code says the record is locked, not why: a `HAS_DOCUMENTS` reason would need `canDelete` to give one.
- **No AR account** on the customer. The credit check is sales' (§33.15 step 7a), reading the limit through `CustomersApi`; `CustomersApi.lock` locks the customer's row for it.

---

## 27. User preferences

_Status: built 2026-11-27 (migration V19). How to call it: docs/API_GUIDE.md §4._

The desktop client's layout choices (list columns, sort, page size, saved filter views, menu, the menu bar pinned) are stored per user, so they follow the user from one machine to another. The window's size and position are not: they describe the machine's screens and stay on it.

In `modules/users` (§4.4): `PreferencesController`, `PreferencesService`, `PreferenceRepository`, three operations.

### 27.1 Decisions this design rests on

- **The server doesn't read the values.** Each preference is any JSON value except `null` under a key the client chooses, and the client checks a value's shape when it reads it, so a new preference needs no server change. The keys the client uses (`shell.menuPinned`, `list.<resource>`, `views.<resource>@<companyId>`, `menu`...) are the client's business.
- **Per user, not per company.** Being signed in is enough: no permission, and no company is resolved, so `X-Company-Id` is ignored and a user with several companies and no default needs none. A preference that depends on a company names it in its key.
- **The last write wins.** No `version`: a lost layout change costs little. The client waits about a second after the last change before writing.
- **Kept as written.** The value is stored as compact JSON text, not in a MySQL `JSON` column, which would reorder object keys. Numbers are kept by value (`1.50` comes back `1.5`, decimals exact). Keys are case-sensitive (`utf8mb4_bin`).
- **Limits**: key `^[A-Za-z0-9._:@-]{1,100}$` (`key: INVALID_FORMAT`), value required and not `null` (`value: REQUIRED`), at most 64 KB as UTF-8 JSON (`value: VALUE_TOO_LARGE`), at most 500 keys per user (`409 TOO_MANY_PREFERENCES`; replacing an existing key always works). Field problems are `422 VALIDATION_FAILED`, like everywhere else. The user's row is locked before the count, so two writes can't both take the last place.
- **Not audited**, and `DELETE` of a missing key is `204`: the client resets a preference to its default that way.

### 27.2 Table (V19)

`user_preferences`: `user_id` (FK `users`, cascade), `pref_key` `VARCHAR(100)` (binary collation), `value_json` `MEDIUMTEXT` (always written by the server's JSON writer), `updated_at`. Primary key `(user_id, pref_key)`.

### 27.3 Tests

`PreferenceRoutesMySqlTest`: an empty list, values back as sent (key order, numbers, accents), replace and delete (missing key included), each user's own, no company needed or checked, key format and case, value required / not null / 64 KB in bytes, the 500-key limit, 401 without a session.

### 27.4 Known gaps and limits

- **No way to clear all of a user's preferences at once**, and an administrator can't see or reset another user's: delete them in SQL for now.
- **Deleted users keep their rows** (users are soft-deleted; the cascade only acts on a hard delete).

---

## 28. Sales invoices

_Status: built 2026-11-29 (migrations V20 to V23): the setup, drafts, posting and credit notes; printed as PDFs since 2026-12-04 (§29). How to call it: docs/API_GUIDE.md §13. The first transactional module: the reference every later module (purchasing, AP, inventory) copies. Decided with the user 2026-11-29: drafts then posting, invoices in the customer's currency, GL accounts from a per-company setup with per-category revenue overrides._

```
modules/sales/
├── SalesModule.java              ERPModule ("sales"), last in AllModules (after gl and items). Permissions, routes
├── SalesInvoice.java             DEF on sales_invoices (header); InvoiceKind INVOICE / CREDIT_NOTE
├── SalesInvoiceLine.java         DEF on sales_invoice_lines
├── InvoiceStatus.java            DRAFT, POSTED, CANCELLED
├── SalesInvoiceService.java      DocumentRules: defaults, calculate (TaxApi), validate, locked
├── SalesOrder.java               DEF on sales_orders (§33.8, 9b1); SalesOrderLine on sales_order_lines
├── PostedSalesOrder.java         DEF on posted_sales_orders (9b3); PostedSalesOrderLine; SalesOrderStatus
├── SalesOrderService.java        the order's rules: the invoice's, on orderDate; number; reservations;
│                                 SalesOrderController: reservations, the post and close actions
├── SalesOrderRepository.java     what an order's reservations read (LoadOrderDemandOperation)
├── SalesPostingService.java      the "post" action (orchestrator): number, snapshots, GL entry, credit, event;
│                                 POST /sales/invoices/{id}/post through DocumentEndpoints.posting
├── SalesInvoicePrintService.java the invoice and credit note PDF (DocumentPrint, §29.6 step 7)
├── InvoiceJournal.java           pure: the invoice's base-currency entry, balanced whatever the rate
├── SalesSetup.java               DEF on sales_setup (one row per company): the GL accounts
├── SalesCategoryAccount.java     DEF on sales_category_accounts: revenue account per product category
├── SalesSetupService.java        DocumentRules of the setup: one per company, postable accounts, warnings
├── SalesRepository.java          setup, tax snapshots, status updates; no rules
├── PaymentMethod.java            DEF on payment_methods (7b1); PaymentMethodRules: a postable, enabled account
├── SalesPayment.java             DEF on sales_payments (7b1), posted on create; SalesPaymentRules: all locked
├── SalesPaymentService.java      post, reverse, apply, unapply (orchestrator); SalesPaymentController: routes
├── CustomerLedgerApplication.java DEF on customer_ledger_applications (§33.6)
├── LedgerApplications.java       pure: oldest first, the asked applications' checks, settle and unsettle
├── PaymentRepository.java        methods, payments; CustomerLedgerRepository: entries and applications
├── operations/                   FindInvoice, FindSetupId, LoadInvoiceForPosting, LoadPostingSetup,
│                                 MarkInvoicePosted, ApplyCredit, CheckCustomerInvoices (§26.4);
│                                 ApplyLedgerEntry, UnapplyLedger, InsertPayment, MarkPaymentPosted, ... (7b1)
└── events/SalesInvoicePosted.java   published synchronously in the posting transaction
```

### 28.1 Decisions this design rests on

- **Drafts, then posting.** An invoice is saved as a `DRAFT`: no number, editable, deletable (soft delete), recalculated on every save. The `post` action takes its gapless number, freezes its taxes, rate and address, and posts the GL entry, all in one transaction. A `POSTED` invoice is entirely locked (`locked: ["*"]`, no delete). A mistake is corrected by a credit note (§28.7), never by an edit.
- **A document on the platform as built.** Header and lines through `DocumentEndpoints` (§23.8): `QUERY`, `GET /new`, `GET`, `POST`, `PATCH`, `/calculate`, `DELETE`, history. Only posting is hand-written, as a record action (§23.9).
- **In the invoice's currency.** `currencyId` defaults to the customer's. Every amount on the invoice and its lines is money in that currency (`money(INVOICE_REL, SalesInvoice.CURRENCY_ID)`, §5.4). Totals and taxes are `rounded()`, unit prices are not (4 decimals).
- **The GL stays base-currency only** (§22.1). Posting takes the exchange rate of the invoice date (`CompanyApi.exchangeRate`, `409 EXCHANGE_RATE_NOT_FOUND` when there is none), stores it on the invoice, and posts converted amounts (§28.5). A base-currency invoice has rate 1.
- **Taxes from `TaxApi`** (§19) in the invoice's transaction. Place of supply on the header (defaulted from the customer's address, `CA-QC`), tax category per line (defaulted from the product, else `STANDARD`). Drafts store the line tax amounts and the totals per tax kind. Posting stores the full snapshot per line and per rate, so a later rate change never alters an issued invoice.
- **Sales posts to the GL directly**, through `GeneralLedgerApi.post` in its own transaction (§22.7), rather than a GL listener as §9 sketched. The GL would otherwise have to know sales' accounts and rules: the dependency would point the wrong way. Sales then publishes `SalesInvoicePosted` (synchronous) for what comes next: AR open items, notifications through the outbox.
- **Accounts from a setup, not from the lines.** Per company: receivables control account, default revenue account, one tax-payable account per tax kind (`GST`, `HST`, `QST`, `PST`). A product category may name its own revenue account. Lines never carry accounts. Missing setup is a clear `409 SALES_SETUP_INCOMPLETE` at posting (params: what is missing), never a guess.
- **Gapless numbers** (§21): document type `sales.invoice`, `gaplessRequired`, default series `INV` with `INV-{SEQ:6}`. Taken last, just before the GL entry, so a refused posting uses no number.
- **No `Idempotency-Key` on posting.** Posting is a transition guarded by the invoice's `version`: a retry is `409 VERSION_CONFLICT` or `ALREADY_POSTED`, never a second posting. Creating a draft posts nothing, so a duplicate draft costs a delete, not a correction.

### 28.2 Header (`salesInvoice`)

| Field | Rules |
| --- | --- |
| `invoiceNo` | read-only, null until posted; unique in the company |
| `status` | read-only: `DRAFT`, `POSTED`, `CANCELLED` (credited in full, §28.7) |
| `customerId` | required, a live enabled customer of the company |
| `currencyId` | defaulted from the customer when left out; a live currency |
| `invoiceDate` | required, today on `GET /new`; the tax date and the posting date |
| `dueDate` | defaults to `invoiceDate + 30 days` until payment terms exist (§26.4); not before `invoiceDate` |
| `placeOfSupply` | `CA-QC` form, defaulted from the customer's address when it is Canadian; required to post |
| `customerReference` | the customer's PO number, max 50 |
| `notes` | multiline, printed |
| `subtotal`, `taxTotal`, `total` | read-only, rounded money, computed |
| `gstAmount`, `hstAmount`, `qstAmount`, `pstAmount` | read-only, rounded money: the tax per kind, as Quebec and the other provinces require on the invoice |
| `exchangeRate` | read-only, set at posting (`DECIMAL(20, 10)`) |
| `billTo*` | read-only: name and address copied from the customer at posting, so a later address change doesn't rewrite an issued invoice |
| `postedAt`, `postedBy`, `journalEntryId` | read-only, set at posting |

### 28.3 Lines (`salesInvoiceLine`)

| Field | Rules |
| --- | --- |
| `lineNo` | read-only, computed: the line's position (the declared default sort, so lines come back in order) |
| `productId` | optional: a free-text line (progress billing, labour) has none |
| `description` | required; filled from the product's name when left empty |
| `quantity` | required, 4 decimals, may be negative (a return on the same invoice) |
| `unitOfMeasureId` | optional, defaulted from the product |
| `unitPrice` | required, money in the invoice's currency, 4 decimals, not rounded. Defaulted from the product only when the product's price is in the invoice's currency (otherwise a warning, `PRICE_IN_OTHER_CURRENCY`) |
| `taxCategoryCode` | defaulted from the product, else `STANDARD` |
| `lineAmount` | read-only, rounded money: `quantity x unitPrice`, rounded to the currency, less the line's discount and its share of the invoice's (§32.5, since V33) |
| `taxAmount` | read-only, rounded money: the line's share of the document's taxes (§19's document rounding) |

Discounts (a percentage or an amount, on a line or on the invoice) came with V33: §32.9 step 3. A negative line still works for anything else taken off.

### 28.4 Calculation (`SalesInvoiceService.calculate`, on every save and `/calculate`)

1. Defaults the draft hasn't set: the customer's currency and place of supply, product descriptions, units, prices and tax categories.
2. `lineNo = index + 1`; `lineAmount = (unitPrice x quantity).rounded()`.
3. `TaxApi.calculate(uow, TaxRequest(invoiceDate, placeOfSupply, currency, lines))`, with one `TaxLine` per line (key = index, its line amount and category). The line taxes and the per-kind totals come from the `TaxResult`.
4. `subtotal = sum(lineAmount)`, `taxTotal`, `total = subtotal + taxTotal`.

Tax gaps (`TAX_RULE_NOT_FOUND`, no place of supply) are **warnings** on a draft, so an incomplete draft can still be saved, and **errors** when posting. `validate`: at least one line; `dueDate` not before `invoiceDate`; the customer enabled.

**As built (step 4, 2026-11-29, V22):**
- Routes: the document routes at `/sales/invoices`, permissions `sales.invoice.read`, `.create`, `.update`, `.delete` (`declareEntity`). Page layout: sections `general`, `posting`, `billTo`, `notes`; the editable `lines` table with sums of amounts and taxes; the totals as its summary; history.
- **What the rules read:** customers through the new `CustomersApi.customer(uow, companyId, id)`, products through `ItemsApi.products(uow, companyId, ids)` (one query for all the lines), tax categories and taxes through `TaxApi`. Each module's own types stay inside it (ArchUnit).
- **Filled only when the draft has no value**: currency and place of supply from the customer (place only for a Canadian address with a province), due date `invoiceDate + 30`, a line's description, unit, price and tax category from its product (category `STANDARD` for a free-text line). Leave a field out to get its default: sending it as null is `READ_ONLY`, as the server sets it then. A product priced in another currency gives no price: warning `PRICE_IN_OTHER_CURRENCY`, then `REQUIRED` on the save. A disabled product is a warning (`PRODUCT_DISABLED`).
- **Amounts and taxes**: `lineAmount = (unitPrice x quantity).rounded()` as `Money`. One `TaxApi` call for the lines that have an amount and an enabled category. Line `taxAmount` is the line's share; `gst/hst/qst/pstAmount` are the document's rate totals by kind; then `subtotal`, `taxTotal`, `total`. No currency yet (no customer): nothing is computed.
- **Tax gaps are warnings on `placeOfSupply`**: `PLACE_OF_SUPPLY_REQUIRED`, or the tax module's own code (`TAX_RULE_NOT_FOUND` for a date before the seeded rates, an unknown jurisdiction). The draft saves with no tax.
- **Errors** (`validate`): `NO_LINES` (not GL's `TOO_FEW_LINES`, whose text is about journal entries), `DUE_BEFORE_INVOICE`, `CUSTOMER_DISABLED`, `UNKNOWN_TAX_CATEGORY` on the line, plus the field checks (`placeOfSupply` must look like `CA-QC`).
- **Posted invoices** are locked whole (`locked: ["*"]`, `canUpdate` / `canDelete` false: `409 RECORD_LOCKED`).
- V22 creates all three tables of §28.8 now: the posting columns of the header and `sales_invoice_line_taxes` stay empty until step 5.
- A platform fix on the way: `WriteBuilder` coerced every server value as JSON, so a `LocalDate` the rules computed (the due date) failed. A value already of the field's type is now kept.
- Tests: `SalesInvoiceDraftMySqlTest` (Quebec GST + QST with the document rounding spread over the lines, Ontario HST, a zero-rated line, a negative discount line, a USD customer at its own prices, tax gaps as warnings, the refusals, recalculation on a change, deletion, a posted invoice locked, `GET /new` and `/meta`, readers).

### 28.5 Posting (`POST /sales/invoices/{id}/post {version}`)

Action `post`, record scope, permission `sales.invoice.post`, confirmed ("Post invoice for {customer}, {total}?"), offered while `DRAFT`. In one transaction:

1. Lock the invoice (`version` guard: `409 VERSION_CONFLICT`), refuse a posted one (`ALREADY_POSTED`).
2. Recalculate as §28.4 with the stored draft. Tax gaps are now errors. Refuse a total that isn't above zero (`TOTAL_NOT_POSITIVE`: a credit note's job).
3. Load the setup and the category accounts (`SALES_SETUP_INCOMPLETE` lists what is missing, only for the tax kinds this invoice uses). Take the exchange rate.
4. Build the journal entry (pure, `BuildJournalEntryOperation`), in the base currency:
   - convert each line amount and each tax kind total exactly (`amount x rate`);
   - round them with `Money.roundKeepingTotal`, so they add up to `round(total x rate)` exactly and the entry balances whatever the rate;
   - **debit** receivables with that total; **credit** each revenue account with the sum of its lines (a negative sum is a debit); **credit** each tax kind's account;
   - source `sales.invoice`, the invoice's id and number; description "Invoice INV-000042 - Customer name".
5. Take the invoice number (gapless).
6. `GeneralLedgerApi.post(uow, rc, entry)`: the GL's own checks (open period, accounts, balance). A closed period is `409 PERIOD_CLOSED`, and everything rolls back, number included.
7. Write the posting: number, status, rate, `billTo*`, `postedAt` / `By`, `journalEntryId`, and the snapshot rows (`sales_invoice_line_taxes`). Audit `POSTED` on the invoice. Publish `SalesInvoicePosted`.

The answer is the posted invoice as `GET` shows it.

**As built (step 5, 2026-11-29):**
- `POST /sales/invoices/{id}/post`, body optional: `{"version": n}` refuses a stale view (`409 VERSION_CONFLICT`), no body posts the invoice as it stands, since the generic action dialog doesn't send a version. `VERSION_CONFLICT` and `ALREADY_POSTED` carry the whole invoice as it is now as `current` (as the document routes' conflicts do, §23.8), read after the refused transaction rolled back (since 2026-11-29; `DocumentEndpoints.posting` since 2026-12-05, shared with inventory journals). Permission `sales.invoice.post` (its own: a clerk may prepare drafts without posting them). The `post` action is offered on drafts to holders of it, confirmed with the total in the invoice's currency.
- Document type `sales.invoice`, `gaplessRequired`, default series `INV` with `INV-{SEQ:6}` (`INV-000001`).
- Order, in one transaction: lock the invoice (`FOR UPDATE`: two posts of one invoice run one after the other, the second gets `ALREADY_POSTED`), then the 422 checks (`NO_LINES`, `PLACE_OF_SUPPLY_REQUIRED`, `CUSTOMER_DISABLED`), then the taxes from `TaxApi` on the stored line amounts (`TAX_RULE_NOT_FOUND` is now a 409), then `TOTAL_NOT_POSITIVE`, then the setup (`SALES_SETUP_INCOMPLETE` names, in its message, only the accounts this invoice needs), then the rate, then the number, then the entry. Everything that can refuse without the GL comes before the number.
- Revenue: a product's category account when the setup has one, else the default; a free-text line takes the default. Credits on one account are summed, so the entry has one line per account.
- The entry (`InvoiceJournal`, pure, `InvoiceJournalTest` on 2,000 random invoices and rates): source `sales.invoice`, the invoice's id and number, description `Invoice INV-000001 - Customer name`, accounts by id. A GL refusal (an account of the setup disabled since) is `409 JOURNAL_ENTRY_REFUSED` with the GL's codes, not field errors on lines the invoice doesn't have.
- The posting rewrites the totals and the line taxes as recalculated, writes the snapshots, the rate, the bill-to copy, `postedAt` / `postedBy` / `journalEntryId`, bumps the version, audits `POSTED` (number, status, total, rate, entry) on `salesInvoice`, and publishes `SalesInvoicePosted` (company, invoice id and number, customer, dates, currency, total, rate, base total, entry).
- Tests: `SalesInvoicePostingMySqlTest` (a Quebec invoice numbered, locked and in the books with its category revenue account, snapshots, history and event; a USD invoice at 1.37 booked in CAD; no HST account, no EUR rate and a closed period each rolling back with no number used and no entry, then the numbers gapless; no place of supply, a date before the rates and a negative total; a stale version, a second post, two posts at once posting once; the post permission and the offered action).

### 28.6 Setup (`/sales/setup`, one row per company)

`sales_setup`: `receivables_account_id`, `revenue_account_id`, `gst_account_id`, `hst_account_id`, `qst_account_id`, `pst_account_id`, with category overrides as its collection `categoryAccounts` (`product_category_id`, `revenue_account_id`). So it is a document too: one save, one version, one history.

**As built (step 3, 2026-11-29, V21):**
- Routes: the document routes at `/sales/setup` (`QUERY` gives the company's one row or none, `GET /new`, `GET`, `POST`, `PATCH`, `/calculate`, `DELETE`, history). Permissions `sales.setup.read`, `.create`, `.update`, `.delete` (`declareEntity`): creating the first setup needs its own permission.
- **One live setup per company**: a second `POST` is `409 SALES_SETUP_EXISTS`, and the unique key on (company, `live_key`) is the backstop. A deleted setup stops posting (`SALES_SETUP_INCOMPLETE`) and can be created again; the `live_key` column (as V17) leaves deleted rows out of the unique keys. The same applies to a category, once per setup.
- **Every account may stay empty** until the books are ready; posting names what is missing for the invoice at hand.
- **Checks** (`SalesSetupService.validate`): an account is a live account of the company (`INVALID_REFERENCE`, the generic check), not a heading (`HEADING_ACCOUNT`), enabled (`ACCOUNT_DISABLED`). A category is given once (`DUPLICATE_CATEGORY` on `categoryAccounts[i].productCategoryId`).
- **Warnings** (`calculate`, shown by `/calculate`, never blocking): an account of an unexpected type (`WRONG_ACCOUNT_TYPE`, params `accountNo`, `expected`, `actual`: receivables `ASSET`, revenue `REVENUE`, taxes `LIABILITY`), receivables open to manual entries (`NOT_A_CONTROL_ACCOUNT`).
- Accounts by id (rename-safe), read through `GeneralLedgerApi.account(uow, companyId, id)` (`AccountInfo`: number, name, type as its code, heading, manual posting, enabled), since other modules may not use the GL's own types (ArchUnit). Posting will name them with `LineRequest.debit(long accountId, ...)` (§22.7).
- Page layout: sections `accounts` (receivables, revenue) and `taxes` (GST, HST, QST, PST), the editable `categoryAccounts` table, history. `_refs` show each account's number and name.
- Tests: `SalesSetupMySqlTest` (a complete setup and a change of its lines, one per company and again after a delete, postable accounts of the company, duplicate categories, warnings, readers, `/meta`).

### 28.7 Credit notes

`kind`: `INVOICE` or `CREDIT_NOTE` on the header. A credit note has its own type and series (`sales.credit-note`, `CN-{SEQ:6}`, gapless), optionally points at the invoice it credits, keeps positive amounts, and posts the mirror entry (receivables credited). Taxes mirror line by line (§19.1). Full credit of an invoice sets it `CANCELLED`.

**As built (step 7, 2026-11-29, V23).** Decided with the user: credit notes are invoices with a kind (same routes, permissions and `post` action, one list filterable by `kind`); one that credits an invoice follows that invoice's date, place and rate; posted credit notes may not credit more than an invoice's total, and an invoice credited in full is cancelled.
- Header: `kind` (immutable, default `INVOICE`), `creditedInvoiceId` (a credit note's invoice, relation `creditedInvoice`), `creditedTotal` (read-only, on an invoice: what its posted credit notes credited). Status `CANCELLED`, locked like `POSTED`.
- **Drafts** (`SalesInvoiceService`): a linked credit note takes the invoice's customer, currency and place of supply when left out, and is taxed at the invoice's date. Errors: `NOT_A_CREDIT_NOTE` (a link on an invoice), `INVOICE_NOT_CREDITABLE` (not a posted invoice: a draft, a credit note, a cancelled invoice), `CREDIT_CUSTOMER_MISMATCH`, `CREDIT_CURRENCY_MISMATCH`, `CREDIT_PLACE_MISMATCH`. More than remains to credit is a warning (`CREDIT_EXCEEDS_INVOICE`, params `invoiceNo`, `remaining`).
- **Posting** (`SalesPostingService`): the credit note is locked, then the invoice it credits (`FOR UPDATE`: two credit notes of one invoice post one after the other) and the link rechecked; taxes at the invoice's date; `409 CREDIT_EXCEEDS_INVOICE` before any number; converted at the invoice's `exchangeRate`, so a full credit nets receivables to zero in the base currency; numbered from `CN-`; the mirror entry (`InvoiceJournal` with `mirror`), source type `sales.credit-note`. Then `ApplyCreditOperation` adds the total to the invoice's `creditedTotal`, cancels it when that reaches its total, and audits `CREDITED` on the invoice (credited total, status, the credit note's number). `SalesInvoicePosted` gained `kind` and `creditedInvoiceId`.
- An unlinked credit note (a goodwill credit) is computed and posted like an invoice, on its own date and rate, with no limit.
- V23 also widens the status check and adds `credited_total = 0 OR credited_total <= total` (a draft or a credit note credits nothing; a negative draft stays possible).
- Tests: `SalesCreditNoteMySqlTest` (the mirror entry and the invoice's credited total, a full credit cancelling, the limit as a warning then a refusal with no number used, a USD invoice credited at its own rate after a new rate, every link check, an unlinked credit note, both series gapless) and `InvoiceJournalTest` (the mirror).

- **What a credited line gives back** (decided with the user 2026-12-16, POS step 5a, V22): a credit note line naming `creditedLineId` says what it credits, `creditKind`: `RETURN` (the default: units of the line, as sold) or `PRICE` (money only: no units, no stock; `returnToStock` forced false). A `RETURN`'s price isn't entered: of what remains of the line (its units less the earlier `RETURN` credits; its amount and each tax rate's base, tax and recoverable part less every credit's), q units take q / the remaining units of the remaining amount, rounded, and the last units take exactly the rest, so a line given back in full, in one go or several, nets to zero to the cent. Its taxes are the line's snapshot (`sales_invoice_line_taxes`, §19), pro rata of the credit's amount to the remaining amount, all of what remains when it takes all; a `PRICE` credit's amount is as entered, its taxes pro rata the same way. `CreditPricing` (pure, `CreditPricingTest` with 2000 random splits) computes both, on the draft (warnings) and again when posting under the invoice's lock (`422 lines[i].quantity: CREDIT_EXCEEDS_SOLD` with `remaining`, `lines[i].unitPrice: CREDIT_EXCEEDS_LINE`). The POS uses the same rules through `SalesApi.quoteReturns` and `postCredit` (§33.15 step 5a). Existing credited lines were backfilled `RETURN` when they brought goods back, else `PRICE`.

### 28.8 Tables (V20 to V23)

| Table | Holds |
| --- | --- |
| `sales_setup`, `sales_category_accounts` | V21: §28.6; one live row per company, a category once per setup (`live_key`) |
| `sales_invoices` | §28.2, standard columns; unique (company, `invoice_no`), with `invoice_no` NULL for drafts; index (company, customer, date) |
| `sales_invoice_lines` | §28.3, standard columns, `invoice_id` |
| `sales_invoice_line_taxes` | at posting: line, rate code, description, kind, percent, compound, base, tax, recoverable (§19's snapshot) |
| `products.tax_category_code` | V20: `STANDARD` by default, FK `tax_categories(code)` |
| V23 | `kind`, `credited_invoice_id`, `credited_total`; status `CANCELLED` (§28.7) |

Amounts `DECIMAL(19, 4)` (V1 convention). Lines and setup columns are FKs (customers, currencies, products, units, gl_accounts, product_categories).

### 28.9 Permissions

`sales.invoice.read`, `.create`, `.update`, `.delete` (drafts only), `.post`; `sales.setup.read`, `.create`, `.update`, `.delete`. `ADMINISTRATOR` has them all. Customers gain the rule §26.4 asked for: a customer with a live invoice can't be deleted (built in step 6 as a usage check sales registers with `CustomersApi`; the refusal is the generic `409 RECORD_LOCKED`).

### 28.10 Implementation order

1. **Platform checks first**: a document header's record actions (`post`) in `/meta` and `_meta.actions`, and lines read back in their declared default order. Done 2026-11-29: both hold as built, no platform change. `EntityEndpoints.action(header, ...)` after `DocumentEndpoints.register` describes the action, offers it per record while `when` holds and only to holders of its permission. Stored lines follow the child's `defaultSort` (`QueryTranslator` applies it when the query has no sort), so a `lineNo` set by the rules keeps a reordered document in order. Tested on the test order (`DocumentRoutesMySqlTest`: a `post` action with its texts in the test bundle `i18n/test.documents.yaml`, lines moved by a PATCH).
2. **`GeneralLedgerApi` lines by account id**, and `products.tax_category_code`. Done 2026-11-29: `LineRequest.debit/credit(long accountId, ...)` (§22.7); V20 adds the product's `taxCategoryCode` (optional, default `STANDARD`, in the pricing section), checked by `ProductService.validateWrite` through `TaxApi.isCategory` (`UNKNOWN_TAX_CATEGORY`), the foreign key as backstop. Tests in `GlJournalMySqlTest` and `ItemWriteRoutesMySqlTest`.
3. **Setup** (V21): entities, document routes, account checks, tests. Done 2026-11-29 (§28.6).
4. **Drafts** (V22): done 2026-11-29 (§28.4, as built). header, lines, `SalesInvoiceService` (defaults, tax calculation, warnings), labels, layout (general, amounts, lines with sums, history), tests: Quebec and Ontario taxes, a USD draft, negative lines, tax gaps as warnings, deleting a draft.
5. **Posting**: done 2026-11-29 (§28.5, as built). `SalesPostingService`, the journal entry builder (pure, tested on its own with random rates: always balanced), snapshots, event, tests: posted and locked, the entry's lines, a USD invoice converted, no rate / closed period / incomplete setup roll back with no number used, concurrent posts post once.
6. **Customers can't be deleted with invoices**; Postman requests; API guide section. Done 2026-11-29: `CustomersApi.addUsageCheck` (§26.4), Postman folder **Sales**, docs/API_GUIDE.md §13.
7. **Credit notes** (§28.7): done 2026-11-29 (V23). Then printing (`GET .../pdf`), done 2026-12-04 (§29.4, step 7).

### 28.11 Known gaps and limits

- **Receivables** are on the customer ledger (§33.6): open items, balances and the credit check since 7a, payments and applications since 7b1, statements and the ageing since 7b2 (§33.15 step 7). No dunning letters or finance charges; statements aren't emailed yet (the outbox, §18); the ageing reads every entry dated up to its day in one pass, fine at this size, an index or a snapshot per month if it gets slow.
- **No ship-to address**, and no dimensions on the entry (a store or project per invoice comes when a screen needs it).
- **No exports**: a place of supply outside Canada has no tax rules (`TAX_RULE_NOT_FOUND`) until zero-rated exports are seeded.
- **No tax-included prices** (§19.1). Discounts: §32.9 step 3.
- **Changing a draft's customer keeps its currency and place of supply** (they are only filled when empty): the client clears them, or the user corrects them.
- **A top-level error's params aren't in the error body** (only field errors carry theirs): `SALES_SETUP_INCOMPLETE` names the missing accounts in its message only. Exposing `params` on `ApiError` would let the client point at the setup's fields.
- **No "credit this invoice" form**: a credit note's lines are typed (or copied by the client); copying an invoice's lines into a draft credit note would be `GET /sales/invoices/{id}/credit-note`.
- **No exchange difference for a credit note of a foreign invoice**: it converts at the invoice's rate by design (§28.7). Payments are in the base currency (§33.15 step 7); foreign-currency payments and their exchange differences come later.
- **Posting a large invoice holds two gapless counters** (the invoice's and the entry's) until commit: posting is serialised per company. Fine at this size.

### 28.12 Posted invoices and the sales register

_Status: decided with the user 2026-12-14, built 2026-12-15 (V18, §33.15 step 3b, with the decisions taken while building)._

**Posted invoices in their own tables** (the rule: §35.9). Cash and carry adds a posted invoice per sale, so this is the table that grows fastest; drafts stay few.

- `sales_invoices` and `sales_invoice_lines` hold drafts only. Posting moves the invoice to `posted_sales_invoices` and `posted_sales_invoice_lines`, **keeping its id and its lines' ids**, and deletes the draft rows, in the posting transaction. `sales_invoice_line_taxes` (written at posting) points at the posted lines. Status: a draft is `DRAFT`; a posted one `POSTED` or `CANCELLED`.
- Credit notes stay invoices with a `kind`, in both pairs of tables (§28.7).
- **Routes**: `/sales/invoices` the drafts (the document routes and the `post` action, as today); `/sales/posted-invoices` read-only (`QUERY`, `GET`, history, PDF, `reassignSalesStaff`). Each is its own resource in `/meta`. Posting answers the posted invoice.
- What still changes on a posted row: `credited_total` and `CANCELLED` (§28.7), the sales staff on reassignment (§33.11), each with a version bump and an audit entry.
- References: a credit note's `creditedInvoiceId` and `creditedLineId` point at the posted tables (foreign keys: always posted). Commission entries, inventory entries and GL entries name the invoice by its id, which doesn't change. The customers' usage check (§26.4) reads both tables.
- **Created and posted in one call** (a POS sale, a sales order's posting, §33.8): written straight into the posted tables, with no draft row.
- Migration: the posted rows of today's table are moved (no database holds anything of value, §35.7). The client gets a new resource (CLIENT_UPDATES at build).

**The sales register** (the user's "transaction register"): what a customer sees as one transaction, in one place, with everything it posted.

- **One entry per**: completed POS transaction (§33.4: a cash and carry sale, a pickup, a deposit, a return, any mix of them); sales order posted outside the POS (a delivery invoiced in the back office, §33.8); back-office invoice or credit note posted. Written in the same database transaction as what it records. **Append-only**: a correction is a new entry (a return, a post-void, a credit note).
- `sales_register_entries`: `entry_date`, `created_at/by`, `source_type` (`POS_TRANSACTION`, `SALES_ORDER`, `SALES_INVOICE`), `source_id`, `source_no` (the receipt number, the order's or the invoice's), `customer_id`, `customer_order_id` and `customer_order_no` (when there is one, §33.8), `site_id`, `staff_id`, and the amounts in the base currency, converted as the GL entry was: `gross_amount` (lines before discounts), `discount_amount` (line and document discounts), `net_amount` (before tax), `tax_amount`, `total`, `deposit_taken`, `deposit_applied`, `paid_amount` (tenders taken less refunded), `change_given`, `cash_rounding`, `on_account` (left owing, §33.6).
- `sales_register_links`: what the entry posted, by `kind` (`INVOICE`, `CREDIT_NOTE`, `GL_ENTRY`, `CUSTOMER_LEDGER_ENTRY`, `STORED_VALUE_ENTRY`), the target's id and number. The sales entries are the invoices' and credit notes' GL entries; the payment entries are the tenders' GL entry and the customer ledger entries.
- **Owned by `sales`** (`SalesApi.register`), since the back office writes it too. The POS calls it at completion. Sales has no foreign key into `pos` tables (pos depends on sales): the POS's own details (register, session, cashier, tenders) stay on `pos_transactions` and `pos_payments`, found from `source_id`. `customer_order_id` and the links carry no foreign key either (§35.9).
- **Read**: `/sales/register` (`QUERY`, `GET`, `sales.register.read`), filtered by date, site, customer, customer order and source; each link opens its document (Navigate, §23.15 C12). The POS's electronic journal (§33.14) is the same entries seen from `pos_transactions` (per store, register, session, cashier).

---

## 29. PDF documents and printing

_Status: steps 1 to 8 built 2026-12-03/05 (spike, report data and export, `platform/pdf`, report PDF, list PDF, company print settings and logo, invoice and credit note PDF, bulk print); step 9 and the loose ends are open (Status). Decided with the user 2026-12-03: Chromium in a container, PDFs in the user's language (overridable), a logo per company, receipts on thermal printers only, emailing documents (PDF or HTML) later._

PDFs come from three places, through one renderer:

| What | From | Route |
| --- | --- | --- |
| **Report** | a `Report` descriptor (§23.11) and its answer | `GET {reportPath}/export?format=pdf&<params>` |
| **List** | the list export (§23.10): same body, same columns | `QUERY {path}/export?format=pdf` |
| **Document** | one record and a template per document type | `GET {path}/{id}/pdf` (sales invoices and credit notes) |

Reports and lists are generic, like the xlsx export: the server already knows their columns, labels, formats, levels, emphasis and totals, so one HTML builder serves all of them and a new report prints with no extra work. Documents need a designed page (the company's header and logo, the customer's address, lines, taxes, totals, notes), so a template each.

### 29.1 Decisions

- **Server-rendered.** The server owns texts, numbers and layout (§23.1), and the same PDF will later be emailed by the server or made by a scheduled job without a client. The client shows the PDF (Chromium's viewer in a preview window), prints it, saves it.
- **Chromium, in its own container, through Gotenberg** (`gotenberg/gotenberg:9.12-chromium`: Chromium only, no LibreOffice; amd64 and arm64, so the t4g VM runs it). Gotenberg wraps headless Chromium in an HTTP API (`POST /forms/chromium/convert/html`, multipart: `index.html` plus its assets) and handles the browser's processes, restarts and timeouts, so the app only makes an HTTP call. Full CSS (flexbox, grid, `@page`), and documents render as the client would show them. Chosen over openhtmltopdf (in-JVM, CSS 2.1 only) for layout freedom; the cost is a second container and more RAM.
- **The app builds HTML; Gotenberg only renders.** `platform/pdf`: `PdfRenderer` (interface) with `GotenbergRenderer` (`java.net.http`, no new dependency), so tests use a fake renderer and check the HTML, and another renderer could replace it. Every request sends the page and what it uses (fonts, the logo) as files: Chromium never fetches anything over the network (Gotenberg's URL deny-list stays on), so a value in a document can't make it load a URL.
- **Fonts are embedded**: Noto Sans Regular and Bold, **static** TTF files (SIL Open Font License, about 620 KB each), shipped in the jar and sent with each page, so a PDF doesn't depend on the container's fonts. Not the variable font: Chromium embeds it as Type 3 glyphs (§29.7).
- **Values are formatted on the server**, in the PDF's language: `1 234,50 $` in French, `$1,234.50` in English (`NumberFormat` for fr-CA / en-CA), dates per template. Moments in the reader's time zone, with its abbreviation (§23.15 C13). Every value is HTML-escaped by the builder or the template engine.
- **Language: the user's, overridable.** A PDF is in the caller's language unless the request says `?language=fr|en` (e.g. an English invoice for an English customer, picked in the print dialog). Not the customer's language automatically.
- **A logo per company**: a PNG or JPEG, at most 500 KB, stored in the database (`company_logos`, a `MEDIUMBLOB` beside the settings row, so backups and the staging copy carry it). Uploaded and removed through the company routes (§25.2); sent to Gotenberg as a file with each page.
- **Receipts are thermal only.** No PDF receipts. The server answers a structured receipt (lines, taxes, tenders, change, header and footer texts, formatted and translated, and laid out as text in the printer's columns) and the client's main process prints it as ESC/POS (its Phase 4). Built for POS transactions (§33.15 step 4e): the till prints with `POST /pos/carts/{id}/receipts` (so reprints are recorded), the back office previews with `GET /pos/transactions/{id}/receipt`.
- **Email later**, as PDF attachments or HTML bodies, through the outbox (§18). The templates are HTML, so an HTML email reuses them.
- **Inline or download:** `Content-Disposition: inline` by default (the preview opens it), `?download=true` for `attachment`; file names like the exports (`Facture INV-000123.pdf`, `Balance de vérification 2026-12-03.pdf`).
- **Gotenberg down or slow:** `503 PDF_UNAVAILABLE` after a timeout (setting `pdf.timeout`, 30 s), logged; the rest of the server is unaffected. At most a few renders at once per instance (`pdf.maxConcurrent`), so a burst of prints doesn't stall Chromium.

### 29.2 Reports own their data

A `Report` descriptor carries the function that makes its answer, so the platform can serve it, export it and print it:

```java
Report.of("glTrialBalance", "/gl/reports/trial-balance")
    .permission(ReportService.READ)
    .param(...)...
    .data((rc, params) -> service.trialBalance(rc, params.date("from"), params.date("to"), ...));
```

`EntityEndpoints.report(routes, report)` registers `GET {path}` (the JSON) and `GET {path}/export?format=csv|xlsx|pdf`.

- `Report.data(Source)` is required. `ReportParams` parses each declared parameter by its type (blank is absent; a bad value is `400 INVALID_PARAMETER`); the report's own service still checks the permission and required values.
- The export turns the answer into JSON with the server's mapper, so it reads exactly what the route sends (decimals as strings, parsed back to BigDecimal), by the descriptor's paths.
- The writers are shared with the list export: `ExportFormat`, `ExportFile`, `ExportTable` (a format-free table: title, "label: value" lines, columns, rows with level and bold, totals) and `TableWriter` (csv, xlsx). A report's money uses its currency's decimals (`Currency.getDefaultFractionDigits`).
- GL's two reports moved to it on 2026-12-03 with their JSON unchanged.

### 29.3 The generic report and list PDF

- First page: the company's logo and name, the report's title, its parameters as "label: value" (dates formatted, an account by its number). Every page: the title and period at the top right; the company, printed at and by whom, and "Page X de Y" at the bottom, as CSS `@page` margin boxes (`@top-right`, `@bottom-left`, `@bottom-right` with `counter(page)` / `counter(pages)`). Margin boxes hold text only, so the logo is on the first page.
- The figures (`opening`, `closing`) as a block above the table; the rows with `level` as indentation and `emphasis` in bold; the totals as the last bold row **of the body** (a `<tfoot>` is repeated at the bottom of every page by Chromium); money in the report's currency (`currencyField`, §23.15 A3), right-aligned. The table header repeats on each page.
- Portrait, or landscape when the columns don't fit (the columns' widest texts above about 120 characters).
- A list PDF is the same table without figures or totals, capped lower than the xlsx (5,000 rows: a PDF is for reading and sending, not for data).

### 29.4 Documents

- A print declaration per document resource, next to its routes: `EntityEndpoints.print(routes, path, entity, permission, print)`, where `print` is a `DocumentPrint` that builds the page of one record from a `Context` (language, formats, messages, `PdfPages`, the company's header, who prints, when). It serves `GET {path}/{id}/pdf` and makes `/meta` say `can.print` on the resource (`ResourceCatalog.printable`), and each record's `_meta.can.print` whether it prints now (`RecordRules.canPrint`, §23.9).
- Templates: HTML files in the module's resources (`pdf/sales-invoice.html`), filled by **JMustache** (`com.samskivert:jmustache`, 85 KB, no dependencies, BSD-2), so a template holds no business logic and can change without touching Java. It escapes every value by default, fails on a missing key instead of printing nothing, and shares the page frame (fonts, styles, margin boxes, `companyLines`, a `watermark`) through a partial. The generic report and list pages use the same frame. Per-company templates later, as data.
- The company's print settings (legal name, address, phone, email, GST and QST numbers) and the logo: V24, §25.2.
- First documents: sales invoice and credit note, one template (title and signs differ). See §29.6 step 7.

### 29.5 Deployment and tests

- `deploy/compose.yaml`: a `gotenberg` service on the private network, never published, `mem_limit: 1g`, behind the `pdf` profile; the app reaches it at `http://gotenberg:3000` (`PDF_URL`). `compose.dev.yaml`: the same image on `127.0.0.1:3000`, so dev renders like staging (`./dev deps up` starts both).
- The staging VM moves from t4g.small to **t4g.medium (4 GB)** before Gotenberg is turned on (DEPLOYMENT.md section 9).
- Tests: the HTML builders and templates are tested without Chromium (a fake `PdfRenderer` keeps the HTML). Rendering tests call the real Gotenberg like the MySQL tests use MySQL: skipped when it isn't reachable, failing with `-Dtests.requirePdf=true`.

### 29.6 Implementation order

1. **Spike**: done 2026-12-03 (§29.7). Gotenberg is in `compose.dev.yaml`.
2. **Reports own their data** (§29.2) and get csv / xlsx export; GL moves. Done 2026-12-03.
3. **`platform/pdf`**. Done 2026-12-03:
   - `PdfRenderer` (`render(PdfDocument) -> byte[]`), `PdfDocument` (the page's HTML and its files by name; names checked, no `index.html`), `GotenbergRenderer` (the JDK's `HttpClient`, a multipart POST to `/forms/chromium/convert/html` with `preferCssPageSize`; at most `pdf.maxConcurrent` in flight, a fair semaphore waited on within `pdf.timeout`), `PdfSettings` (`PDF_URL`, `pdf.timeout` PT30S, `pdf.maxConcurrent` 2), `PdfPages` (the shared frame: `pdf/page.html`, fonts in `pdf/fonts/` with their OFL licence; `template(resource)` compiles and caches the callers' templates, partials resolved in `pdf/`), `PdfFormats` (money, numbers, long and short dates, timestamps in the reader's zone since §23.15 C13, per language).
   - **Errors:** `ErrorCategory.UNAVAILABLE` (503) and `ServiceUnavailableException`; anything that goes wrong talking to Gotenberg (down, busy past the timeout, a refusal, an answer that isn't a PDF) is `503 PDF_UNAVAILABLE`, logged with Gotenberg's status and the start of its answer, never the page.
   - **Wiring:** `ModuleHost.configurePdf(PdfSettings)` before `start()`; Main calls it, the MySQL test stack too (`PDF_URL` from `.env`). Without it (CLI commands), `PdfRenderer.unconfigured()` answers 503.
   - **Safe running texts:** the margin boxes' texts are CSS strings built by `PdfPages.cssString` (quotes and backslashes escaped; `< > & ; { }` and controls as CSS escapes), so a report title can't close the style element. Every other value goes through JMustache.
   - **Tests:** `PdfPagesTest` (the frame's HTML, escaping, fonts, logo, landscape, strict templates, formats), `GotenbergRendererTest` against a fake Gotenberg (what is sent, refusals, a non-PDF answer, the timeout, at most 2 in flight, unreachable) and against the dev container (a multi-page page with the fonts embedded as TrueType).
4. **Report PDF** (§29.3). Done 2026-12-03: `format=pdf` on every report export. `PdfExport` turns the same `ExportTable` as the xlsx into `pdf/table.html` inside the shared page; `CompanyHeaders` (a platform interface, implemented by the company module) names the company, `UserDirectory` the user; amounts in cells without their sign (the details give the currency, figures carry it); at most 5,000 rows (`TOO_MANY_ROWS` on `format`). `ExportFormat.REPORT` / `LIST` say which formats each takes; `/meta` lists csv, xlsx, pdf on reports.
5. **List PDF** (`format=pdf` on the list export). Done 2026-12-03: the same `PdfExport`, the table titled with the resource's name, details the search, "filtered" and the row count (the filter itself isn't written out yet, Status); the 5,000-row cap. A number column is right-aligned only when its rows hold numbers, so a reference shown by its title reads as text.
6. **Company print settings and logo** (V24, §25.2). Done 2026-12-04: every PDF prints the legal name and the logo.
7. **Sales invoice and credit note PDF** (§29.4), `can.print`. Done 2026-12-04:
   - `GET {path}/{id}/pdf`: the read permission, `?language=fr|en`, inline unless `?download=true`. The shared page gained `companyLines` (address, contacts, tax numbers under the name) and a `watermark` (fixed, faint, behind the content: on every page).
   - Sales: `SalesInvoicePrintService` with `pdf/sales-invoice.html` (module resources): the document as `GET` shows it (`DocumentEndpoints.read`), the bill-to frozen at posting or, on a draft, the customer's current one (`CustomersApi`); taxes printed only when not zero; `BROUILLON` / `ANNULÉE` watermarks. Labels are the fields' own (`salesInvoice.field.*`, enum labels for the title).
   - Tests: `SalesInvoicePostingMySqlTest` builds the page of a posted invoice and of a draft (title, details, company lines, watermark, the body's bill-to, lines, taxes and total, in French and English) and renders one through the route (inline and download names, `?language`, 404, 422, `can.print`).
8. **Bulk print** (§29.8). Done 2026-12-05: `POST {path}/pdf/bulk` on every printable resource, PDFBox to join the documents.
9. **Open** (Status): the receipt model for thermal printing (built with the POS 2026-12-16: `POST /pos/carts/{id}/receipts` and the back office's `GET /pos/transactions/{id}/receipt`, model and layout, §33.15 step 4e), emailing documents as PDF or HTML through the outbox (§18); writing a list PDF's filter out; timestamps in the company's time zone.

### 29.7 Spike results (2026-12-03)

Gotenberg `9.12-chromium` (Chromium 156) in `compose.dev.yaml`, a French trial balance of 2,000 rows (headings, levels, four money columns, totals), Letter, an embedded font and a logo. The pages and scripts stayed in a scratch folder.

| Render | Pages | Time (warm) | Size |
| --- | --- | --- | --- |
| 2,000 rows | 51 | 1.7 s | 365 KB |
| 15 rows (an invoice's size) | 1 | 0.33 s | 32 KB |

- **Header and footer: CSS margin boxes.** `@page { @top-right {...} @bottom-right { content: "Page " counter(page) " de " counter(pages) } }` works, in the page's own font, from the one HTML file. Gotenberg's `header.html` / `footer.html` work too, but they are separate documents: they can't use the page's fonts or files (they fell back to a system font) and take their margins as form fields. Margin boxes it is.
- **Tables:** `<thead>` repeats on every page; so does `<tfoot>`, so totals go in the body's last row. `break-inside: avoid` keeps a row whole.
- **Fonts:** the variable Noto Sans was embedded as Type 3 glyphs (larger, worse on some printers); static Regular and Bold come out as embedded TrueType subsets, and the text stays searchable (`pdftotext` reads accents, « », the narrow no-break spaces of `1 234,50 $`).
- **Memory:** about 150 MB idle; about 460 MB at the peak of the 51-page render. With `--chromium-max-concurrency=2`, give the container a 1 GB limit on staging (t4g.medium).
- **Locked down:** Chromium may load only the request's own files (`--chromium-deny-list=^(?!file:///tmp/).*`), JavaScript is off, and `downloadFrom`, webhooks and the PDF-manipulation routes are disabled; at most 2 renders at once and 20 queued.
- **Request size:** the two fonts (1.25 MB) travel with every request. Fine on the private network; Gotenberg has no asset cache. Subsetting the fonts to Latin would cut it to about 100 KB if it ever matters.
- **Template engine:** JMustache 1.17 (released 2026-12-03). Mustache.java's last release is from July 2024; JTE and Pebble put logic in templates and JTE needs a compile step.
- Not tried: landscape (`@page { size: Letter landscape }`, standard CSS) and the invoice layout, both in their own steps.

### 29.8 Bulk print

Several selected documents in one PDF, to print or send at once (§23.15 B8). Done 2026-12-05.

- **Route:** `EntityEndpoints.print(...)` also registers `POST {path}/pdf/bulk` for the same `DocumentPrint` and read permission, so every printable resource has it. Body `{"ids": [...], "language"?: "fr" | "en"}` (ids checked as for bulk actions: `BulkActions.ids`), `?download=true` as for one document. `/meta` says `printBulk: {path, max}` on the resource (null when it doesn't print). `ResourceAction` refuses a record action suffix of `/pdf`, whose bulk path would be this one.
- **Each document on its own, then joined.** One HTML of several documents would number its pages across all of them ("Page 7 de 30") and couldn't change the running texts per document, so each is rendered as `GET {path}/{id}/pdf` renders it, then `platform/pdf/PdfMerger` joins them in the order sent. **In the JVM with Apache PDFBox** (`org.apache.pdfbox:pdfbox` 3.0.8, Apache 2.0, about 3 MB with fontbox and pdfbox-io; it brings commons-logging, which finds SLF4J on its own): the Gotenberg image is Chromium only (no PDF engines) and its PDF-manipulation routes stay off (§29.7), and a merge of a few dozen short documents takes milliseconds in memory.
- **One after the other**, never in parallel: a bulk print holds at most one of the instance's `pdf.maxConcurrent` slots, so single prints keep working while it runs. About 0.3 s per invoice on the dev machine, more on the t4g VM, hence `EntityEndpoints.MAX_PRINT_IDS` = 30 (`422 TOO_MANY_IDS`, `params.max`).
- **What can't be printed is left out**, not the whole print: a document the print refuses as not found, forbidden, in conflict or invalid (gone since the list loaded, another company's) is skipped and named in `X-Skipped-Ids: 13:NOT_FOUND, 14:NOT_FOUND` (exposed by CORS). None left: `404 NOTHING_TO_PRINT`, with the same header. A renderer outage (`503 PDF_UNAVAILABLE`) or a bug (500) fails the whole print: rendering is outside the skip.
- **File name:** one document printed keeps its own (`Facture INV-000123.pdf`); several are the resource's name and the day (`Factures de vente 2026-12-05.pdf`).
- **Pages that aren't records** (since 2026-12-19, customer statements, §33.15 step 7b2): a module's own route builds `EntityEndpoints.PrintJob`s (a language and a page each) and `sendPrinted` renders and joins them the same way, one after the other; the module checks the permission and caps the count. A paged print sends `X-Next-Offset` (exposed by CORS) while more follow.
- **Tests:** `PdfMergerTest` (order and pages kept, one document as is, a non-PDF a bug), `BulkPrintRoutesTest` (a fake renderer making real PDFs: order, repeats, skipped ids and the header, 404, 503 and 500 failing whole, refusals before printing, `/meta`), and `SalesInvoicePostingMySqlTest` through the real Gotenberg (two invoices in one PDF, the draft second, a missing id skipped).

---

## 30. Inventory

_Status: designed 2026-12-05; step 1 built 2026-12-05 (V28: product fields, sites, locations); step 2 built 2026-12-05 (V29: the ledger, balances, `InventoryApi.post`); step 3 built 2026-12-05 (V30: the setup, the inventory journal, GL postings); step 4 built 2026-12-05 (availability and the ETA, no migration). How to call it: docs/API_GUIDE.md §5. Decided with the user 2026-12-05: retail with a few stores and one or more warehouses; a store holds several locations (stock, floor models, defective); negative stock allowed with a warning; cost per (product, location); reservations from the start; inventory before the POS, with sites and locations designed together with the POS stores (§23.15 E)._

The quantities and costs of stock: where each product is, how much of it is promised, when more arrives, and what it cost. Module `modules/inventory`, publishing `InventoryApi` (from step 2).

```
modules/inventory/
├── InventoryModule.java      ERPModule ("inventory"), after gl, before sales in AllModules. Permissions, routes
├── Site.java                 DEF on sites; SiteKind STORE / WAREHOUSE
├── Location.java             DEF on locations; LocationPurpose, NegativeStockPolicy
├── ProductSite.java          DEF on product_sites: replenishment, lead time, restock date per (product, site)
├── SiteService.java          RecordRules: address, the default location is an enabled one of the site, no delete in use
├── LocationService.java      RecordRules: defaults by purpose, never-sellable purposes, a site's default kept
├── ProductSiteService.java   RecordRules: inventory products only, one per site, transfers from another site, no loops
├── ReplenishmentChain.java   pure: whether a product's transfers would loop
├── InventoryRepository.java  a location's site, whether a site is in use, a location a default, a product's transfers;
│                             sites, stock per site, product sites (availability)
├── InventoryApi.java         public: post(...) movements, availability(...); their requests and answers
├── InventoryApiService.java  implements InventoryApi: posting to InventoryPostingService, availability to AvailabilityService
├── InventoryPostingService.java  checks, locks in (product, location) order, costs, writes
├── Costing.java              pure: the moving average of one (product, location), stock below zero included
├── LedgerRepository.java     entries, value entries, balances; whether a product or location has moved stock
├── InventorySetup.java, InventoryCategoryAccount.java   DEFs: the setup document and its lines (§30.9)
├── InventorySetupService.java    DocumentRules: one per company, postable accounts, types warned
├── InventoryJournal.java, InventoryJournalLine.java     DEFs; JournalStatus, JournalLineType
├── InventoryJournalService.java  DocumentRules: line checks, negative stock warnings while editing
├── InventoryJournalPostingService.java  posts a journal: accounts, number, InventoryApi.post, one GL entry;
│                                        POST /inventory/journals/{id}/post through DocumentEndpoints.posting
├── StockJournalEntry.java    pure: posted costs to GL lines, merged per account
├── InventoryJournalRepository.java      the setup's accounts, journals as posting reads and writes them
├── AvailabilityService.java  per product and site: on hand, reserved, available, the ETA of what isn't
├── AvailabilityController.java          GET /inventory/availability
├── EtaPlanner.java           pure: the ETA of one product at one site from its product sites (§30.6)
└── operations/               FindLocation, SiteInUse, IsDefaultLocation, ProductSiteExists, FindTransferSources,
                              FindPostingLocations, FindEntryCost, LockBalance, WriteMovement, ProductHasEntries,
                              ProductInUse, LocationHasEntries, FindCompanyPolicy, FindOnHand, LinkJournalEntry,
                              FindSetupId, LoadPostingSetup, LockJournal, MarkJournalPosted, LoadAvailability
```

`AddressRules` (Canadian provinces and postal codes) moved from customers to `modules/common` for sites to share. Sales (§28), the POS and later purchasing move stock through that API, in their own transaction, as they post to the GL (§22.7).

### 30.1 Decisions this design rests on

- **A ledger, plus balances kept beside it.** `inventory_entries` is append-only: one row per movement, never updated or deleted; a mistake is corrected by a reversing entry, as in the GL. `inventory_balances` holds one row per (product, location) with what availability reads (on hand, reserved, average cost), updated in the same transaction as the entries it sums. The ledger is the truth: the balances can be rebuilt from it (a repair job, and a test that compares the two).
- **Quantity and value apart.** `inventory_entries` says what moved; `inventory_value_entries` says what it cost, in the base currency, one or more per quantity entry. A later cost (a vendor invoice above the PO price, freight, a write-down of a defective item, a cost adjustment after negative stock) is a new value entry, never an edit. This is what keeps FIFO and landed costs possible later.
- **Sites and locations, two levels.** A site is a store or a warehouse (the POS store is a site, §23.15 E). A location belongs to one site: its stock room, its floor, its defective shelf. Every quantity lives at a location; availability is summed per site over the locations that are sellable.
- **Only inventory products have stock.** `products.type`: `INVENTORY`, `NON_INVENTORY` (bought and sold, never counted), `SERVICE`. Every existing product becomes `INVENTORY`; the user changes the others.
- **Negative stock: allowed with a warning by default.** A policy per company (`ALLOW`, `WARN`, `BLOCK`), which a location may override (a defective location blocks). At the POS the item is in the cashier's hand, so the count is what is wrong: refusing the sale wouldn't fix it.
- **Moving average cost per (product, location)**, in the base currency. `products.costing_method` exists (`AVERAGE` only, `FIFO` later) so the choice is stored per product from the start. A move between locations carries the source location's average, so the cost stays consistent however the store splits its shelves.
- **The average follows the posting order**, not the posting date: an entry backdated into an open period doesn't recompute the averages of entries after it. Simple and predictable; the price is that a backdated receipt costs later sales at the average of the moment they were posted.
- **Perpetual inventory in the GL.** Every posting that moves value posts its entry through `GeneralLedgerApi.post` in the same transaction: a sale debits COGS and credits inventory, an adjustment debits or credits inventory against an adjustment account. Accounts come from an inventory setup with per-category overrides, as sales does (§28.6).
- **Reservations from the start**, against a location, by any source document (sales order, POS hold or layaway, transfer). Posting the source consumes its reservation in the same transaction.
- **Quantities in the product's base unit**, `DECIMAL(19, 4)` (as invoice quantities, §28.3). A document line in another unit converts at the line, with the ratio it keeps (§33.17: sales lines since §33.15 step 6b, journal lines since 6c).
- **Unit costs at 6 decimals** (`DECIMAL(19, 6)`), against the V1 convention of 4: a pack of 1,000 screws at 12.35 is 0.01235 each. Amounts stay `DECIMAL(19, 4)`, rounded when posted.

### 30.2 Products (additions to `products`)

| Field | Rules |
| --- | --- |
| `type` | `INVENTORY`, `NON_INVENTORY`, `SERVICE`; `INVENTORY` for existing rows. May not change once the product has inventory entries (`422 type: LOCKED`, and `type` in `_meta.locked`, as an account with postings keeps its type) |
| `costingMethod` | `AVERAGE` (only value for now) |
| `unitCost` | the fallback cost, base currency, 6 decimals: what a sale costs at a location that never had stock. Defaults to the last receipt's cost once purchasing exists |

Lead times and restock dates are **not** on the product: they differ from one site to another. They are per (product, site), with how the product is replenished there (§30.13).

### 30.3 Sites and locations

`sites`: `code`, `name`, `kind` (`STORE`, `WAREHOUSE`), address, `default_location_id` (where a sale or receipt at this site goes when the line names no location), standard columns.

`locations`: `site_id`, `code` (unique in the company, so a code alone names a place), `name`, `purpose` (`STOCK`, `DISPLAY`, `DEFECTIVE`, `RECEIVING`, `IN_TRANSIT`; `HOLD` planned 2026-12-14, below), `is_sellable` (counts in the site's availability), `negative_policy` (null: the company's), standard columns.

- Defaults by purpose: `STOCK` and `DISPLAY` sellable, `DEFECTIVE` and `IN_TRANSIT` not, `DEFECTIVE` blocks negative stock. The user may change them.
- **Hold** (planned 2026-12-14, with transfers, step 7): a store's `HOLD` location keeps what was set aside for customer orders and layaways (§33.8, §33.9): not sellable, blocks negative stock. Transfers for a customer order are received into it, and the order's sales order posts out of it at the transfer's cost (§30.7). A store gets one when its first such transfer needs it.
- **In transit** (step 7, not in V28): one `IN_TRANSIT` location per company, under no site (`site_id` NULL, the one exception), created when the first transfer between sites needs it. A transfer between sites ships into it and receives out of it, so stock on the road is neither on two shelves nor nowhere, and the destination sees it as incoming (§30.6).
- A floor model moved to `DISPLAY`, or a returned item moved to `DEFECTIVE`, is a transfer between two locations of the site (§30.8), carrying its cost.

### 30.4 The ledger and the balances

`inventory_entries`:

| Column | Holds |
| --- | --- |
| `id` | the posting order (the average follows it, §30.1) |
| `product_id`, `location_id` | where |
| `entry_type` | `OPENING`, `POSITIVE_ADJ`, `NEGATIVE_ADJ`, `COUNT`, `SALE`, `SALE_RETURN`, `TRANSFER_OUT`, `TRANSFER_IN`, later `PURCHASE_RECEIPT`, `PURCHASE_RETURN` |
| `quantity` | signed, base unit |
| `posting_date` | the document's date, in an open GL period |
| `source_type`, `source_id`, `source_no`, `source_line_id` | the document, as GL entries name theirs |
| `applies_to_entry_id` | a return or a reversal: the entry it undoes (its cost is reused, §30.7) |
| `costed_while_negative` | the entry took stock below zero and was costed at an estimate (§30.7) |
| `lot_no`, `serial_no` | nullable, unused until tracking (§30.12) |
| `created_at`, `created_by` | no update columns: the row never changes |

`inventory_value_entries`: `entry_id`, `kind` (`DIRECT`, `ADJUSTMENT` (§30.7, stock below zero), later `REVALUATION` and `LANDED`), `cost_amount` (base currency, signed, rounded), `posting_date`, `journal_entry_id`.

`inventory_balances`: (`product_id`, `location_id`) unique, `on_hand`, `reserved` (the sum of the reservations there, §30.5), `value` (the sum of its value entries), `average_cost` (`value / on_hand` while `on_hand` isn't zero; the last one kept at zero; null: never had stock), `version`. A check keeps `value` at zero when `on_hand` is.

**Posting a movement** (`InventoryApi.post`, inside the caller's transaction):

1. Lock the balance rows involved with `SELECT ... FOR UPDATE`, **in (product, location) order**, so two documents sharing products never deadlock. An existing row is locked by that plain locking read on its unique key (a record lock); only a missing row is created first (`INSERT ... ON DUPLICATE KEY UPDATE` with no change), since that statement on an existing row takes next-key locks and deadlocked postings sharing products (found 2026-12-23).
2. Check the negative policy per row: `BLOCK` is `409 INSUFFICIENT_STOCK` (params: product, location, on hand, asked); `WARN` is a warning the caller returns; `ALLOW` is silent.
3. Cost each outgoing quantity (§30.7), write the entries and their value entries, update the balances. A movement for a reserved line gives up that line's reservation there (§30.5).
4. Return the cost per line, so the caller can put COGS in its own journal entry (§30.9).

**No entry application** (decided with the user 2026-12-23): entries don't track what is left of them, and nothing points at a single receipt. Built first as step 9a1 (remaining quantities, applications between entries, the open entries' ids on the balance), then dropped before release with per-receipt reservations (§30.5): it served only them, and its locking needed a JSON list of ids on every balance. Lots, serial numbers and expiry dates (§30.12) would bring it back, with a reason.

### 30.5 Availability and reservations

Per (product, location): `available = on_hand - reserved`. Per site: the sum over its sellable locations. Per company: the sum over sites.

**Documents say what they want; a job decides what they hold** (decided with the user 2026-12-23, after building and dropping reservations against single receipts). A demand line may hold several reservations, one per supply: stock on hand at its location now, later a transfer or a purchase order on its way.

`inventory_demands` (one row per document line wanting stock): the **demand** (`demand_type`, `demand_id`, `demand_no`, `demand_line_id`: a sales order line, later a transfer's shipping line), `product_id`, `location_id`, `quantity` (what it still wants, above zero; a line wanting nothing has no row), `ordered_at` (the order's date: its priority), `status` (`PENDING`, `RESERVED`, `BACKORDERED`), `allocated_at`.

`inventory_reservations` (what a line holds of one supply): the demand line, `product_id`, `location_id`, the **supply** (`supply_type`: `ON_HAND`, whose `supply_id` is the location's id; later `TRANSFER_LINE`, `PURCHASE_LINE`), `quantity` (above zero: a reservation holding nothing is deleted). Current state only, no history.

- **A document writes its demand** (`InventoryApi.demand`) as it is saved: every line that should hold stock, with what it still wants. A new line, or one whose product, location or quantity changed, is `PENDING`. Nothing is reserved there and then (decided with the user: the till shows "waiting" and the cashier looks again a few seconds later when stock is low). `release` is a demand with no lines. `demandLines` gives each line's quantity, what it holds, its backorder and its status.
- **The allocation job** (`inventory.reservations.allocate`, every minute, the scheduler's minimum; §17 guarantees one run at a time across instances) goes over every (product, location) with demand or reservations, one transaction each:
  1. a line holds at most what it wants, and a reservation whose line is gone holds nothing;
  2. when the lines hold more than is on hand (a sale took reserved stock), **the newest orders give theirs up first**;
  3. what nobody holds goes to the lines wanting more, **oldest order first** (`ordered_at`, then the row). **Free stock only** (decided with the user): a line never takes what another holds, so a customer told "reserved" stays reserved;
  4. each line decided is `RESERVED` or `BACKORDERED`; what it wants beyond what it holds is its **backorder**, kept by the document (short of stock is no refusal). A backordered line gets what comes in at a later run.
- **Posting** a reserved line (`Movement.reservedFor`, outgoing only, else `NOT_OUTGOING`) gives up that line's reservation at the location by what it took, at most what it holds, in the posting's transaction; the document then says what the line still wants. A posting with no reservation (a cash and carry sale) **may take reserved stock** (decided 2026-12-23: the customer at the till holds the item): when it leaves less on hand than the orders hold there, the result carries a `RESERVED_STOCK_TAKEN` warning (the movement, the quantity). It names no order, since which order loses it is the job's to decide (the newest).
- **Who writes what, and the locks.** A document writes only its own demand rows, under its own document's lock; it finds them by a plain read in its transaction (what it wrote) and one through the autonomous pool (what others committed after its snapshot). The reservations and the balance's `reserved` are written only by holders of the balance's lock: the job and postings, so `reserved` is always the sum of the reservations there. The job takes the balance's lock first, then the demand lines there **with `FOR UPDATE SKIP LOCKED`**: a line whose document is being saved is left as it is (its stock stays held) until the next run, so the job never waits for a document, and a document never waits for more than one (product, location) of the job's. No JSON lists of ids, no locking read over a range anyone else inserts into: only the job inserts reservations.
- **Receiving** a supply (later): its reservations move to `ON_HAND` at the receiving location.
- A demand line at a disabled location can't be added or changed (`LOCATION_DISABLED`); one already there may stay or go.
- No expiry for now: POS holds are left for later (§33.15).
- Which documents reserve (redesigned 2026-12-14, §33.8): sales orders (one source location each, so each line reserves there), transfer orders (shipping side; on receipt into a `HOLD` location the reservation moves to the sales order line waiting for it, as above), POS holds. A layaway or a customer order reserves through its sales orders and transfers, never on its own. Draft sales invoices do not reserve.

`GET /inventory/availability?productIds=...&siteId=...` (and the same as an `InventoryApi` call for the POS and the FactBoxes): per product and site, on hand, reserved, available, incoming, and the ETA (§30.6) when available is below what was asked (`quantity`, default 1).

### 30.6 ETA of an unavailable product

Per product and site, from the best source that exists, said in the answer (`source`: `SUPPLY`, `TRANSFER`, `MANUAL`, `LEAD_TIME`, or none). Everything the ETA reads about a product at a site is on its product site (§30.13); a product with no row at a site has no lead time there.

1. **Projected balance** (once transfers and purchasing exist). Start from what is available at the site today; in date order, add each incoming supply (a PO line's expected receipt date, a transfer in transit's expected arrival) and subtract each dated demand (open sales order lines, reservations against supply). The ETA for quantity Q is the first date from which the running balance stays at or above Q. A supply whose date is already past and not received counts as arriving on the work date plus its lead time, not as today: late supply pushes the ETA out instead of promising stock that isn't there. The answer names the supply (`PO-001042`).
2. **Manual**: the product site's `expectedRestockDate`, when set and not past.
3. **Replenishment** from the product site:
   - `PURCHASE`: work date (§23.15 C13) plus `leadTimeDays`.
   - `TRANSFER` from site S: when S has Q available, work date plus `leadTimeDays` (the trip); otherwise S's own ETA for Q (this same procedure, at S) plus `leadTimeDays`. The answer says so (`source: TRANSFER`, the site it comes from). The chain ends at a site that buys: loops are refused when the rows are saved (§30.13).
   - No `leadTimeDays`: no ETA from this step.

Before purchasing, only 2 and 3 exist, plus transfers in transit once step 7 of §30.11 is built. The projection is computed when asked (a few small tables per product), not stored.

### 30.7 Costing (moving average)

- **Incoming** (opening, positive adjustment, count gain, transfer in, later receipt) at its own cost: the cost entered on the journal line, the source location's average for a transfer, the receipt's cost. The new average is `(value + cost) / (on_hand + quantity)`.
- **Outgoing** (sale, negative adjustment, count loss, transfer out) at the location's `average_cost`; at a location that never had stock, at `products.unitCost`; with neither, `409 NO_COST` (the user sets a fallback cost; a sale is never costed at zero silently).
- **Returns** (a credit note linked to its invoice, a reversal): at the cost of the entry they undo (`applies_to_entry_id`), not today's average, so a return nets the sale to zero. An unlinked return comes in at the current average.
- **Stock below zero**: the outgoing entry is costed at the average or fallback as above (the part still on hand at what value is left) and marked `costed_while_negative`. The hole has a value too: negative, at what it was sold at. Stock coming in to fill it clears that value exactly, and the difference between what the hole was valued at and what the filling stock cost is an `ADJUSTMENT` value entry on the incoming entry (signed: below zero when the stock cost more than it was sold at), which goes to COGS (§30.9). So the average isn't skewed by sales costed at an estimate, the balance always equals its value entries, and zero stock is at zero value. Decided while building step 2 (2026-12-05): "its cost enters the average as is" would have left a value at zero quantity. The marked entries stay for a finer cost adjustment per sale (§30.12).
- **Rounding**: each value entry is `round(quantity x unit cost)` in the base currency (half up); the average keeps 6 decimals. When an outgoing movement empties the location exactly, it takes the remaining `value` rather than `quantity x average`, so a balance at zero quantity is at zero value; while stock is left, an outgoing movement never takes more than the value left (rounding each sale up can't value stock below zero).
- **Out of a `HOLD` location** (planned 2026-12-14, with transfers, step 7): a sales order line posting out of the pickup store's `HOLD` location names the transfer-in entry it takes (`cost_from_entry_id`, from the reservation that moved with it) and leaves at that entry's cost, at most its quantity less what was already taken from it, not at the location's average. So a sale sourced at a warehouse and picked up at a store is costed at the warehouse's cost, and goods set aside for different orders don't blend. The balance's value and average follow from what is left, as after a return.
- **Write-down**: moving an item to `DEFECTIVE` keeps its cost; a separate revaluation (a value entry with no quantity, an inventory journal line of type `REVALUATION`) writes it down.

### 30.8 Documents

All of them are documents on the platform as built (`DocumentEndpoints`, §23.8), drafts then `post`, numbered from their own series (§21), with a `post` action and permission, as sales (§28.1):

1. **Inventory journal** (`inventory.journal`, `IJ-{SEQ:6}`): lines of product, location, quantity (signed), unit cost (incoming lines), type (`OPENING`, `ADJUSTMENT`, `REVALUATION`), reason code. Opening balances and corrections.
2. **Physical count** (`inventory.count`, `PC-{SEQ:6}`): for a site or location and a product filter, `snapshot` fills each line's expected quantity; the counter enters counted quantities; posting writes the differences as `COUNT` entries at the average. Movements posted between the snapshot and the posting are taken into account (the expected quantity is recomputed at posting from the ledger up to the snapshot's entry id plus what moved since).
3. **Transfer order** (`inventory.transfer`, `TR-{SEQ:6}`): from location, to location. Within a site, `post` moves it at once. Between sites, `ship` moves it into `IN_TRANSIT` with an expected arrival date, `receive` moves it out at the destination; a short receipt leaves the rest in transit. Made in the back office, or by a customer order (§33.8), whose number it then carries. Fully received (or closed), it moves to `posted_transfer_orders` (§35.9).
4. **Sales invoices and credit notes** (§28): **one location per invoice** (decided with the user 2026-12-14, replacing a site on the header and a location per line): the header's `locationId`, from which every `INVENTORY` line leaves (or, on a credit note, to which it comes back). Invoices will mostly come from sales orders (§33.8), each of one source location, so a sales order's location is its invoice's (the pickup store's `HOLD` location when a transfer brought the goods there). A new invoice takes the sales setup's default location. Posting moves the stock and adds COGS to the invoice's journal entry (§30.9). As built: §30.11 step 6.
5. **POS sales**: cash and carry posts an invoice at the register's store, its default location (§33.4); orders go through sales orders (§33.8).
6. **Purchase receipts**: with purchasing (§30.12).

### 30.9 GL

`inventory_setup` (one live row per company, as `sales_setup`) with per-category overrides: inventory account, COGS account, adjustment account (gains and losses, write-downs); later goods-received-not-invoiced and purchase price variance.

| Movement | Debit | Credit |
| --- | --- | --- |
| Sale | COGS | Inventory |
| Sale return | Inventory | COGS |
| Opening balance | Inventory | an opening balance equity account named on the journal |
| Positive adjustment, count gain | Inventory | Adjustment |
| Negative adjustment, count loss, write-down | Adjustment | Inventory |
| Transfer | nothing (same account), unless the categories' accounts differ by site later |

- A sales invoice posts **one** journal entry: its revenue and tax lines (§28.5) plus COGS and inventory lines. Sales asks `InventoryApi.post` for the costs, then builds the entry. Missing accounts are `409 INVENTORY_SETUP_INCOMPLETE` before any number is taken.
- The site can be a GL dimension (§22) on the lines, so the trial balance can be read per store. Optional; decided when a report needs it.

### 30.10 Tables

| Table | Holds |
| --- | --- |
| `products` | `type`, `costing_method`, `unit_cost` (§30.2) |
| `product_sites` | §30.13; one live row per (product, site) (`live_key`) |
| `sites`, `locations` | §30.3; unique (company, code), (site, code) |
| `inventory_entries`, `inventory_value_entries` | §30.4; index (product, location, id), (source_type, source_id) |
| `inventory_balances` | §30.4; unique (product, location) |
| `inventory_reservations` | §30.5; index (product, location, status), (source_type, source_id) |
| `inventory_setup`, `inventory_category_accounts` | §30.9 |
| journals, counts, transfers | header and lines each, §30.8 |
| `sales_invoices.site_id`, `sales_invoice_lines.location_id` | §30.8 point 4 |

### 30.11 Implementation order

1. Products: `type`, `costingMethod`, `unitCost`. Sites, locations, products by site (§30.13). Designed together with the POS stores, which point at a site. **Done 2026-12-05 (V28).**

   **As built (step 1):**
   - Products (items module): `type` (`INVENTORY` default, also for every existing product), `costingMethod` (`AVERAGE`), `unitCost` (`DECIMAL(19, 6)`, base currency, `money()` hint, scale 6). A page section `inventory`; `ItemsApi.ProductInfo` gained `type` (a code, with `isInventory()`). `type` in the list columns. Lead time and restock date were first put on the product, then moved per site before merging (decided with the user 2026-12-05: strictly per site, no product-level fallback). Step 2 keeps `type` once the product has stock (`422 type: LOCKED`).
   - Sites and locations on the generic routes, `/inventory/sites` and `/inventory/locations`, permissions `inventory.site.*` and `inventory.location.*` (`declareEntity`). Codes required, unique among the company's live rows (§35.5), immutable. The site's page lists its locations; the location's page has sections `general` and `stock`.
   - **Default location** (`SiteService.validateWrite`): an enabled live location of the site itself (`LOCATION_OF_ANOTHER_SITE`, `LOCATION_DISABLED`; another company's is the generic `INVALID_REFERENCE`). So a new site can't name one: create the site, then its locations, then set it. The location can then be neither disabled (`DEFAULT_LOCATION` on `isEnabled`) nor deleted (`409 RECORD_LOCKED`). Nothing requires a site to have a default yet: sales and the POS will refuse a site without one when they need it.
   - **Purposes** (`LocationService`): a create that leaves `isSellable` out gets `true` for `STOCK` and `DISPLAY`, `false` otherwise (`assignOnCreate`); one that leaves `negativePolicy` out (or null) on a `DEFECTIVE` location gets `BLOCK`. `DEFECTIVE` and `RECEIVING` are never sellable (`PURPOSE_NOT_SELLABLE`, checked on the merged row, so a PATCH of `purpose` alone is checked too); `chk_locations_sellable_purpose` is the backstop. `GET /new` gives `STOCK` and sellable, so a form that switches to `DEFECTIVE` must clear the box.
   - `siteId` is immutable: stock held at a location stays in its site. A site with live locations, or a live product site at it or from it, can't be deleted.
   - Products by site: §30.13, as built.
   - Platform fix on the way: `FieldType.LONG` and `BOOLEAN` bound a null with `setLong` / `setBoolean`, so a PATCH clearing an optional id (`defaultLocationId`, `replenishedFromSiteId`) was a 500 (NullPointerException). They now bind SQL NULL.
   - The company's own negative stock policy (what a null `negativePolicy` means) arrives with the inventory setup (step 3); until then nothing reads it.
   - Tests: `SiteLocationRoutesMySqlTest` (defaults, codes per company, Canadian addresses on create and merged on update, the default location's rules both ways and clearing it, purposes and their defaults, deletes, readers, another company, `/meta`), `ProductSiteRoutesMySqlTest` and `ReplenishmentChainTest` (§30.13), `ItemWriteRoutesMySqlTest` (the product fields, their defaults and limits).
2. The ledger, value entries and balances, `InventoryApi.post` (locking order, negative policy, average cost, returns at their original cost). Tests: random sequences of movements against a ledger-only reference (balances equal the ledger's sums, value at zero when quantity is), two postings at once on shared products (no deadlock, no lost update). **Done 2026-12-05 (V29).**

   **As built (step 2):**
   - `InventoryApi.post(uow, rc, PostingRequest)`: a date, a source (type, id, number), movements (`EntryType`, product, location, signed quantity, an incoming unit cost, `appliesToEntryId` for a return, the source line). No HTTP route: stock moves through the documents that call it (the inventory journal from step 3). Returns per movement the entry id, the cost (signed, rounded) and the adjustment, plus `NEGATIVE_STOCK` warnings.
   - Order: the request's shape (`movements[i].quantity`: `ZERO`, `MUST_BE_POSITIVE` / `MUST_BE_NEGATIVE` by type, `COUNT` either, 4 decimals; `unitCost` incoming only (`NOT_INCOMING`), 0 or more, 6 decimals); live INVENTORY products of the company (`NOT_FOUND`, `NOT_AN_INVENTORY_PRODUCT`), enabled live locations of the company (`NOT_FOUND`, `LOCATION_DISABLED`), returns (`appliesToEntryId`: `NOT_FOUND`, `ANOTHER_PRODUCT`, `NOT_OUTGOING`; `quantity`: `MORE_THAN_ENTRY`), all as one 422; then the balances, created and locked in (product, location) order; then every movement costed in order (`Costing`, pure), with `409 NO_COST` and `409 INSUFFICIENT_STOCK` (params `product`, `location`, `onHand`, `quantity`) before anything is written; then the rows.
   - Incoming cost: the movement's unit cost, else the entry it brings back (all of it: exactly its cost; part: its share), else the location's average, else the product's `unitCost`, else `NO_COST`. Outgoing: the average; beyond what is on hand, the average or the fallback.
   - Negative policy: the location's; a location with none follows the company's (the inventory setup, step 3; `WARN` without one).
   - `ItemsApi.addUsageCheck` / `addStockCheck` (as customers', §26.4): a product with entries or a live product site can't be deleted (`409 RECORD_LOCKED`), one with entries keeps its `type` (`422 type: LOCKED`). A location with entries can't be deleted. `ItemsApi.ProductInfo` gained `unitCost`. `InventoryModule` takes a `Clock`.
   - Tests: `CostingTest` (the cases, and 20,000 random movements checking value = the sum of the value entries, zero at zero, never below zero with stock left), `InventoryPostingMySqlTest` (costs, emptying, the fallback, returns, below zero with each policy and the adjustment, a refused posting writes nothing, products and locations kept, random postings with the balances compared to the ledger in SQL, two writers on the same products in opposite orders).
3. Inventory setup and the inventory journal, posting to the GL. Opening balances become possible here. **Done 2026-12-05 (V30).**

   **As built (step 3):**
   - **Setup** at `/inventory/setup`, a document as the sales setup (§28.6): `inventoryAccountId`, `cogsAccountId`, `adjustmentAccountId`, `openingAccountId` (the opening balance account is on the setup, not named on each journal as first planned: one less field to fill, and a company has one), `negativePolicy` (`WARN` by default); lines `categoryAccounts` (`productCategoryId` and each of the three accounts, each optional: empty is the setup's). `409 INVENTORY_SETUP_EXISTS`; `HEADING_ACCOUNT`, `ACCOUNT_DISABLED`, `DUPLICATE_CATEGORY`; warnings `WRONG_ACCOUNT_TYPE` (inventory `ASSET`, COGS and adjustments `EXPENSE`, opening `EQUITY`) and `NOT_A_CONTROL_ACCOUNT` (an inventory account open to manual entries). Permissions `inventory.setup.*`.
   - **The company's policy**: `InventoryApi.post` reads the setup's `negativePolicy` for a location with none of its own (`WARN` without a setup).
   - **Journal** at `/inventory/journals` (`inventory.journal.*`, `inventory.journal.post`; series `IJ-{SEQ:6}`, gapless): header `postingDate` (the work date by default), `description`; lines `lineType` (`OPENING`, `ADJUSTMENT`), `productId`, `locationId`, `quantity` (signed), `unitCost` (incoming only), `reasonCode`; since §33.15 step 6c `unitOfMeasureId` (any unit of the product, the stock unit by default), `quantity` and `unitCost` in it. Save checks: `NO_LINES`, `NOT_AN_INVENTORY_PRODUCT`, `LOCATION_DISABLED`, `ZERO`, `MUST_BE_POSITIVE` (an opening line), `NOT_INCOMING`; another company's product or location is the generic `INVALID_REFERENCE`. `calculate` warns `NEGATIVE_STOCK` / `INSUFFICIENT_STOCK` on a line that would take stock below zero as things stand. `REVALUATION` lines are not built (a value entry with no quantity, §30.12).
   - **Posting** (`InventoryJournalPostingService`, one transaction): lock, `ALREADY_POSTED` / `VERSION_CONFLICT` (with `current`), the accounts per line (`409 INVENTORY_SETUP_INCOMPLETE` naming them, before the number), the number, `InventoryApi.post` (its `movements[i]` errors reported as `lines[i]`), one GL entry built by `StockJournalEntry` (each line's cost: inventory against the opening or adjustment account; an adjustment amount: inventory against COGS, which is checked only then), `InventoryApi.recordJournalEntry` on the value entries, then the header (`journalNo`, `totalValue`, `journalEntryId`) and each line's `amount` and `entryId`, audited `POSTED`. A journal that moved no value posts no GL entry. `JOURNAL_ENTRY_REFUSED` as sales. The `post` action, `.../post/bulk`, and the GL entry's source opening the journal (`crud.source`).
   - Shared French texts `ALREADY_POSTED` and `JOURNAL_ENTRY_REFUSED` now speak of "the document", not "the invoice".
   - Tests: `InventoryJournalMySqlTest` (opening balances by category and their entry, adjustments both ways, the fill of stock sold below zero to COGS, no entry at no cost, the company's policy blocking and the warnings while editing, the draft's refusals, a posted journal locked and the post permission, the setup's rules and warnings, a company without a setup).
4. Availability endpoint and `InventoryApi.availability`, with the ETA from the manual date and the lead time. The POS can start calling this. **Done 2026-12-05 (no migration).**

   **As built (step 4):**
   - `GET /inventory/availability?productIds=12,15[&siteId=2][&quantity=3]` (`inventory.availability.read`; `productIds` comma-separated or repeated, at most 200; `quantity` default 1, asked of each product): `{"workDate", "data": [...]}`, one row per product (the request's order) and site (by code): `productId`, `productNo`, `siteId`, `siteCode`, `quantity`, `onHand`, `reserved`, `available`, `incoming`, `isAvailable`, `eta` (`date`, `source`, `fromSiteId`, `fromSiteCode`; null when available, or when nothing says). Without `siteId`, every enabled site; a disabled site is answered when asked for.
   - `InventoryApi.availability(uow, rc, AvailabilityRequest.at(siteId).product(id, quantity)...)`: the same answer with a quantity per product (a POS cart), no permission checked, errors as `products[i].productId` / `products[i].quantity`.
   - A site's stock: the sums of `inventory_balances` over its **enabled, sellable, live** locations (a defective shelf and a disabled location don't count). `available = onHand - reserved`, below zero when stock was sold below zero. `incoming` is 0 until transfers (step 7) and purchasing exist; `reserved` is 0 until step 5 writes it.
   - The ETA (`EtaPlanner`, pure): the product site's `expectedRestockDate` when not before the work date (`MANUAL`); else its `leadTimeDays`: a `PURCHASE` is the work date plus it (`LEAD_TIME`), a `TRANSFER` from site S the work date plus the trip when S has the quantity available, else S's own ETA (the same rules at S) plus the trip (`TRANSFER`, naming S). No product site, no lead time and no date: no ETA. A loop stored by hand ends the walk. `SUPPLY` is declared for the projected balance (§30.6 point 1), not produced yet.
   - Refusals (422): `productIds` / `products` `REQUIRED`, `TOO_MANY`; a product `DUPLICATE_PRODUCT`, `NOT_FOUND` (another company's too), `NOT_AN_INVENTORY_PRODUCT`; `quantity` `MUST_BE_POSITIVE`, at most 4 decimals; `siteId` `NOT_FOUND`. A parameter that isn't a number is `400 INVALID_PARAMETER`.
   - A plain route, not a `Report`: a report's parameters take one value each, and a list of products doesn't fit; the availability FactBox on the product (step 9) will be a report over the same service.
   - `InventoryPostingService` no longer implements `InventoryApi` itself: `InventoryApiService` publishes both halves.
   - Tests: `EtaPlannerTest` (each source, past and present dates, a chain of transfers, a short source site, a stored loop), `AvailabilityMySqlTest` (sums over sellable enabled locations, ETAs by transfer, purchase and restock date, every site or one, a disabled site, stock below zero, the refusals, the permission, the API with a quantity per product).
5. Reservations (§30.5): documents' demand, allocated by a job, built as §33.15 step 9a.
6. Sales invoices and credit notes move stock and post COGS. **Done 2026-12-14 (V14).**

   **As built (step 6):** decided with the user 2026-12-14: one location per invoice (§30.8 point 4); a credit note line says whether it brings its goods back (`returnToStock`); it may name the invoice line it credits (`creditedLineId`), whose cost it comes back at; an invoice refuses a negative quantity of an inventory product (stock comes back through a credit note).
   - **V14** (`V14__sales_stock.sql`): `sales_setup.default_location_id`; `sales_invoices.location_id`; `sales_invoice_lines.credited_line_id`, `return_to_stock` (true on every existing line), and `inventory_entry_id`, `cost_amount`, written at posting.
   - **Which lines move stock** (`SalesStockService.movesStock`): an `INVENTORY` product, a quantity that isn't zero, and on a credit note `returnToStock`. Services, non-inventory products, free text and money-only credits move nothing, and a document that moves nothing needs no location.
   - **Drafts** (`SalesInvoiceService`): a new invoice gets the setup's `defaultLocationId` (as `salesStaffId`, a null sent can't be told from one left out: a later `PATCH` clears it); a credit note of an invoice gets the invoice's location; a line naming `creditedLineId` takes that line's product, description, unit, tax category and net unit price (`lineAmount / quantity`, 4 decimals). Errors: `lines[i].quantity: MUST_BE_POSITIVE` on an inventory line that moves stock; `lines[i].creditedLineId`: `NOT_A_CREDIT_NOTE`, `CREDITED_INVOICE_REQUIRED`, `NOT_A_LINE_OF_THE_INVOICE`, `CREDITED_LINE_OTHER_PRODUCT`; a location newly named: `LOCATION_DISABLED`, and on an invoice `LOCATION_NOT_SELLABLE`. Warnings: `locationId: LOCATION_REQUIRED`, `lines[i].quantity: RETURN_EXCEEDS_SOLD` (since 2026-12-17 `CREDIT_EXCEEDS_SOLD`, §28.7). The setup's `defaultLocationId` newly named: enabled and sellable.
   - **Posting** (`SalesStockService`, called by `SalesPostingService`), in three steps. `plan`, after the sales setup's accounts and before the number: the lines that move, the location (`LOCATION_REQUIRED`, `NOT_FOUND`, `LOCATION_DISABLED`, `LOCATION_NOT_SELLABLE`), a credit note's links and what remains per invoice line (sold less what posted credit notes' `returnToStock` lines brought back; the credited invoice is locked, so two credit notes of one invoice can't both take the last unit), then the accounts by category (`InventoryApi.stockAccounts`; `409 INVENTORY_SETUP_INCOMPLETE` naming `inventoryAccountId` / `cogsAccountId`). `move`, after the number: one `InventoryApi.post` (`SALE` out at the average, `SALE_RETURN` in at the credited line's entry cost through `appliesToEntryId`, else the average); its `movements[k]` errors come back as the document's `lines[i]`, its 409s (`INSUFFICIENT_STOCK`, `NO_COST`) as they are. Each line's value (cost plus any fill adjustment, §30.7) moves inventory against COGS, merged per account and added to the invoice's own entry by `InvoiceJournal` (`stockByAccount`, base currency, signed, not mirrored: given as they post). `record`, after the GL entry: `InventoryApi.recordJournalEntry` and each line's `inventoryEntryId` and `costAmount` (the cost, positive).
   - **`InventoryApi`** gained `locations` (`LocationInfo`: code, site, purpose, sellable, enabled) and `stockAccounts` (per product category: the category's inventory and COGS accounts, else the setup's; null where neither).
   - `costAmount` is read with `masterdata.product.field.cost.read`, as product costs. Layouts: the invoice's `general` section shows `locationId`; its lines `creditedLineId`, `returnToStock`, `costAmount`; the sales setup a `stock` section.
   - The shared French text of `INVENTORY_SETUP_INCOMPLETE` speaks of "this document", not "this journal".
   - **The older sales tests** sell `NON_INVENTORY` products: stock is not what they test.
   - Tests: `SalesStockMySqlTest` (a sale at the average and its COGS in the invoice's entry, the line's entry and cost; no location needed without inventory lines; the location warning then refusal with no number used; a negative inventory line, a location that doesn't sell or is disabled, a credited line on an invoice; a blocking location refusing with nothing written; an incomplete inventory setup before any number; a return at the cost it left at after the average moved, applied to the sale's entry; what remains per line, two lines together, a money-only credit not counting; a return to the defective shelf; an unlinked return at the average; the link's refusals; the setup's default location).
   - **Not built:** `NEGATIVE_STOCK` warnings at posting aren't shown (the answer is the document); availability warnings while editing an invoice; `MARGIN` commissions (they can now read `cost_amount`).
7. Transfer orders (within a site, then between sites through in transit), and the ETA's projected balance on transfers. With them (2026-12-14): the `HOLD` purpose, receipts into it for customer orders, a sale out of it at the transfer's cost (§30.3, §30.7), posted transfer orders in their own tables (§35.9).
8. Physical counts.
9. FactBoxes and lists: availability per site on the product, the ledger as a drill-down (Navigate, §23.15 C12).

### 30.12 Known gaps and limits

- **No purchasing**: no receipts, no vendor costs, no POs in the ETA until it exists; costs come from the journal and the fallback.
- **No cost adjustment of sales made below zero**: they keep their estimated cost; the marked entries are ready for an adjustment job.
- **No FIFO**, no landed costs, no standard cost.
- **No lots, serials, variants or bins**: the columns are there, nothing uses them.
- **Backdating doesn't recompute averages** (§30.1).
- **Movements posted without a GL entry**: the posting date is checked against an open period only by the GL entry the caller posts; a journal that moves no value posts none, so its date isn't checked.
- **No revaluation lines** in the journal yet: a write-down needs a value entry without a quantity, which the ledger (`quantity <> 0`) doesn't take.
- **Negative stock warnings at posting** aren't shown by the journal: they are shown while editing (`calculate`), and `InventoryApi.post` returns them to callers that show them (the POS).
- **Returns aren't totalled** by the ledger: one return can't bring back more than its entry took out, but two returns of the same entry can (each is checked alone). Sales' credit notes cap what comes back per invoice line themselves (step 6), under the credited invoice's lock.
- **Availability reads without locks**: two cashiers can each see the last unit as available; the sale posts anyway (negative stock is allowed with a warning, §30.1), and reservations (step 5) are what promise stock.
- **The ETA ignores demand**: other customers' backorders at the site or at the source site don't push it out until the projected balance (§30.6 point 1) exists.
- **First postings at new (product, location) pairs at once can deadlock** creating their balance rows: a locking read of a missing row and the insert both take gap locks on the unique key. Rare (each pair is created once) and as old as the ledger; the caller gets the deadlock error and may retry. Creating the row in a transaction of its own was set aside: its foreign key checks would wait on the caller's uncommitted rows (a product created in the same transaction). An existing balance is locked by a plain locking read, a record lock only (since step 9a: the `INSERT ... ON DUPLICATE KEY UPDATE` that ran before every lock deadlocked postings sharing products once transactions grew).
- **Transfers** (step 7): the API takes `TRANSFER_OUT` and `TRANSFER_IN`, but the caller gives the incoming side its cost; the transfer document will post both in one call.

### 30.13 Products by site (`product_sites`)

How an INVENTORY product is replenished at one site, and what the ETA (§30.6) reads there. Decided with the user 2026-12-05: lead times are strictly per site (a store restocked from the warehouse in 2 days, the warehouse buying in 3 weeks), with no product-level fallback; how the site is replenished is said from the start. Business Central calls these stockkeeping units. Later the same row carries reorder points and min / max quantities.

| Field | Rules |
| --- | --- |
| `productId` | required, immutable; an INVENTORY product of the company (`NOT_AN_INVENTORY_PRODUCT`, param `type`) |
| `siteId` | required, immutable; one live row per product and site (`PRODUCT_SITE_EXISTS`; `uq_product_sites_live` with `live_key` as backstop, so a deleted row frees the pair) |
| `replenishment` | `PURCHASE` (default) or `TRANSFER` |
| `replenishedFromSiteId` | a `TRANSFER`'s source site: required (`REQUIRED`), not the site itself (`SAME_SITE`), never closing a loop (`REPLENISHMENT_CYCLE`). A `PURCHASE` has none (`NOT_A_TRANSFER`): switching to `PURCHASE` clears it in the same PATCH. `chk_product_sites_replenishment` is the backstop |
| `leadTimeDays` | 0 to 3650: the vendor's for a purchase, the trip's for a transfer; null: unknown |
| `expectedRestockDate` | the date the user was told for this site; ignored once past |

- **Loops**: `ReplenishmentChain.loops` (pure) takes the product's live `TRANSFER` rows, puts the row being saved in place of its stored version, and walks from the source site: coming back to the site is a loop. Per product: another product's chain doesn't matter. A stored loop (only possible by hand in the database) ends the walk instead of hanging it.
- **Sites stay**: a site a live product site is at or comes from can't be deleted (`SiteService.canDelete`, with its locations).
- **As built (2026-12-05, V28)**: routes `/inventory/product-sites` (generic), permissions `inventory.productSite.*`, page sections `general` and `replenishment`; reads products through `ItemsApi.products`. Tests: `ProductSiteRoutesMySqlTest` (defaults, a product at two sites with two lead times, one per site and free again once deleted, inventory products of the company only, transfer sources, loops on create and update, per product, sites in use kept, another company), `ReplenishmentChainTest`.
- **Known gaps**: a product's page doesn't list its sites yet (the items module can't depend on inventory; a FactBox or a product-side collection declared by inventory, step 9). Since step 2, a product with a live product site can't be deleted (`ItemsApi.addUsageCheck`).

## 31. Charges: delivery and assembly fees

_Status: designed 2026-12-05, not built. Decided with the user 2026-12-05: assembly is priced by product category, with a price per product overriding it; delivery is priced by postal code and may depend on the order's weight or volume; delivery is done by a third-party logistics provider (3PL). To build with sales orders and the POS cart (§28, §23.15 E), not before._

What a customer pays besides the goods: delivering them, assembling them, later installing them. They go on orders, invoices and POS sales as lines, and part of them is added by the document itself.

### 31.1 Decisions this design rests on

- **A fee is a `SERVICE` product** (§30.2): `DELIVERY`, `ASSEMBLY`, later `INSTALL`. A fee line is an ordinary line with a product, so its price, tax and revenue account come from what already exists, and reports group it like any sale. No separate "charges" document or table of lines.
- **Fees in their own product category** (`FEES`, or one per kind): the sales setup's category accounts (§28.6) send their revenue to their own accounts (delivery revenue, assembly revenue). Lines never carry accounts.
- **Tax from the fee product's tax category** (`STANDARD` by default). In Quebec a delivery charged by the seller of taxable goods is normally taxable like the goods; to confirm with the accountant before it ships, and a zero-rated export (§28.11) takes its delivery with it.
- **No stock**: only `INVENTORY` lines move stock (§30.8), so fee lines are skipped by inventory posting without a rule of their own.
- **Automatic lines stay editable.** A fee the document adds is marked as such and kept in step with what it depends on; the moment the user changes its price or quantity, it becomes an ordinary line and is never recalculated again. Deleting it is allowed (a waived fee), and it doesn't come back unless asked.

Possible today, without code: create the `FEES` category with its revenue account in the sales setup and the service products, and add them to invoices by hand.

### 31.2 Lines (sales orders, invoices, credit notes, POS sales)

| Field | Rules |
| --- | --- |
| `forLineNo` | optional: the line this fee is for (the table's assembly). Shown under it on screen, on the PDF and the receipt. Deleting the item deletes its fees; a credit note returning the item offers to credit them |
| `chargeKind` | read-only: `ASSEMBLY` or `DELIVERY` on a line the document added; null on any other line, and on an added line once the user changed it (§31.1) |
| `withAssembly` | on an item line whose product has an assembly price (§31.3): the customer wants it assembled. Default false |

`calculate` (§28.4) keeps the added lines in step: an `ASSEMBLY` line per item line with `withAssembly` (quantity = the item's, price from §31.3), one `DELIVERY` line per document with `fulfillment = DELIVERY` (§31.4). Warnings, never refusals, when a price can't be found (`NO_ASSEMBLY_PRICE`, `NO_DELIVERY_RATE`, `NO_WEIGHT`): the user enters the fee by hand.

### 31.3 Assembly prices

`assembly_prices`: `productCategoryId` or `productId` (exactly one), `feeProductId` (a `SERVICE` product, `ASSEMBLY` by default), `unitPrice` (per unit of the item, base currency), standard columns; one live row per category and per product.

- A product's price: its own row, else its category's row, else none (the item can't be ticked `withAssembly`).
- On a document in another currency, the price converts at the document's rate, as product prices will.
- A product's page shows the assembly price it gets and where from (its own or its category's).

### 31.4 Delivery fees

**On the header** (orders, invoices, POS sales): `fulfillment` (`PICKUP`, the POS default, or `DELIVERY`), the delivery address (the invoice's `shipTo` section, §28.2) and `deliveryDate`. A `DELIVERY` document needs an address with a postal code.

**On products**: `weight` (kg) and `volume` (m³) per base unit, optional, 4 decimals. A line whose product has neither is counted as zero, with the warning `NO_WEIGHT` naming it.

**Zones and rates** (per company):

| Table | Holds |
| --- | --- |
| `delivery_zones` | `code`, `name`, `feeProductId` (`DELIVERY` by default) |
| `delivery_zone_postal_codes` | `zoneId`, `prefix`: a letter (`G`), a forward sortation area (`H3A`) or a full code (`H3A 1H6`). The longest prefix matching the address wins; one prefix in one zone only |
| `delivery_rates` | `zoneId`, `basis` (`WEIGHT` or `VOLUME`), `fromValue` (the band starts at this total), `amount` (the band's fee), `amountPerUnit` (optional: added per kg or m³ above `fromValue`) |

The fee: the document's total weight and total volume (sum of quantity x weight / volume over its inventory lines), the zone of the address, the band of each basis the zone has rates for, and the **higher** of the two fees (as carriers charge the greater of real and dimensional weight). A zone with no rate for a basis ignores it. No zone for the address: no fee, `NO_DELIVERY_RATE`.

To settle against the 3PL's rate card before building: whether its bands are by weight, by volume, by "dimensional weight" (volume x a factor, compared with weight), or a mix; and whether a free delivery above an order amount is wanted (a `freeFrom` amount on the zone would do it).

### 31.5 The 3PL

The fee is what the customer pays; what the 3PL bills is a cost, and arrives with **vendors and purchasing** (roadmap): the 3PL is a vendor, its invoices post to a delivery expense account, each of its lines naming the order it delivered when the 3PL's invoice gives it. Then a report compares delivery billed with delivery paid, per order and per zone.

Sending the delivery to the 3PL (the order's address, date, items, weights) is an integration through the outbox (§18), in whatever form the 3PL takes (API, file, email); the order keeps its `carrierReference` and tracking number. Designed once the 3PL and its interface are known. Scheduling trucks, routes and proof of delivery are the 3PL's, not ours.

### 31.6 Implementation order

1. Nothing to build: the `FEES` category, its revenue account and the service products, added by hand (possible now).
2. With sales orders and the POS cart: `forLineNo`, `chargeKind`, the header's `fulfillment` and delivery date.
3. Assembly prices (§31.3) and `withAssembly`.
4. Product weight and volume; delivery zones and rates (§31.4), once the 3PL's rate card is in hand.
5. With purchasing: the 3PL's invoices against orders, the delivery margin report; then the 3PL integration.

### 31.7 Open questions

- Who assembles: the store before pickup, or the 3PL at the customer's? If the 3PL, assembly is a cost billed by it too (§31.5), and its date follows the delivery.
- An order delivered in several shipments (a backorder, §30.5): one delivery fee or one per shipment?
- Is a delivery fee refunded when the goods are returned, in full or never?

---

## 32. Prices, discounts and promotions

_Status: designed 2026-12-06; steps 1 and 2 built 2026-12-06 (V31: dated prices, price changes, their fill actions and shelf labels); step 3 built 2026-12-06 (V33: discounts on sales invoices, reason codes, limits per role, approvals by PIN; the approvals and user PINs removed from the back office 2026-12-12, §32.7). Decided with the user 2026-12-06: one price across the company (no price per store); price changes are prepared ahead and take effect on a date; the price history is kept and the POS can sell at a past price (a manager function), both to honour an old price and to refund a later drop (price adjustment); discounts and promotions with limits per role. Shared by sales invoices, sales orders and the POS (§33)._

What a product sells for on a given day, and what may be taken off it. Module `modules/pricing`, publishing `PricingApi`, after items and before sales in `AllModules`.

### 32.1 Decisions this design rests on

- **Prices with dates, never edited in place.** `product_prices` holds periods: a price, the day it starts, the day it ends. The price on a date is a lookup, so the history is the table itself and "the price on 2026-11-15" is one query. A price is changed by a new period, never by an update.
- **One price list for the company.** No price per store, per customer group or per quantity yet. Each of those would be one more key on `product_prices` and one more step in the lookup (§32.3), without changing the rest.
- **Regular price and sale price.** The regular price is the product's own. A sale price comes from a promotion (§32.6) for a while, and the lower of the two wins. Ending a sale needs no second price change.
- **`products.unitAmount` stays, read-only**: the current regular price, kept by the posting of price changes (§32.4), so lists, exports and the existing sales defaults keep working. Documents ask `PricingApi` from then on.
- **Prices in the product's currency**, as today (`products.currencyId`). A document in another currency converts at its rate, as §28.3 warns today.
- **Discounts are before tax.** Tax is computed on the line's net amount (§19), so a discount lowers the tax with it.
- **Limits are numbers per role**, not only permissions: "up to 10%" is a limit, and above it someone with a higher limit approves at the register (§32.7).

### 32.2 Prices (`product_prices`)

| Column | Rules |
| --- | --- |
| `product_id` | the product |
| `price_type` | `REGULAR`, `SALE` |
| `unit_price` | in the product's currency, 4 decimals, not rounded (as invoice unit prices, §28.3) |
| `starts_on` | the first day it applies, in the company's time zone (§23.15 C13) |
| `ends_on` | the last day, or null: until a later price replaces it |
| `source_type`, `source_id` | the price change or promotion that wrote it; `INITIAL` for the prices V-next copies from `products.unit_amount` |

- **`REGULAR` periods never overlap** for a product. A new regular price starting on D closes the current one on D - 1. A price change dated in the past is refused (`DATE_IN_PAST`): the history says what was charged, and rewriting it would make returns and price adjustments lie.
- **`SALE` rows** are written by promotions (§32.6) and may overlap each other (the lowest wins).
- No standard columns beyond `id`, `company_id` and `created_at/by`: rows are written by postings, never edited (as the GL's).

### 32.3 The price of a product on a date

`PricingApi.price(uow, rc, productId, date)` answers:
- `regularPrice` and its source;
- `salePrice` and its promotion, when a sale applies that day and is lower;
- `unitPrice`: the lower of the two, which a line takes as its default.

`PricingApi.lowestPrice(productId, from, to)` gives the lowest price paid in a range, for returns without a receipt (§33.10). `GET /pricing/products/{id}/prices` lists the history (read permission `pricing.price.read`). A FactBox on the product shows the current price, the next scheduled change and the last ones.

### 32.4 Price changes (`/pricing/price-changes`)

A document, so a batch of new prices is prepared, checked, approved and applied together. Typical uses are a supplier's new price list and a yearly increase.

- Header: `changeNo` (series `PC-{SEQ:6}`), `effectiveDate`, `description`, `status` (`DRAFT`, `APPROVED`, `APPLIED`, `CANCELLED`).
- Lines: `productId`, `currentPrice` (read-only, at the effective date as things stand), `newPrice`, `changePercent` (read-only), plus `unitCost` and the margin at the new price (read-only, a warning `BELOW_COST`).
- **Fill** actions on a draft: add a category's products, add the products of a vendor (with purchasing), and apply a percentage or a rounding rule (to .99, to .49) to the lines (all, or a category's). Built 2026-12-06 except the vendor's products, see §32.9.
- **Approve** (`pricing.price-change.approve`): the change is locked and waits for its date. **Apply** is done by the job `pricing.apply-price-changes` (daily, just after midnight in the company's time zone) or at approval when the date is today. It writes the `REGULAR` periods and `products.unitAmount` in one transaction, then marks the change `APPLIED`. Two approved changes for the same product on the same date are refused at approval (`CONFLICTING_CHANGE`).
- **Shelf labels**: a printable list of the change's labels (name, price, barcode), from step 9 of §29 (thermal) or a PDF sheet of labels. Printed before the date, so the store can put them up that morning. The PDF sheet is built (2026-12-06, §32.9); thermal labels come with §29's step 9.
- Audited (`CREATED`, `APPROVED`, `APPLIED`, `CANCELLED`).

### 32.5 Discounts on a line and on a document

Added to every sales document's lines (invoices and credit notes in §28, orders, POS transactions). §28.11's "no discount percentages" is closed by this.

| Field | Rules |
| --- | --- |
| `listPrice` | read-only: the price `PricingApi` gave (regular or sale) |
| `unitPrice` | the price charged before discount. Different from `listPrice` = a **price override**, needs `priceOverrideReasonCode` |
| `priceDate` | null, or the date the price was taken from (honouring an old price, §33.10). Set at the till only, with `priceDateReasonCode` (a `PAST_PRICE` reason); read-only on invoices and posted lines (built 2026-12-17, §33.15 step 5c) |
| `discountPercent` / `discountAmount` | one or the other, `discountAmount` per line (not per unit) |
| `discountReasonCode` | required with a discount |
| `orderDiscountAmount` | read-only: this line's share of the document's discount |
| `lineAmount` | `quantity x unitPrice - discount - orderDiscountAmount`, rounded |
| `approvedByUserId` | read-only: who approved a discount or price above the cashier's limit (§32.7) |

- **A document discount** (header `discountPercent` or `discountAmount`) is spread over the lines in proportion to their amounts, the rounding remainder on the largest line, so each line carries its share. Tax, returns and commissions then read the line alone.
- Fee lines (§31) take no document discount unless the setup says so.
- **Reason codes** (`/pricing/reason-codes`): `code`, `name`, `kind` (`DISCOUNT`, `PRICE_OVERRIDE`, `RETURN`, `PAID_IN`, `PAID_OUT`, `NO_SALE`, `VOID`, `PRICE_ADJUSTMENT`, `PAST_PRICE`, `ORDER_CANCEL`), and `gl_account_id` for the two that post, `PAID_IN` and `PAID_OUT` (§33.15 step 9h). Shared with the POS (§33).

### 32.6 Promotions (`/pricing/promotions`)

Built in layers. The first is enough for most retail; each later kind is a new `kind` with its own rule in the calculation.

1. **`SALE_PRICE`** (first): `name`, `startsOn`, `endsOn`, lines by product or by category, each a fixed price or a percentage off the regular price. Activating it writes its `SALE` periods (§32.2), and ending it early closes them. A product in two active sales gets the lower price.
2. **Later**: `MIX_MATCH` (3 for $10), `BUY_X_GET_Y`, `THRESHOLD` (spend $500, get $50 off), `COUPON` (a code entered at the register), and loyalty. These are document-level rules evaluated by `calculate`, and produce discount lines marked with their promotion.

### 32.7 Limits and approvals

`discount_limits`, one row per role (each company's, like its roles, §16.2): `maxLineDiscountPercent`, `maxDocumentDiscountPercent`, `mayOverridePrice`, `maxPriceOverridePercent` (below the list price), `maySellBelowCost`, `mayUseHistoricalPrice`, `mayAdjustPrice`. A user's limit is the highest of their roles in the company. No row: no discount at all.

- A change within the user's limit is accepted. One above it is refused with `422 OVER_LIMIT` (params: what, the limit, the value asked).
- **No approval in the back office** (decided with the user 2026-12-12, replacing the approvals by PIN built 2026-12-06): someone whose role allows it must save the document. What was saved stays on later saves by anyone while it doesn't grow (§32.9 step 3); more is checked again against the saver's limits.
- **POS approvals** (built 2026-12-16, §33.15 step 4f): the same five limits on the POS role (`pos_roles`, not `discount_limits`: an employee has one POS role, so no highest-of); above the cashier's, a supervisor's employee number and PIN sent as `approval` with the refused request. The till's refusal is `APPROVAL_REQUIRED`, not `OVER_LIMIT`, since an approval can lift it. `mayUseHistoricalPrice` and `mayAdjustPrice` wait for step 5. The user PIN and `PUT /auth/me/pin` are gone; the back office still takes no `approval`.
- **Percentages as given** (2026-12-23, `Discounts.Taken`): a discount given in percent is compared as given, against the limit and against what was saved, never worked back from the rounded cents; one given as an amount may be what the limit's percentage rounds to. A percentage replacing an amount is checked as new. The cart's discount is counted on its sale lines, without the returns and the replaced order lines it isn't spread over. Scans and a resume take an `approval` too: a price that dropped can make a kept discount ask again.

### 32.8 Tables

| Table | Holds |
| --- | --- |
| `product_prices` | §32.2; index (company, product, price_type, starts_on) |
| `price_changes`, `price_change_lines` | §32.4 |
| `promotions`, `promotion_lines` | §32.6 |
| `reason_codes` | §32.5 |
| `discount_limits` | §32.7 (one row per role, in the role's company) |
| `product_barcodes` | `product_id`, `barcode` (unique in the company), `quantity` (a case of 6 scans as 6), `is_primary`. Needed by the POS (§33.4); kept with items, not pricing. Built 2026-12-06 (V32), below. Gains a unit at §33.15 step 6, keeping `quantity` (§33.17) |
| Employee PINs | `employees.pin_hash` (§37); the users' PINs were removed 2026-12-12 |

**Product barcodes as built (2026-12-06, V32)**, in the items module:

- **Resource** `productBarcode` at `/masterdata/product-barcodes` (generic entity routes, permissions `masterdata.productBarcode.*`): `productId` and `barcode` (create-only: a wrong barcode is deleted and another added), `quantity` (units one scan stands for, default 1, above 0: a case's GTIN-14 scans as 6), `isPrimary`. The product page lists them (`barcodes` collection). **`quantity` instead of the planned `unit_of_measure_id`**: units of measure had no conversions, and a quantity said the same thing. Since §33.15 step 6a a barcode names its unit too (null: the product's sales unit), `quantity` being how many of that unit one scan is.
- **Rules** (`ProductBarcodeService`): printable ASCII, no spaces at the ends (`INVALID_FORMAT`); 8, 12, 13 or 14 digits are a GTIN and need a valid GS1 check digit (`INVALID_CHECK_DIGIT`; `Gtin`); other codes (the company's own, any length up to 48) pass as is. One live product per barcode (`BARCODE_IN_USE`, `productNo`), enforced by `uq_product_barcodes_live` on **`lookup_key`** (written on create by `ProductBarcodeService.assignOnCreate`; the barcode is immutable): GTINs left-padded to 14 digits, so a UPC-A and its EAN-13 form (leading 0) are the same barcode, as scanners send either.
- **One primary per product** (`PrimaryBarcodeService`, on `EntityChanged`, in the writing transaction; `KeepOnePrimaryOperation` under the product's barcode rows' lock, each moved flag audited `UPDATED isPrimary`): a product's first barcode is primary whatever the form sent; a barcode created or set primary takes the flag from the others; un-setting the primary is refused (`PRIMARY_REQUIRED`: make another one primary); deleting the primary passes it to the oldest one left. Deleting a product deletes its barcodes (audited), so another product can take them.
- **Lookup**: `GET /masterdata/products/lookup?code=...` (`masterdata.product.read`): a live barcode of a live product (by `lookup_key`), else a product number; `{productId, productNo, name, isEnabled, quantity, barcode}` (`barcode` null for a product number), `404 NOT_FOUND`, `422 code: REQUIRED`. Registered before the products' `{id}` routes. `ItemsApi.findByCode` gives the same to modules (the POS, §33.4). A disabled product is found: the caller decides.
- **Shelf labels** print the primary barcode (its digits under the bars), else the product number (`ProductInfo.primaryBarcode`). `Code128` uses code set C for digits (two a symbol, an odd last digit in set B), so a GTIN prints at about half the width.
- Not built: barcodes on sales invoice lines (scanning into a document, with the POS cart), generating internal barcodes, EAN-13 / UPC-A symbology on labels (Code 128 of the digits reads on any scanner with Code 128 on, which is the default).
- Tests: `ProductBarcodesMySqlTest` (one primary kept through create, set and delete, with the audit; check digits, formats, one product per barcode across forms, create-only barcode; the lookup by either form, by a case, by product number, its errors and permission; a deleted product's barcodes reused), `GtinTest`, `Code128Test` (set C read back by ZXing), `PricingMySqlTest` (a label with the primary barcode).

### 32.9 Implementation order

1. Dated prices, `PricingApi.price`, the history, `products.unitAmount` read-only, and the migration of current prices to `INITIAL` periods. Sales invoices take their default price from `PricingApi`. **Done 2026-12-06 (V31).**
2. Price changes with approval, the apply job and shelf labels. **Done 2026-12-06 (V31).**

   **As built (steps 1 and 2):**
   - Module `modules/pricing` (`PricingModule`, after inventory, before sales in `AllModules`), publishing `PricingApi.prices(uow, companyId, productIds, date)`: per product, `regularPrice`, `since`, `source` (`INITIAL`, `PRICE_CHANGE`), `sourceId`, and `unitPrice` (the regular price until promotions). A product with no dated row is left out: the caller uses `unitAmount` (only products inserted by SQL, as test seeds do). A date before a product's first row gets that first row. `PricingApi.lowestPrice` comes with returns (§33.10).
   - **The lookup** (`PriceLookup`, pure): among the rows covering the day, the one starting last, then the highest id. So a second change applied the same day (a correction) wins that day; the first keeps `endsOn` = that day. A later row closes the one before it the day before (`closeRegularPrices`).
   - **Products** (items): `unitAmount` **and `currencyId`** are now create-only (`422 READ_ONLY` on a PATCH); the currency is the one every dated price is in. `ItemsApi.setCurrentPrice(uow, PriceUpdate)` sets `unitAmount` when a change takes effect, audited on the product (`UPDATED`, `unitAmount`, and `source` = the change's number). A product created through the API gets its `INITIAL` row in the creating transaction (`InitialPriceService`, subscribed to `EntityChanged`), dated the company's today; V31 gave every live product one dated the day it was created.
   - **History**: the read-only resource `productPrice` at `QUERY /pricing/prices` (and `GET /pricing/prices/{id}`, export, count), permission `pricing.price.read`, newest first; a FactBox `prices` on the product (the 5 latest rows). Not the planned `GET /pricing/products/{id}/prices`: the generic list filtered on `productId` does it. The "next scheduled change" on the product is not shown yet.
   - **Price changes** at `/pricing/price-changes` (document routes; `pricing.priceChange.*`; series `PC-{SEQ:6}`, gapless, taken at approval): header `effectiveDate` (the work date by default), `description`, read-only `changeNo`, `status`, `approvedAt/By`, `appliedAt`, `cancelledAt/By`; lines `productId`, `newPrice` (product's currency, 4 decimals), read-only `currencyId`, `currentPrice`, `changePercent`, `unitCost`, `marginPercent`. `calculate`: the current price on the date **as things stand** (applied prices, then other approved changes dated up to it), the change and the margin (only for a product in the base currency, against `unitCost`); warnings `DATE_IN_PAST`, `BELOW_COST`, `NO_CHANGE`, `PRODUCT_DISABLED`. Save: `NO_LINES`, `DUPLICATE_PRODUCT`; another company's product is `INVALID_REFERENCE`. Only a draft changes or is deleted.
   - **Approve** (`POST .../{id}/approve`, `pricing.priceChange.approve`, also `.../approve/bulk`): lock, `409 NOT_A_DRAFT` / `VERSION_CONFLICT` (both with `current`), `NO_LINES`, `422 effectiveDate: DATE_IN_PAST` (before the company's today, not the work date), `lines[i].productId: NOT_FOUND` (deleted since), `409 CONFLICTING_CHANGE` (another **approved** change of the same date for one of its products; an already applied one doesn't conflict: that is the same-day correction), then the number, `APPROVED`, audited; dated today, applied in the same transaction.
   - **Cancel** (`POST .../{id}/cancel`, same permission, also bulk): an approved change only (`409 NOT_APPROVED` with `current`), `CANCELLED`, audited. An applied change is undone by another change.
   - **Apply** (`PriceChangeApplyService`): per line, the price in force on the date is closed and the new row written (`PRICE_CHANGE`, the change's id), the product's `unitAmount` set, the replaced price and the change in percent kept on the line; then `APPLIED`, audited. A product deleted since approval is skipped. The job **`pricing.apply-price-changes`** (system, every 15 minutes, not once after midnight: it catches up after downtime and serves every company's time zone) applies each approved change dated on or before its company's today, oldest first, each in its own transaction.
   - `DocumentEndpoints`: `NOT_A_DRAFT` and `NOT_APPROVED` join `VERSION_CONFLICT` and `ALREADY_POSTED` as refusals answered with the document as it is now.
   - Sales invoices: a line's default price is `PricingApi`'s on the invoice date (the work date without one), else the product's `unitAmount`.
   - **Fill actions** (`PriceChangeFillService`, permission `pricing.priceChange.update`, on a draft: `409 NOT_A_DRAFT`, `VERSION_CONFLICT` with `current`): `addCategory` (`POST .../{id}/add-category`, `productCategoryId`) adds the category's enabled products not on the change yet, by product number (`422 NO_PRODUCTS` when none); `adjustPrices` (`POST .../{id}/adjust-prices`, `percent` -99.99 to 1000, `ending` 0 to 0.99, `rounding` `UP` by default / `NEAREST` / `DOWN`, `productCategoryId`) sets the lines' new prices: the **current** price by the percentage (so it doesn't compound when run again), then to the ending; without a percentage, the new price as it is to the ending (`422 percent: REQUIRED` with neither; `NO_LINES` when no line matches). Both build the whole `lines` collection and save it through **`DocumentEndpoints.update(uow, rc, document, id, body)`**, new: the PATCH pipeline (merge, calculate, locks, validation, audit, version) for a module's own action, in its transaction. "Selected lines" became "all lines, or a category's": an action parameter can't carry a selection. A vendor's products wait for purchasing.
   - `calculate` gives a line without `newPrice` its current price (lines added by `addCategory`, or by hand), so it shows `NO_CHANGE` until adjusted.
   - **Shelf labels** (`PriceChangeLabelsService`, template `pdf/price-labels.html`): the change's print, `GET .../{id}/pdf` and bulk print (`pricing.priceChange.read`). A Letter sheet of labels to cut, three across, 40 mm high: the name, the new price large (`PdfFormats.price`, new: a unit price keeps its decimals beyond the currency's, `0,045 $`), the product number as a **Code 128** barcode (`platform/pdf/Code128`, set B, SVG, no library; tests read it back with ZXing, a test-only dependency) and in text, and "Prix en vigueur le" the date. Only an approved or applied change prints (`409 NOT_APPROVED_YET`). The barcode is the product number until product barcodes exist (§32.8): then the primary barcode, and the POS must look up both. Sticker stock (Avery formats) and thermal labels later.
   - `ItemsApi`: `productIdsInCategory`, and `ProductInfo.currencyCode` (the labels don't depend on the printer's right to read currencies).
   - Tests: `PricingMySqlTest` (adding a category, adjusting prices, shelf labels rendered through Gotenberg, and: a new product's first price and the price no longer patched, a draft's columns and warnings, a draft counting approved changes, approval of a future change and its locks, approval today applying at once with the history and prices by date, a same-day correction, a past date and a conflicting change, cancelling, the job applying only what came due, an invoice taking the price on its date, another company, permissions); `PriceMathTest` (endings in each direction, a percentage); `Code128Test` (the symbol table, the check symbol, every test string read back by ZXing); `PdfFormatsTest` (a unit price's decimals).
3. Discounts on sales lines, reason codes, limits and approvals with user PINs. **Done 2026-12-06 (V33).**

   **As built (step 3):** _Changed 2026-12-12 (§32.7): the approvals by PIN, the user PINs (`PinService`, `PUT /auth/me/pin`), `Approval`, `Draft.approval()`, `PricingApi.approver` and the `approvedByUserId` / `discountApprovedByUserId` fields are gone. Above the saver's limits a save is `422 OVER_LIMIT` (was `APPROVAL_REQUIRED`), on the same fields with the same params. "An approval stays" below became "what was saved stays": a line or the invoice that asks no more than it did when stored passes whoever saves. The rest stands; the bullets on PINs and approvers are history._
   - **Reason codes** (`ReasonCode`, `/pricing/reason-codes`, generic entity routes, `pricing.reasonCode.*`): `code` (`[A-Z0-9][A-Z0-9_]{0,19}`, create-only, unique among live ones: `422 code: ALREADY_EXISTS`), `name`, `kind` (`ReasonKind`: `DISCOUNT`, `PRICE_OVERRIDE`, `RETURN`, `PAID_OUT`, `NO_SALE`, `VOID`, `PRICE_ADJUSTMENT`), `isEnabled`. Documents keep the code, as they keep a tax category's; a disabled code is refused on a save, so a draft saved with it must change it.
   - **Limits** (`DiscountLimit`, `/pricing/discount-limits`, `pricing.discountLimit.*`, each company's like its roles): `roleId` (create-only, one live row per role), `maxLineDiscountPercent`, `maxDocumentDiscountPercent`, `mayOverridePrice`, `maxPriceOverridePercent` (below the list; above it needs only `mayOverridePrice`), `maySellBelowCost`, and for the POS `mayUseHistoricalPrice`, `mayAdjustPrice` (stored, not used yet). `PricingApi.limits(uow, companyId, userId)`: the highest of the user's **enabled** roles in the company through an enabled membership (each percentage's maximum, each permission if any role gives it), `Limits.NONE` without a row. **A role with `allPermissions` gives every limit** (decided here: the administrator is never refused). The types are `PricingApi.Limits` and `PricingApi.ReasonKind`, nested in the API so other modules may use them (ArchUnit).
   - **PINs** (`users.pin_hash`, `pin_set_at`; `PinService` in users): `PUT /auth/me/pin {"currentPassword", "pin"}` (4 to 8 digits, or `null` to remove it; `422 currentPassword: WRONG_PASSWORD`, throttled with the password change; `pin: INVALID_FORMAT`), audited `PIN_SET` / `PIN_CLEARED`. Hashed as passwords are, and upgraded the same way: a PIN hash with a weaker setting is replaced when it next approves, in that save's transaction (one more hash, once). Not a change of the account: no version bump. No administrator reset yet: a disabled user can't approve anyway.
   - **Approvals in the platform**: a document's body may carry `"approval": {"userNo", "pin"}` (`Approval`, a reserved key like `version`; anything else there is `422 approval: INVALID_VALUE`). `DocumentEndpoints` passes it to the rules as `Draft.approval()`; the platform never checks it. `Draft.stored(field)` and `Draft.stored(collection, index, field)` give the values as stored before the request, so rules can compare. A PATCH with only an approval is still `EMPTY_PATCH`: the client resends the request that was refused, plus the approval.
   - **Checking an approver** (`PricingApi.approver` -> `UsersApi.approver`): user number and PIN, the user enabled and an enabled member of the company, in the save's transaction (one PBKDF2 hash while holding the connection: approvals are rare). Every failure looks the same and counts like a failed login for that user number (`LoginThrottle`, key `pin|userNo`, 5 per 15 minutes by default): then `429 LOGIN_RATE_LIMITED`, even with the right PIN. An unknown user number still costs a hash.
   - **Sales invoices** (V33): lines gain `listPrice` (read-only: `PricingApi`'s price on the invoice date, else `unitAmount`, when the product is priced in the invoice's currency; null on free-text lines and **on credit notes**, which give back what was charged), `priceOverrideReasonCode`, `discountPercent` (0 to 100, 2 decimals) or `discountAmount` (rounded money, for the line), `discountReasonCode`, `orderDiscountAmount` (read-only), `approvedByUserId` (read-only); the header `discountPercent` or `discountAmount`, `discountReasonCode`, `discountApprovedByUserId` (read-only), `lineDiscountTotal` and `orderDiscountTotal` (read-only; `subtotal` is after both). `priceDate` waits for the POS's historical price action.
   - **Calculation** (`SalesDiscounts`, pure): a line's discount is its amount, or its percentage of `quantity x unitPrice` rounded, never more than that, nothing off a line at zero or below. The invoice's discount is its amount or its percentage of the lines' positive amounts after their own discounts, spread over those lines in proportion by `Money.allocate` (the cents left over go to the largest remainders, not "the largest line": same total, fairer). `lineAmount` = quantity x price - discount - share; tax and posting read it unchanged, so the GL gets the net revenue.
   - **Rules** (`SalesDiscountRules`, from `SalesInvoiceService.validate`): `DISCOUNT_PERCENT_AND_AMOUNT` (on the amount), `NOTHING_TO_DISCOUNT`, `DISCOUNT_EXCEEDS_AMOUNT` (`amount`), `discountReasonCode: REQUIRED` with a discount, `priceOverrideReasonCode: REQUIRED` when `unitPrice` differs from `listPrice`, `UNKNOWN_REASON_CODE` (`code`, `kind`) for a code that isn't an enabled one of the right kind. Then, **on invoices only**, what each line and the invoice ask for (`Limits.Kind`): `LINE_DISCOUNT` (its discount in percent of quantity x price), `PRICE_OVERRIDE` (percent below the list, negative above), `BELOW_COST` (a discounted or overridden line whose price after its own discount is below the product's `unitCost`, when the invoice is in the base currency; a line at its list price is never asked), `DOCUMENT_DISCOUNT` (`orderDiscountTotal` in percent of `subtotal + orderDiscountTotal`). Each is checked against the saver's limits; what they don't cover is `422 APPROVAL_REQUIRED` on the field that asks (`lines[i].discountPercent` / `discountAmount`, `lines[i].unitPrice`, `discountPercent` / `discountAmount`), params `what`, `value` and `limit` (no figures for `BELOW_COST`, so a cashier doesn't learn the cost). With an approval: `approval: INVALID_APPROVAL` (wrong user number or PIN), or `approval: APPROVER_LIMIT_EXCEEDED` (`userNo`) when the approver's limits don't cover it either; otherwise saved with the approver in `approvedByUserId` / `discountApprovedByUserId`. One approval covers everything in the request.
   - **An approval stays** while what it approved doesn't grow: the same product at a unit price no lower and a line discount no larger in percent (so more units at the same percentage keep it); the invoice's discount no larger in percent. Otherwise it is asked again. A line or invoice that asks nothing loses its approver; one that asks more than its approval did but is within the saver's own limits loses it too (the saver answers for it: `updatedBy`).
   - **Audit**: the approver is a field of the line or the header, so the save's `UPDATED` / `CREATED` entry shows it next to the user who saved: both users, one entry, as §32.7 asked.
   - **Printing**: a discounted line prints "Remise 10 % : -25,45" under its description (its own discount and its share of the invoice's); the amount column is the net.
   - Reason-code pickers (2026-12-08): the three reason fields carry a `lookup` on the enabled codes of their kind (§23.7, field lookups).
   - Not built: the same rules on sales orders and the POS (they reuse `PricingApi.limits` / `approver` and `Draft.approval()`), `hasPin` in `/auth/me`, an administrator's PIN reset.
   - Tests: `SalesDiscountsMySqlTest` (line and invoice discounts before tax, the spread, by amount and by percent; the refusals; a clerk within and above the limit, a wrong PIN, an approver without the limit, a malformed approval, the manager's PIN, the approval kept on other changes and on more units at a smaller percentage, asked again above it, cleared when the manager saves; invoice discounts, overrides below and above the list, below cost with its approval; credit notes without limits; PINs set, refused, removed, and throttled per approver; reason codes and limits unique, ranges, permissions), `SalesDiscountsTest` (rounding, caps, the exact spread, percentages), `SalesInvoicePostingMySqlTest` (a discounted invoice posts its net revenue and prints its discounts).
4. `SALE_PRICE` promotions.
5. Later kinds of promotions (§32.6, point 2).

---

## 33. Point of sale

_Status: designed 2026-12-06; step 2 of §33.15 built 2026-12-06 (V33 discounts, V34 staff, sales staff and commissions on sales invoices); the POS core and its returns built 2026-12-14 to 2026-12-17 (V15 to V24, §33.15 steps 4a to 5c). Decided with the user 2026-12-06: always online, never offline; screens in the existing desktop client; cash and carry sales and customer orders (pickup at any store, or delivery), sourced from one or more locations, with transfers to the pickup store; tenders cash, cheque, card, gift card, store credit; returns and refunds; staff and sales staff on every sales document, and commissions; layaways; no serial numbers or warranties for now; one price across the company (§32). Decided 2026-12-14: sales on account supported; the build order reordered for a sawmill first, the POS kept general (§33.15); the sales documents redesigned (customer orders holding sales orders and transfer orders, §33.8; the sales register and posted tables, §28.12, §35.9). Decided 2026-12-23: step 9 split into 9a to 9f, with backorders before supply, quotes at the till, per-store order numbers and the deposits account (§33.8, §33.15 step 9). Open: financing, cash in US dollars, the card provider (§33.16)._

The stores' registers: selling, taking payments, returning, and handing over what customers ordered. Module `modules/pos`, after sales in `AllModules`. Customer orders are the POS's (only the register takes them, §33.8); the sales orders and transfer orders behind them are `sales` and `inventory` documents, which the back office also makes on their own.

### 33.1 Decisions this design rests on

- **Always online** (decided). The server is the only truth: the register calls it for every step, nothing is kept or replayed on the register. A cart lives on the server (§33.4), so a crashed client loses nothing. A network outage stops the registers. The fallback is procedural: the card terminal in standalone mode, and paper slips keyed in afterwards (§33.16).
- **The POS has no revenue logic of its own.** Completing a sale creates and posts an ordinary sales invoice, and a return a credit note, in the same transaction (§28, and inventory step 6 for the stock). Revenue, tax, cost of goods sold, statistics, Navigate and commissions then have one source. The POS owns what the back office doesn't have: registers, sessions, the cash drawer, tenders and receipts.
- **A sale is a cash and carry sale or a customer order** (redesigned with the user 2026-12-14). Cash and carry posts at once, with no order. A customer order holds one **sales order per source location**, which reserves and posts, and for a pickup the **transfer orders** that bring the goods to the pickup store (§33.8). A payment on a customer order is a **deposit**, a liability, and is optional. Revenue and stock leave when the goods do, through an invoice for what was picked up or delivered.
- **A sales register** (§28.12) records every completed transaction and every sales posting, back office included: the customer order if any, the amounts (paid, net, tax, discount...), and what it posted.
- **A walk-in customer per store.** A cash and carry sale needs no customer: its invoice is to the store's walk-in customer (a customer like any other, flagged `isWalkIn`). Orders, layaways, store credit and delivery need a real customer.
- **Payments as a customer ledger.** Deposits, store credit and, later, sales on account all need to know what a customer paid and what it was applied to. This is the "payments and receivables" of §28.11, built minimally here (§33.6).
- **Cards: the terminal handles the card, we keep the result.** No card number ever reaches the server or the client, which keeps the POS out of most of PCI DSS. First standalone (the cashier keys the amount on the terminal and records the approval), then semi-integrated through the provider's cloud API, which fits a server that is always reachable (§33.5).
- **Cash is rounded to $0.05** (Canada has no pennies since 2013). Only the cash part of a payment is rounded, and the difference posts to a rounding account. Cards and the documents themselves stay exact.
- **One mechanism for limits** (§32.7): an action above the limit is refused (`OVER_LIMIT` in the back office); at the POS it is approved with an employee's staff ID and PIN, with limits per POS role (§37, to come).
- **Screens in the desktop client** (decided), written for the register: fast, keyboard and scanner first, not the server-driven forms. They call `/pos/...` routes. The server declares the permissions, texts and value lists in `/meta` as usual.

### 33.2 Stores and registers

`pos_stores`: `site_id` (a `STORE` site, §30.3, unique), `code`, `name`, `walk_in_customer_id`, `default_sales_staff_id` (optional), `return_days` (default 30), `price_adjustment_days` (default 14), `minimum_deposit_percent` (orders and layaways), `no_receipt_price_days` (default 90, §33.10; `max_cash_refund` dropped 2026-12-16), receipt header and footer texts (both languages), `gl_dimension_value_id` (the store's value of a `STORE` dimension, put on every entry the POS posts, so the GL reports by store, §22), standard columns.

- The site must have a default location (§30.3): it is where cash and carry stock leaves from (`SITE_WITHOUT_DEFAULT_LOCATION` when it has none).
- A store without a store record is a site no register sells from: warehouses never get one.

`pos_registers`: `store_id`, `code`, `name`, `has_cash_drawer`, `cash_account_id` (the till's GL account), `is_enabled`, standard columns.

- **Which register a computer is** (replaced 2026-12-12 by workstations, §36): a register gets a `workstation_id` (unique: one register per workstation), and the POS checks that workstation's device key (`X-Device-Key`, `DevicesApi`) instead of a register secret, so a laptop at home can't act as a store's till. There is no `POST /pos/registers/{id}/pair`.
- Hardware (receipt printer, drawer, scanner, customer display) is set up on the workstation (§36.2) and driven by the client: the drawer opens through the printer, and the scanner types.

`pos_setup` (one live row per company, built in step 4a): `safe_account_id`, `over_short_account_id`, `rounding_account_id`, `deposits_account_id`, the accounts the POS posts to beyond the tenders' and the tills' (§33.13).

### 33.3 Sessions and cash

A **session** is one drawer from opening to closing. `pos_sessions`: `register_id`, `status` (`OPEN`, `CLOSED`), `opened_at/by`, `opening_float`, `closed_at/by`, and per counted tender the expected and counted amounts, then over or short. At most one `OPEN` session per register.

- **Open** (`pos.session.open`): the cashier counts the float, by denomination or as a total.
- **Cashiers** (redesigned 2026-12-12, §37): an employee whose POS role gives `pos.sale.make` signs in with their staff ID and PIN, which opens a POS session on the workstation under the store account's session (§37.6), and is switched out the same way. What they may do in the POS is their POS role's, not a user role's. Each transaction records its cashier. The session, and so the drawer, has one accountable person: whoever opens and closes it.
- **Cash movements** (`pos_cash_movements`): `DROP` (to the safe, during the day), `PAID_OUT` (petty expense, `pos.cash.paidOut`) and `PAID_IN` (`pos.cash.paidIn`), each with a reason whose account it posts to (step 9h), `NO_SALE` (the drawer opened without a sale, reason required, `pos.cash.noSale`). Each is printed on a slip, counted in the session's expected cash and posted as it happens (§33.15 step 4b).
- **X report**: the session so far (sales, returns, by tender, by cashier, movements, expected cash). Any time, changes nothing.
- **Close** (`pos.session.close`): open carts must be completed, suspended or voided (an empty one is voided for the cashier, step 4c). The cashier enters what was counted per counted tender **before seeing what was expected** (a blind count). Then the **Z report**: expected, counted, over or short per tender. Over or short posts to the over/short account. Cash goes from the till account to the safe account (or stays in the till as the next float). Cheques and card totals go to their clearing accounts as counted (§33.5).
- A closed session never reopens. A counting mistake found later is a journal entry with a reason.
- Bank deposits (safe to bank, the processor's card settlement less fees) come with the bank module. Until then they are manual journal entries.

### 33.4 Transactions (the cart)

A document (§23), one per customer at the counter: `pos_carts` while it is live, `pos_transactions` once finished (below). A transaction may do several things at once, and completing it creates every document they need, in one database transaction. Built so far (steps 4c to 5c): sales, returns and price adjustments; orders, pickups, gift cards and fees come with steps 9 and 11.

| Activity | Creates |
| --- | --- |
| Products taken now (cash and carry) | a posted sales invoice (no sales order), stock out at the store's default location |
| Products brought back (§33.10) | a posted credit note, stock back at its original cost |
| A new customer order, or changes to one (§33.8) | the customer order, its sales orders and transfer orders and their reservations; a deposit if one is taken |
| Picking up ready order lines | each sales order concerned posted for them (an invoice each), the customer order's deposits applied |
| A payment on a customer order or layaway | a deposit on it |
| Selling or reloading a gift card (§33.7) | a gift card entry (a liability, no tax) |
| A price adjustment (§33.10) | a posted credit note without stock |

- **Live and finished** (V47, 2026-12-25, asked by the user; §35.9): a live cart (`OPEN`, `SUSPENDED`, `QUOTE`) is in `pos_carts` and `pos_cart_lines` (`PosCart`, `PosCartLine`). Completing or voiding it moves its header to `pos_transactions` (`PosTransaction`) and its payments to `pos_payments` (`PosPayment`), each under its id, and deletes the live rows (`PosCartMoveRepository`, which copies every header column both entities have: a field added to a cart that its transaction should keep is added to both).
- **A finished transaction is a header that links what it made**, without lines: its invoice (`invoiceId`), its credit notes and entries (its sales register entry's links, §28.12), its customer order, its payments. The products sold and brought back are the lines of the posted invoice and credit notes, an order's are the order's; a receipt is printed again from them (`PosReceiptRepository.lines`: the sales first, then what came back). What a report or a search asks of the lines is kept on the header: `lineCount`, `returnedTotal`, `adjustedTotal`, `linesApproved`. A voided cart posted nothing: its lines are in its history only, as is who approved a line.
- **A return names a line of the posted invoice** (`returnOfLineId`), of a completed transaction's invoice.
- **On the cart, products and payments are lines of one table** (`lineKind` `PAYMENT`, §33.5), numbered products first, then payments, so the till shows them together. The cart's document reads both but writes the products only (`Document.collection(relation, only)`): payments have their own routes.
- **In the back office**, read-only: `/pos/active-carts` (`posCart`), a cart with its lines table, products and payments, and `/pos/transactions` (`posTransaction`), a header with its payments table. FactBoxes: the customer's balance and statistics on both; on a transaction, the products sold (its invoice's lines), the linked entries (its register entry's links) and its receipt prints. A transaction's history starts at its cart (`historyAlso`).
- **Header**: `registerId`, `sessionId`, `openedByEmployeeId` and `completedByEmployeeId` (the cashier who finalizes it, §33.11), `customerId` (null: walk-in), `salesStaffId` (who the sale is allocated to; each line's default, §33.11), `status` (`OPEN`, `SUSPENDED`, `COMPLETED`, `VOIDED`), `receiptNo` (at completion: gapless per register, the register's id padded to 4 and a 6-digit sequence, `0007-000123`, since codes run to 20 characters), totals, `changeGiven`, `cashRounding`.
- **Lines**: `lineKind` (`SALE`, `RETURN`, `ORDER`, `PICKUP`, `GIFT_CARD`, `PRICE_ADJUSTMENT`, `FEE`, `PAYMENT`), `productId` (by barcode, §32.8, or search), `quantity`, the price and discount fields of §32.5, `salesStaffId`, `locationId` (a sale: the default location, or the floor model's `DISPLAY` location), `returnOfLineId`, `orderLineId`, `forLineNo` and `chargeKind` (fees, §31).
- **Each change is a write** (`PATCH`, scans, the returns and price adjustment routes; no `/calculate`: every change is saved and priced, step 4c): prices from `PricingApi`, promotions, limits (§32.7), taxes (the store's province; for a delivery, the delivery address's, as §28), fees (§31), availability warnings (`InventoryApi.availability`, never blocking a sale of what the customer holds: negative stock follows the location's policy, §30.1).
- **Suspend and resume**: a suspended cart waits for this store's next sessions (a customer who went back to the floor). Voiding an open cart (`pos.transaction.void`, reason) keeps it, audited. Nothing was posted, so nothing is reversed.
- **Holds**: a line may be held until a time (`holdUntil`). That reserves the stock (inventory step 5, `expires_at`) while the cart is suspended. The expiry job releases it.
- **Complete** (`POST /pos/carts/{id}/complete`, `Idempotency-Key`, §22.1): refused unless the payments cover the total (`BALANCE_DUE`, or `CHANGE_NOT_ALLOWED` when a non-cash tender overpays). Then, in one transaction: lock, the receipt number, the documents above through `SalesApi` and `InventoryApi`, the gift card and customer ledger entries, the tenders' GL entry (§33.13), and `COMPLETED`. A retry after a timeout replays the result, so a second click never charges twice.
- **The sales register**: completing writes one register entry (§28.12): the customer order when there is one, the amounts, the invoices, GL entries and customer ledger entries it posted.
- **Post-void**: undoing a completed receipt is a return of the whole receipt (reason `VOID`, approval), not a deletion. Everything posted stays and is reversed by documents.

### 33.5 Tenders and payments

`tender_types` (per company): `code`, `name`, `kind` (`CASH`, `CHEQUE`, `CARD`, `GIFT_CARD`, `STORE_CREDIT`, `ON_ACCOUNT` since 7c1; later `FINANCING`, `OTHER`), `gl_account_id` (cash: the register's own; cards: a card clearing account; cheques: undeposited cheques; gift cards and store credit: their liability), `is_counted` (at close), `opens_drawer`, `gives_change` (cash only), `may_refund`, `is_enabled`. Card brands (Visa, Mastercard, Interac debit, Amex) are tender types of kind `CARD`, so the Z report and the processor's statement match per brand.

While the cart is live a payment is a line of it, `lineKind` `PAYMENT` (V47), its product columns null; once the cart is finished it is a row of `pos_payments` under the same id. On the line: `paymentNo`, `tenderTypeId`, `paymentAmount` (below zero for a refund, step 5a), `paymentReference` (cheque number; card approval code; later the terminal reference and gift card number), `paymentBank`, `cardLast4`, `paymentStatus` (`APPROVED`, `VOIDED`; on a terminal also `PENDING`, `DECLINED`, `CANCELLED`, `TIMED_OUT`), and the approver of a refund on another tender. A payment is added as it is taken (`POST /pos/carts/{id}/payments`, `Idempotency-Key`), so a split payment (part card, part cash) is several lines. The till's `checkout.payments` lists them too, under the same ids. Voiding one before completion is allowed. A card one is voided on the terminal too. Change and rounding are the transaction's, worked out at completion (step 4d), so a voided payment leaves nothing stale.

- **Cash**: when cash settles the balance, the amount due is rounded to $0.05. Change is given only in cash.
- **Cheque**: number and bank required. Above a store limit, approval (with step 7, §37.7).
- **Card, stage 1 (standalone)**: the cashier types the amount on the terminal and records the approval code and last 4 digits. Works with any provider, today.
- **Card, stage 2 (semi-integrated)**: a `CardTerminal` interface (`purchase`, `refund`, `void`, `status`), one adapter per provider. Providers with a cloud API (Stripe Terminal, Moneris Cloud, Global Payments, Helcim) let the server send the amount to the terminal paired with the register and get the result back, with nothing to install at the register. The adapter is chosen with the provider (§33.16).
- **Card on a terminal, mocked** (2026-12-24, client ask; V46): `pos.cardTerminal=MOCK` puts `MockCardTerminal` behind `CardTerminal` (`answer`, `voidPayment`), at every till. The till sends the amount alone; the payment is `PENDING`, then `APPROVED`, `DECLINED`, `TIMED_OUT` (`terminal_message` says why) or `CANCELLED` at the till. Only `APPROVED` counts anywhere; a pending one holds its cart (`PAYMENT_PENDING`). The terminal is asked when the till reads the payment, and before paying, voiding, cancelling and completing, in a transaction of its own so its answer stays even when the request is refused. The mock's answer follows from the amount and the time since `created_at`: no thread, no state, a pending payment outlives a restart. A warning is logged at startup. Default `NONE` (stage 1): with the mock on, card sales post as paid and nobody is charged. **Left for the Moneris adapter**: sending the amount, its calls outside any transaction, what became of a payment that timed out or was cancelled too late, a pending payment no till reads again, which card was read, the terminal of each workstation (`paymentTerminalId`), and a terminal that is down.
- **Gift card and store credit**: the account's number scanned or typed, its balance locked and checked (§33.7).

### 33.6 The customer ledger (minimal receivables)

`customer_ledger_entries`: `customer_id`, `entry_date`, `entry_type` (`INVOICE`, `CREDIT_NOTE`, `PAYMENT`, `DEPOSIT`, `REFUND`), `amount` (signed: what the customer owes is positive), `open_amount`, the document (`source_type`, `source_id`, `source_no`), `customer_order_id` (a deposit's customer order, §33.8; no foreign key, §35.9), `applied_to_entry_id`.

- A cash and carry sale writes the invoice and its payment, applied to each other: nothing stays open.
- A deposit stays open on its customer order until the invoices of its sales orders apply it: each, as it posts, takes from the order's open deposits up to its total, oldest first (proposed 2026-12-14).
- **Moving money between customer orders** (the "voucher" of the first idea): `POST /pos/customer-orders/{id}/deposits/transfer {toOrderId, amount}` (`pos.customerOrder.transferDeposit`), for the same customer or with approval for another. Changing an order doesn't need it: the order is edited and its deposit stays.
- The full receivables (customer balances, statements, ageing, payments in the back office, sales on account) are §28.11's and come later on this table.
- **Built minimal at 4d** (2026-12-15, V19; §33.15 step 4d): `INVOICE`, `CREDIT_NOTE` and `PAYMENT` only, in the base currency, owned by sales (`CustomerLedgerEntry`, `/sales/customer-ledger`, read-only). Every posting writes its entry (a credit note applied to its invoice's); the POS's payment is applied to its invoice. `REFUND` since 5a (each credit note's refund applied to it, so every POS document is settled in full); `DEPOSIT` with step 9; on account (step 7) is the first case leaving an entry open.
- **Due dates and balances** (7a, V27): every entry has a `due_date` (an invoice's due date, any other entry's own date; V27 backfilled them so), for the ageing. A customer's balance is the sum of the open amounts (`CustomerLedgerRepository.balance`).
- **Applications** (7b1, V28): `customer_ledger_applications` (`entry_id`, `applied_to_entry_id`, `amount` above zero, `application_date`, `unapplied_at/by`) is what holds now; `applied_to_entry_id` on the entry stays as written, what it was applied to at posting. One entry may settle many and be settled by many; undoing one keeps its row (`unapplied_at`). Every application changes both entries' `open_amount` in the same transaction, toward zero and never past it (pure `LedgerApplications`, tested with random settle-then-undo runs). Locks: the entries first, in id order, then their applications. V28 backfilled a row for each entry applied before it: what it settled, less what the entries applied to it settled. Entry types gained `PAYMENT_REVERSAL` (a reversed payment's, applied to it for good), source types `SALES_PAYMENT`.

### 33.7 Gift cards and store credit

One model, stored-value accounts, with two kinds:

`stored_value_accounts`: `number` (16 to 19 digits, random, with a check digit; printed as a barcode), `kind` (`GIFT_CARD`, `STORE_CREDIT`), `customer_id` (optional for a gift card; for store credit, required unless printed as a voucher), `balance`, `status` (`INACTIVE`, `ACTIVE`, `BLOCKED`, `CLOSED`), `issued_store_id`, standard columns.

`stored_value_entries`: `account_id`, `entry_type` (`ISSUE`, `RELOAD`, `REDEEM`, `REFUND_TO`, `ADJUST`), `amount`, the transaction or document, `created_at/by`. Append-only. The balance is locked (`FOR UPDATE`) and changed with each entry, as inventory balances (§30.1).

- **No expiry date.** Quebec's and Ontario's consumer protection laws forbid expiry dates on gift cards. A card holds its balance until spent.
- **Selling one is not a sale**: no tax, no revenue; the amount is a liability (gift cards outstanding). Tax applies to what is bought with it.
- **Pre-printed cards**: a batch of numbers is imported `INACTIVE` (`pos.giftCard.manage`) and activated by selling them. A card can also be issued with its number printed on the receipt.
  > Pre-printed cards must be managed by the back office. The POS only redeems or issues cards/vouchers.
- **Store credit** is what a refund turns into when the customer takes credit instead of money (§33.10). It is the "voucher" of the first idea.
- Balance check at the register (`pos.giftCard.read`); blocking a lost card registered to a customer; `ADJUST` only with `pos.giftCard.adjust` and a reason.
- Unspent balances (breakage) are accounted as the accountant says (§33.16).

### 33.8 Customer orders, sales orders and transfer orders

_Redesigned with the user 2026-12-14, before any of it was built: the customer order is what the customer sees, and holds the documents that do the work instead of being one. Replaces "customer orders are sales orders, one document whose lines each name a source"._

| Document | Module, routes | Made by | Holds | Posted table (§35.9) |
| --- | --- | --- | --- | --- |
| **Customer order** | `pos`, `/pos/customer-orders` | the POS only | what the customer ordered, pickup or delivery, the deposit | `posted_customer_orders` once each of its sales orders and transfer orders is posted or closed and its deposits are applied or refunded |
| **Sales order** | `sales`, `/sales/orders` | a customer order, or the back office | the lines of **one source location**, reserved there; the sale itself | each posting (a pickup, a delivery) posts an invoice for the lines that leave, each line whole; fully posted or closed: `posted_sales_orders` |
| **Transfer order** | `inventory`, `/inventory/transfers` (§30.8) | a customer order (pickup), or the back office | goods on their way to the pickup store's `HOLD` location | fully received or closed: `posted_transfer_orders` |

**The customer order** (`pos_customer_orders`):

- **Numbering** (decided with the user 2026-12-23, replacing `CO-{SEQ:6}`): series `CO`, pattern `{STORE:4}{SEQ:6}`, the store's number padded to 4 with no separator (`0003000042`), one counter per store (§21.3), gaps allowed. A store's number is its id, as a receipt's register number is the register's (§33.4).
- **Header**: `orderNo`, `customerId` (required), `storeId` (where it was taken), `staffId`, `salesStaffId` (§33.11), `kind` (`ORDER`, `LAYAWAY`), `fulfillment` (`PICKUP`, `DELIVERY`, §31.4), `pickupSiteId` (any `STORE` site; default the taking store's), the delivery address and `deliveryDate`, `status` (`OPEN`, `PARTLY_FULFILLED`, `FULFILLED`, `CANCELLED`; whether its lines are ready is read live from their reservations, not stored: §33.15 step 9e), totals, `depositTotal` (read-only, from the ledger, §33.6), `balanceDue`.
- **Lines**: the sales line fields with §32.5's pricing, `sourceLocationId`, `promisedDate` (the ETA when the order was taken, §30.6), quantities `ordered`, `ready`, `fulfilled`, `cancelled`, and the sales order line (and transfer order line) that carries it.
- **Taken and changed at the register only** (decided 2026-12-14), through a POS transaction's `ORDER` lines (§33.4). The back office reads customer orders (`posAdmin.customerOrder.read`) and posts their sales orders when a delivery is confirmed, but doesn't change them: a change goes through the customer order, so its sales orders and transfers stay in step.

**Sourcing, and the documents it makes**:

- Each line has a source location. Default: the pickup site's default location (for a delivery, the taking store's) when available there; otherwise `calculate` proposes the site with stock nearest by replenishment (§30.13). The user may choose any location.
- **One sales order per source location** (decided 2026-12-14: each source's sales and cost stay apart). Lines with the same source share it.
- **Pickup, source a sellable location of the pickup site**: the sales order posts from that location. No transfer. The line is ready once reserved.
- **Pickup, source at another site, or a location of the pickup site that isn't sellable** (a back stockroom; decided 2026-12-14: whether a location is sellable decides): a transfer order per source location, to the pickup store's `HOLD` location (§30.3). That source's sales order then posts from `HOLD`, at the transfer's cost (§30.7), so the invoice's one location (§30.8) is `HOLD`. The line is ready when the transfer is received.
- **Delivery**: each sales order posts from its source location. No transfer.
- **Reservations**: a sales order reserves at its source; a transfer order on its shipping side, and on receipt into `HOLD` the reservation moves to the sales order line waiting for it. Short of stock, a line reserves against incoming supply as a backorder (§30.5); until supply exists, it reserves what is available and the rest stays a backorder on the line (decided 2026-12-23). A line may hold several reservations, from stock and from supply on its way (§30.5).
- **Re-sourcing** a line moves it to another sales order (created when needed; one left empty is closed), its reservation released and taken again, its transfer line cancelled. A line whose transfer has shipped can't be re-sourced.

**Deposits** (on the customer order, §33.6):

- **Optional** (decided 2026-12-14). A store's `minimumDepositPercent`, when set, is the least taken unless approved; when it isn't set, no deposit is needed.
- **The account** (decided with the user 2026-12-23): a customer deposits liability account on the POS setup (`depositAccountId`), seeded by `ca-accounts`. Taking a deposit credits it; an invoice applying the deposit debits it. No tax on the deposit itself until the accountant says otherwise (§33.16).
- When a sales order posts, its invoice takes from the customer order's open deposits up to its total, oldest first; the rest is paid at the register (a pickup), paid before delivery as a payment on the order, or left on account (§33.15 step 7).
- An order that ends overpaid is refunded, turned into store credit, or its deposit transferred (§33.6).

**Fulfilling**:

- **Ready for pickup**: when the order (or the part the customer accepts to take first) is ready, the customer is notified (email through the outbox, §18; SMS later).
- **Pickup** at the register: a transaction picks the ready lines and the balance is paid; each sales order concerned posts for them (an invoice each), the deposits applied, and the transaction's sales register entry lists them all (§28.12). A partial pickup posts only what leaves, whole lines of its sales orders (a sales order line never posts in part, decided with the user 2026-12-23); the sales orders stay open for the rest.
- **Delivery**: the lines go to the 3PL (§31.5) from their sources. On delivery confirmation, or when the 3PL takes the goods (a setup choice, §33.16), each sales order is posted in the back office (`sales.salesOrder.post`), each posting writing its sales register entry with the customer order.

**Changes and cancelling**:

- An open customer order is edited at the register: lines added, cancelled, re-sourced, re-priced within the employee's limits. Its sales orders and transfer orders follow. Cancelling a line releases its reservation and cancels its transfer line if not shipped.
- **Cancelling the order** (`pos.customerOrder.cancel`, reason): closes its sales orders and transfers, releases everything, refunds or credits the deposits. It is not a return: nothing was invoiced.

**Sales orders without a customer order** (the back office, `sales.salesOrder.*`): a customer, one source location, lines with §32.5's pricing, reserved at the source, posted into invoices. **No partial quantities** (decided with the user 2026-12-23): a posting takes whole lines, each line posts or doesn't; an order may still post some lines now and the rest later. The same holds for transfer orders. Only a **customer order** posts in parts, since it holds several sales orders and transfers: a partial pickup posts the sales orders, or the lines, that are ready. No deposit: deposits belong to customer orders. A back-office sales order's posting writes its sales register entry like any other (§28.12). **It reserves when saved** (decided with the user 2026-12-23): no separate release step; deleting or closing it releases what is left, and posting consumes what leaves.

**Quotes** (decided with the user 2026-12-23): **at the till only**, a simple toggle on the cart. A cart marked as a quote is saved and printed instead of paid, reserves nothing, and is later turned into a customer order (or a cash and carry sale) by switching the toggle off. No back-office quotes. Decided before step 9c: **the quote's prices hold, with no expiry** (its sale lines keep the price they were saved at, whatever today's); **its own number per store**, `Q{STORE:4}{SEQ:6}`, found by number, customer or date from any store of the company; **a customer is required** (not the walk-in); **the cart itself converts** (no copy: switching the toggle off makes it a sale, and lines may be removed for a partial buy). Built at step 9c (§33.15).

### 33.9 Layaways

A customer order of kind `LAYAWAY` (§33.8): picked up at the taking store, the goods set aside (reserved by its sales orders, or received into the store's `HOLD` location by its transfers) until paid in full.

- A first deposit of at least the store's minimum, then payments at the register whenever the customer comes. An optional schedule of due dates.
- `expiresOn`: after it, the layaway appears on a list (a cue, §23.15 D15) for a manager to extend or cancel. Nothing is cancelled automatically.
- **Pickup only when `balanceDue` is zero.** Then the invoice, as any pickup.
- **Cancellation**: the payments refunded, less a cancellation fee (a fee product, §31) when the store's policy has one. Provincial consumer protection rules on layaway fees are to check before setting it (§33.16).
- Physically setting the goods aside may also move them to the store's `HOLD` location (§30.3; not sellable, no negative stock), with a transfer within the site. The reservation is what counts; the move only tells staff where they are.

### 33.10 Returns, refunds and price adjustments

_Decided with the user 2026-12-16, before step 5 (§33.15): the permissions are `pos.return.make`, `pos.return.noReceipt`, `pos.return.late`, `pos.refund.otherTender`, `pos.transaction.postVoid`, `pos.price.historical` and `pos.price.adjust`, each given or approved through `TillApprovals` (no `mayUseHistoricalPrice` or `mayAdjustPrice` on the POS role); no cash refund limit; a return without a receipt refunded on any tender; a return's amount and taxes are the original line's (below), for the back office's credit notes too._

**With a receipt** (`pos.return.make`): the receipt is found by its number (a barcode on the receipt), by customer, or by date and amount. Each returned line points at the line sold (`returnOfLineId`):
- quantity at most what was sold less what was already returned;
- price: what was actually paid per unit, after its discounts and its share of the document discount (§32.5), with the original tax as calculated then (§19's snapshots): the line's amount and each of its taxes pro rata of what remains of them, and the return of the last units takes exactly what remains, so a line returned in full, in one go or several, nets to zero to the cent (decided 2026-12-16; §28.7's credited lines, built at step 5a);
- stock: back at its original cost (`appliesToEntryId`, §30), to the location the cashier picks by condition: the store's stock, or its `DEFECTIVE` location;
- fees: a returned item's assembly fee is credited with it (`forLineNo`). The delivery fee is a policy question (§31.7);
- past the store's `return_days`: `pos.return.late`, or approval.

**Without a receipt** (`pos.return.noReceipt`, or approval): the lowest price of the store's last `no_receipt_price_days` (`PricingApi.lowestPrice`), taxed at today's rates, the stock back at the current average; refunded on any tender the cashier chooses (decided 2026-12-16, replacing "store credit only").

**How the money goes back**: the server proposes the tender types the original receipts were paid with, up to what each kept. Another tender type, or more than the originals kept on one, needs `pos.refund.otherTender` or an approval (decided 2026-12-16). A card is refunded on the standalone terminal (§33.5 stage 1): the cashier records its approval code and last 4 digits, as for a payment; any card. Gift cards and store credit come with step 11. No cash refund limit (`max_cash_refund` dropped 2026-12-16).

**Exchanges**: a return and a sale in the same transaction. The customer pays or gets back the difference.

**Post-void** (`pos.transaction.postVoid`, or approval; decided 2026-12-16): a return of a whole receipt, reason `VOID`, refunded exactly to its tenders, only while the session it was completed in is open. After its close, it is a return.

**Price adjustment** (a later drop): within the store's `price_adjustment_days` of the sale, if today's price is lower than what was paid, a `PRICE_ADJUSTMENT` line credits the difference per unit still held (a credit note without stock, `pos.price.adjust`), refunded as above. Built at step 5c (decided with the user 2026-12-17): what was paid is what remains of the posted invoice line per unit still held (after its discounts and earlier credits), the units held are those sold less the returns posted and in the cart, so a return after an adjustment gives back the adjusted price and a second drop may be adjusted again; past the window it is refused, and no approval lifts that.

**A past price** (honouring an ad, a quote or a flyer): the historical price action on a line (`pos.price.historical`, or approval) picks a date, takes `PricingApi.price` on that date, and records `priceDate` and a reason (§32.5). Built at step 5c: any day before today, a `PAST_PRICE` reason required, the dated price the line's list price (so not an override; discounts measured from it), always checked against the cost.

### 33.11 Staff, sales staff and commissions

Every sales document (invoices, credit notes, orders, POS transactions) records two people (decided with the user 2026-12-06):

| Field | Who | Rules |
| --- | --- | --- |
| `staffId` | **who made the sale**: the user who finalized it (the cashier at the register, the clerk who posted it in the back office) | a user; set by the server when the document is completed or posted, read-only. Not `created_by`: a cart started by one cashier and finished by another records the second |
| `salesStaffId` | **who the sale is allocated to**, for sales figures and commissions | a sales staff member (below); on the header and on each line (default: the header's). **Required** on every line of a sale before it completes or posts (decided with the user 2026-12-06): `REQUIRED` on save of a POS transaction or order, on posting of an invoice or credit note |

So a cashier finalizes a sale for a salesperson who helped the customer on the floor: the cashier is `staffId`, the salesperson `salesStaffId`, and the commission goes to the salesperson. One order can also credit two sales staff, line by line. Closes §28.11's "no salesperson".

- **Sales staff are employees** (since 2026-12-12, §37; they were `sales_staff`, `/sales/sales-staff`): the staff ID typed or scanned at the register (a badge), the name, the user account if any (an outside rep may have none), the home store, the commission plan. `salesStaffId` keeps its name and points at an employee.
- **Defaults for `salesStaffId`**: the order's, for an order picked up; else the cashier's own sales staff record if they have one; else the store's default. The register asks for it when none applies.
- **Changing the allocation** after posting (a sale credited to the wrong person) is `sales.sales-staff.reassign`: it moves the commission entries (a negative and a positive), audited, and never touches the posted document's amounts.
- **`commission_plans`**: `basis` (`NET_SALES`, excluding tax and fees; or `MARGIN`, the net sales less their cost), `earned_on` (`INVOICED`, default; or `PAID`), rates by product category or product (a fee category at 0%).
- **Commission entries** are written when an invoice or credit note posts, one per line with a sales staff member (`commission_entries`: sales staff, document line, basis amount, rate, commission), with the rate as it was then. A return writes the negative, so it claws back. An order earns nothing until it is invoiced, so a cancelled order never paid a commission.
- **Report**: commissions per sales staff member and period, and sales per staff (who rang them up) for the store's figures, with drill-down to the lines (§23.15 C10). Paying them is payroll's, outside the ERP for now.

**As built (2026-12-06, V34)**, on sales invoices and credit notes (orders and the POS reuse it when they come):

- **Sales staff** are employees since 2026-12-12 (`Employee`, `/staff/employees`, `staff.employee.*`, §37); `SalesStaff` and `/sales/sales-staff` are gone. Sales read them through `StaffApi` (`employees`, `ownEmployee`), and `SALES_STAFF_DISABLED` names the `employeeNo` in its `code` param.
- **Commission plans** (`CommissionPlan`, `/staff/commission-plans` since 2026-12-12, in the `staff` module; were `/sales/commission-plans`; a document with its `rates`, `staff.commissionPlan.*`): `code`, `name`, `basis` (`CommissionBasis`: `NET_SALES` only), `earnedOn` (`CommissionEarnedOn`: `INVOICED` only), `defaultRatePercent` (0 to 100, 4 decimals); each rate (`CommissionPlanRate`) names a `productCategoryId` **or** a `productId` (`RATE_TARGET_REQUIRED`), each once per plan (`DUPLICATE_RATE`), with `ratePercent`. A line's rate: its product's, else its category's, else the default (`Commissions.rate`, pure).
- **On the invoice**: header `salesStaffId` (editable on a draft) and `staffId` (read-only: the user who posted it; written by posting as `posted_by`). Lines `salesStaffId`: null means "the invoice's"; posting writes on each line the member that applied, so a posted line always names one. A **new** invoice saved without `salesStaffId` gets the creator's own enabled sales staff record, if any (`calculate`, only when the document has no id); `GET /sales/invoices/new` shows it too. A member **newly named** (header or line) must be enabled (`SALES_STAFF_DISABLED`, `code`); one already saved stays. An unknown id is the generic `INVALID_REFERENCE`.
- **Posting** (`CommissionPostingService`, called by `SalesPostingService`): every line needs an enabled member, its own or the invoice's: `422 lines[i].salesStaffId: SALES_STAFF_REQUIRED` / `SALES_STAFF_DISABLED`, checked with the other refusals before anything is written. Then one `commission_entries` row per line (`CommissionEntry`, kind `POSTING`): the member, the plan, the basis = the line's `lineAmount` converted at the posting's rate and rounded to the base currency **line by line** (so a foreign invoice's bases may differ from the GL's revenue by a cent), the rate, and the commission = basis x rate, rounded. A credit note's basis and commission are negative: a claw-back at the member's rate when it posts (not the rate of the credited invoice: credit note lines are not linked to the invoice's).
- **Reassigning** a posted invoice or credit note (`POST /sales/invoices/{id}/reassign-sales-staff {"salesStaffId", "lineNo"?, "version"?}`, the record action `reassignSalesStaff`, `sales.salesStaff.reassign`, `CommissionService`): one line, or every line and the header. For each line, what it earned the other members (net, by member) is reversed and the new member earns the same basis at their plan's rate today (kind `REASSIGNMENT`, dated the document's date so the period's figures move); a line with no entries (posted before V34) earns from its amount at the invoice's rate. The amounts never change; the invoice's version moves on; audited `SALES_STAFF_REASSIGNED` with the fields that moved. Refusals: `409 NOT_POSTED` on a draft, `409 VERSION_CONFLICT` (with `current`), `422 salesStaffId: REQUIRED` / `INVALID_REFERENCE` / `SALES_STAFF_DISABLED`, `422 lineNo: UNKNOWN_LINE`. Moving to the member who already has it changes nothing.
- **Entries** are read-only: `/sales/commission-entries` (`QUERY`, `GET`; `sales.commission.read`), never updated or deleted.
- **Reports** (`CommissionController`): `salesCommissions` (`/sales/reports/commissions?from&to&salesStaffId`, `sales.commission.read`): per member, net sales (the bases) and commission, with totals, by entry date; a row opens the member's entries for the period. `salesByStaff` (`/sales/reports/sales-by-staff?from&to`, `sales.invoice.read`): per user who posted, invoices, credit notes and net sales in the base currency (from `base_subtotal`); a row opens those documents. Names come from `UserDirectory`.
- Not built: splitting one line between members, `MARGIN` (needs the cost of goods sold, inventory step 6) and `PAID` (needs payments), the store's default member and the order's (they come with the POS and orders), dated plan rates (an entry keeps the rate it was earned at, which is what history needs).
- Tests: `SalesCommissionsMySqlTest` (the creator's default, kept when named, none for a user who isn't sales staff; `SALES_STAFF_REQUIRED` and `SALES_STAFF_DISABLED` on save and at posting, a member disabled after the save; the product, category and default rates, a line's own member, free text, a member without a plan; a USD invoice's basis in CAD; a credit note's claw-back; moving one line then the whole invoice, nothing moved twice, the audit; the refusals and the permission; both reports; plans' and members' uniqueness), `CommissionsTest` (rates, bases, rounding). The other sales tests seed a sales staff record per user so their invoices post.

### 33.12 Permissions

Declared by `pos` and `sales`. Since 4f, a cashier without the void, reprint, paid out or no sale permission is approved by an employee whose POS role has it (staff ID and PIN, §32.7, §33.15 step 4f):

| Permission | Allows |
| --- | --- |
| `posAdmin.setup.*`, `posAdmin.tenderType.*`, `posAdmin.store.*`, `posAdmin.register.*` (declared 2026-12-14) | the POS setup in the back office (step 4a). Not `pos.*`: those are POS-role-only and user roles refuse them (§37.5) |
| `pos.session.open`, `pos.session.close` (declared 2026-12-14) | open and close a drawer |
| `posAdmin.session.read` (declared 2026-12-14) | sessions, cash movements and their reports in the back office |
| `pos.sale.make` (declared 2026-12-12) | sell on an open session (cashier); signs in to the POS (§37.6) |
| `pos.transaction.void` (declared 2026-12-15) | void an open cart that has lines (an empty one needs nothing) |
| `posAdmin.transaction.read` (declared 2026-12-15) | carts and their lines in the back office |
| `pos.return.make`, `pos.return.noReceipt`, `pos.return.late` (renamed 2026-12-16, three segments, §37.5) | returns, without receipt, past the window |
| `pos.refund.otherTender` (2026-12-16; replaces `pos.refund.cash-over-limit`, dropped with `max_cash_refund`) | a refund on a tender type the original receipts weren't paid with, or above what they kept on it |
| `pos.transaction.postVoid` (2026-12-16) | undo a completed receipt while its session is open (§33.4) |
| `pos.account.overLimit` (declared 2026-12-22, step 7c1) | charge a sale to the account of a customer without one, or beyond their credit limit |
| `pos.cheque.overLimit` (declared 2026-12-22, step 7c2) | take a cheque above the store's cheque limit |
| `pos.price.historical`, `pos.price.adjust` (declared 2026-12-17, step 5c) | a past price; a price adjustment. Permissions only: no `mayUseHistoricalPrice` or `mayAdjustPrice` on the POS role (decided 2026-12-16) |
| `pos.cash.drop`, `pos.cash.paidIn`, `pos.cash.paidOut`, `pos.cash.noSale` (declared 2026-12-14) | drawer movements (renamed camelCase 2026-12-14: permission names take no hyphens) |
| `pos.giftCard.read`, `.manage`, `.adjust` | balances; import and block; adjust |
| `pos.customerOrder.make`, `.cancel`, `.transferDeposit`, `.depositOverride` | customer orders and layaways, at the register only (§33.8) |
| `posAdmin.customerOrder.read` | customer orders in the back office, read-only |
| `sales.salesOrder.*`, `.post` | sales orders in the back office, and posting a customer order's (a delivery) |
| `sales.register.read` | the sales register (§28.12) |
| `pos.report.read` (declared 2026-12-14) | X and Z reports at the till, the electronic journal |

Discounts, price overrides and sales below cost are not permissions but limits per role (§32.7): on the POS role at the till (§33.15 step 4f).

`pos.receipt.reprint` (declared 2026-12-16, step 4e) allows a receipt copy.

### 33.13 What posts to the GL

All in the company's base currency, with the store's dimension value (§33.2):

| Event | Debit | Credit |
| --- | --- | --- |
| Cash and carry sale | tender accounts (till, card clearing, cheques, gift card liability) | revenue and taxes (the invoice, §28.5); COGS / inventory (inventory step 6) |
| Return | revenue and taxes; inventory / COGS | tender accounts, or store credit liability |
| Price adjustment (step 5c) | revenue and taxes (a `PRICE` credit, no stock) | tender accounts |
| Deposit on an order or layaway | tender accounts | customer deposits (liability) |
| A sales order posted (picked up or delivered) | customer deposits, and tenders for the balance | revenue and taxes; COGS / inventory |
| Gift card sold | tender accounts | gift cards outstanding (liability) |
| Paid out | the expense account | till |
| Session close | safe (cash dropped and counted), over/short | till |
| Cash rounding | rounding account or till | till or rounding account |

The invoice posts its own entry (as today). The POS posts one entry per completed transaction for its tenders, so each receipt has its entries in Navigate (§23.15 C12). Should the GL grow too fast with many registers, the tenders' entries could be summarized per session at close instead. That would be a setup choice, not a redesign.

### 33.14 Receipts

- A receipt model (JSON) per completed transaction, printed by the client on the thermal printer (§29's step 9), in the customer's language: store, register, staff (the cashier), sales staff, lines with discounts and the approval marks, taxes with the registration numbers, tenders and change, the receipt number as a barcode, the return policy text.
- **Gift receipt**: the same without prices. **Reprint**: marked "COPY". **Email** through the outbox, later.
- The **electronic journal**: every completed and voided transaction, with its sales register entry (§28.12), searchable per store, register, session and cashier (`pos.report.read`).
- Built 2026-12-16 (V20, §33.15 step 4e): the server also lays the receipt out in the printer's columns, so the client only adds the printer's commands; every print is recorded, and a reprint needs `pos.receipt.reprint`.
- **The server writes the printer's bytes** (2026-12-22, V29, with the user when the first printer came, an Epson TM-T88V on USB to a Mac): the print answer carries `escpos`, the whole job in base64, and `printer`, where it goes (the workstation's queue or address). The client is a pipe: it hands the bytes to the print queue or the TCP socket and knows no ESC/POS. Why: a new printer model, a layout change or the drawer's rule ships with the server; the Mac app needs no USB code, no driver and no native module (a raw CUPS queue, `lp -o raw`).
  - `EscPos` (shared, pure) writes Epson's command set: reset, code page 16 (Windows-1252, which holds French), bold and double size switched only when they change, CODE128 centred with its text below and 2 or 3 dots a module as the paper allows, the drawer's pulse (ESC p, pin 2), the partial cut. A control character in text (a product's name, a footer) prints as a space, so no text can send a command. `ReceiptEscPos` (pos) turns a `ReceiptLayout` into a job; 12 dots a column gives the paper's dots for the barcode.
  - **The drawer opens** on an original receipt with a payment (or a refund) whose tender type has `opens_drawer`, cash and cheques unless changed (only cash until step 9h), when the workstation's `cashDrawer` is `RECEIPT_PRINTER`, its pulse first, so it opens while the paper prints. A copy or a gift receipt never opens it. A replayed print (Idempotency-Key) answers the same bytes: the client that retries never printed the first.
  - **Paper width**: `MM_80_512` (42 columns) beside `MM_80` (48): 80 mm paper is 576 dots on most printers but 512 on Epson's TM-T88 line, whose standard font then holds 42 characters. 48 columns there wraps every full line.
  - **The test page** (`POST /devices/workstations/current/test-print`, `WorkstationTestPage`): a ruler as wide as the columns, the accents, bold, large, a barcode, the drawer's kick when one is wired, in the caller's language; nothing recorded.
  - Not yet: the printer's status (paper out, cover open; `lp` only says the job was queued), the company's logo as a raster image (the width enum knows the dots it will need).

### 33.15 Implementation order

Each step is usable on its own and merged on its own. A built step keeps here only what the code and API_GUIDE don't say: what it is, where it lives, and the decisions behind it. The route contracts are API_GUIDE §13j to §13r; the tables are the migrations.

**Built**

1. **Prices** (§32.9 steps 1 and 2): dated prices, price changes, shelf labels, product barcodes. Done 2026-12-06.
2. **Discounts, limits and approvals** (§32.9 step 3) and **staff and sales staff** on sales invoices (`staffId`, `salesStaffId`, §33.11), with commission plans and entries. Done 2026-12-06.
3. **Inventory step 6**: sales invoices and credit notes move stock and post COGS (§30.11 step 6). Done 2026-12-14 (V14).
   - **3b Posted invoices and the sales register** (§28.12, §35.9). Done 2026-12-15 (V18). Posting moves a draft into `posted_sales_invoices` with the same ids (`SalesRepository.movePosted`); `/sales/posted-invoices` is read-only; every posting writes a `sales_register_entries` row with its links (`SalesApi.register` for the POS). Decisions: register amounts are signed (a credit note's negative) and in the base currency; the register's `staff_id` is the user who posted (the POS's cashier is on the cart); a posted invoice's history includes its draft's (`EntityEndpoints.historyAlso`); read-only documents are locked (`registerReadOnly`); factboxes, cues and statistics read the posted table. `CANCELLED` is set when an invoice is credited in full (since 5a).
4. **POS core** (split 2026-12-14 into 4a to 4f). The till routes work on the register of the request's workstation (`X-Device-Key`, `TillService`) and its open session, with the POS session's employee.
   - **4a Setup**. Done 2026-12-14 (V15). `/pos/setup`, `/pos/tender-types`, `/pos/stores`, `/pos/registers` under `posAdmin.*` (the plan's `pos.store.manage` would have been POS-role-only, §37.5), and the `pos` setup profile: the POS accounts, five tender types, the CASHIER and SUPERVISOR roles. Cash has no account (it posts to the register's till); a register is set up by hand, since its till account is its own. Permissions are declared by the step that checks them, so a role never lists one nothing checks.
   - **4b Drawer sessions**. Done 2026-12-14 (V16). `PosDrawerService` under `/pos/drawer`: open with a float, drops, paid ins and outs, no sales, X report, blind-count close and Z report. Each movement posts its own entry at once; the close posts one entry of overs and shorts and the cash to the safe. Two drawer settings are kept: the workstation's `cashDrawer` (how it is wired) and the register's `hasCashDrawer` (whether the till counts cash); a mismatch is a warning when the session opens, not a refusal.
   - **4c Cart**. Done 2026-12-15 (V17). A cart is a document (`Document.of(PosTransaction.DEF)`) saved through `DocumentEndpoints` and priced on every write by `CartCalculationService`; no `calculate` route, since every change is saved. Scans coalesce into lines (same product and unit, no sales staff of their own, no past price); refused scans come back in `rejected`, never dropped. Suspend, resume on any register of the store (priced again), void with a `VOID` reason. The register catalog pages products and barcodes by an opaque keyset cursor, not a time, so no row is lost across a page break. The till routes are `/pos/carts`; `/pos/transactions` is the back office's read-only entity.
   - **4d Pay and complete**. Done 2026-12-15 (V19). `PosCheckoutService`: payments in cash (rounded to $0.05, with change), cheque and card (approval code and last 4), voids, and `complete`, in one transaction under an `Idempotency-Key`: the receipt number (gapless per register), the invoice (`SalesApi.postSale`), the tenders' entry with the store's dimension, the customer ledger (§33.6, built minimal here) and the register entry. Decisions: "straight into the posted tables" goes through a transient draft posted in the same transaction, so posted invoices keep one id sequence and one pipeline; the sale and its payment are two entries, receivables netting to 0 per receipt; change and rounding are the cart's, worked out at completion, not a payment's; the checkout state is never stored, it is worked out from the approved payments on every answer (`Tendering`).
   - **4e Receipt**. Done 2026-12-16 (V20), server only. `PosReceiptService`: the receipt as a JSON model and laid out as text in the printer's columns (`ReceiptLayout`), so the desktop only adds ESC/POS; every print recorded, so the server decides what is a copy (`pos.receipt.reprint`); gift receipts; the back office's preview; the electronic journal at the till. Plain spaces only; accents kept for the client to encode.
   - **4f Approvals at the till**. Done 2026-12-16 (V21). Limits on the POS role (`CartLimits`), discounts and price overrides on the cart (`CartDiscounts`, the sales invoice's rules), and approvals for the permissions a cashier lacks (`TillApprovals`). The approval travels inline: the refused request is sent again with `approval: {employeeNo, pin}`; it counts on the till's sign-in throttle and its PIN is left out of idempotency hashes. Limits are checked after the save, on what the server priced, in the same transaction; what was saved stays while it doesn't grow, with its approver. The refusal is `APPROVAL_REQUIRED` (the back office's `OVER_LIMIT` has no approval to offer); below cost never shows the cost.
   - **Acceptance test for 4d and 4e**: `PosDayInTheStoreMySqlTest` (2026-12-16), a whole day checked to the cent: reports, receipts, invoices, register, GL by account, stock, customer ledger, journal.
5. **Returns** (split 2026-12-16 into three branches; the decisions are in §33.10).
   - **5a Returns with a receipt, and refunds**. Done 2026-12-17 (V22). Receipts found at the till (`PosReturnService`, any store of the company); `RETURN` lines priced from what remains of the posted invoice line (`SalesApi.quoteReturns`, `CreditPricing`), the same rule for back-office credit notes (`creditKind`, §28.7); refunds as payments below zero, on the original tender types up to what each kept, else `pos.refund.otherTender`; one credit note per original invoice and location, the stock back at its cost, commissions clawed back; a `REFUND` in the customer ledger; `posted_line_id` on every completed line. Earlier refunds reduce what a tender may take back.
   - **5b Exchanges, post-voids, returns without a receipt**. Done 2026-12-17 (V23). Sales and returns in one cart, the cart's discount on the sale lines only, each document settled in full in the ledger and the tenders' entry carrying the net. **One approval per save** (`PosCartService.checkApprovals`): what the save needs (return permissions by kind, limits beyond the cashier's) is worked out first, then one approver checked once. Post-voids open a locked cart giving back a whole receipt, on its register while its session is open, refunded to its tenders only, no further approval. Returns without a receipt priced at `PricingApi.lowestPrices` over `no_receipt_price_days`, taxed today, an unlinked credit note per location, any tender. Returns and post-voids counted on the X and Z reports; `GET /sales/posted-invoices/{id}/creditable-lines` for the back office.
   - **5c Price adjustments and past prices**. Done 2026-12-17 (V24). A `PRICE_ADJUSTMENT` line (reusing `return_of_line_id`) credits what remains of the invoice line less the units still held at today's price (`CreditPricing.Credit.priceDownTo`), its taxes pro rata; refused past `price_adjustment_days` with no approval to lift it; posted as a `PRICE` credit without stock, after the line's returns. A sale line at a past price takes `PricingApi.price` on that date as its list price (not an override), needs a `PAST_PRICE` reason and `pos.price.historical`, is always checked below cost, keeps its own approver (`priceDateApprovedByEmployeeId`) and posts its date to the invoice line. Adjustments counted on the X and Z reports. Decisions while building: a post-void after an adjustment gives back what remains and isn't `ALREADY_RETURNED`; a `priceDate` of today is cleared in the request body, since the client's values are written over what `calculate` computes (below).

6. **Units with conversions** (split 2026-12-18 into 6a to 6c).
   - **6a Products and their units**. Done 2026-12-18 (V25). `units_of_measure.decimals`; `product_units` (a ratio per product and unit, `isSellable`, `isPurchasable`); `products.sales_unit_id` and `price_unit_id`; `product_barcodes.unit_of_measure_id`. The arithmetic is `shared.UnitConversion` (`toStock`, `priceFrom`, `costFromStock`, `fits`), pure, so any module uses it; `ItemsApi.units` gives a product's units, defaults and decimals to any line (`ProductUnits.priceIn`), and `CodeMatch` the unit a scan is in. Decisions: **a product is a document** (`DocumentEndpoints`, `units` its collection, `ProductService` its `DocumentRules`): a product priced per board foot needs its FBM line in the same request, which a separate child resource couldn't give. **The price unit is chosen on create and then fixed** (always in `_meta.locked`), except that a sales or price unit that was the stock unit follows a change of the stock unit (allowed until the product moves stock), so a product made in the wrong unit can still be corrected. A unit line can't name the stock unit; a line the defaults or a barcode use stays (`UNIT_IN_USE`). New units default to 0 decimals; units made before V25 keep 4, so no existing quantity is refused.
   - **6b Sales lines**. Done 2026-12-18 (no migration). Cart lines (`CartCalculationService.fillUnit`) and back-office invoice and credit note lines (`SalesInvoiceService.fillUnit`) are in the unit they name, else the scan's (`CodeMatch`) or the sales unit, with that unit's ratio copied from `ItemsApi.units` and kept while the line keeps its unit (and product); prices per the price unit through `UnitConversion.priceFrom` (`CartCalculationService.converted` is gone; `CartReturns.TodaysPrice` carries the price unit for adjustments); below cost through `costFromStock` (`CartLimits.LineState` carries the line's unit and ratio, and a line changing unit is never "kept"); scans and returns without a receipt add only to a line of their unit; decimals per unit on scans, `PATCH`, the returns route and invoice lines; the catalog sends `salesUnitId`, each product's sellable `units` and each barcode's unit; the receipt prints the unit of a line not in the stock unit even for one. Decisions while building: **a unit change reprices the line** and drops its price override, unless the same request sends the price (the old override was in the old unit). **A credited line keeps its unit**, on the cart and on credit notes: `UNIT_AS_SOLD`, a code of its own because error texts are per code and `NOT_APPLICABLE`'s French text speaks of tenders. **A value the client sent on a new line is never set again by `calculate`**: a new line's computed values are all "server" values on insert, so setting the client's unit back made it `READ_ONLY`. A line whose unit isn't one of the product's gets no ratio and no price, and validate refuses it.
   - **6c Inventory journals, price changes, shelf labels**. Done 2026-12-19 (V26). Journal lines gain `unitOfMeasureId`, `unitQuantity`, `stockQuantity` (V26 sets lines made before to the stock unit, 1 = 1): any unit of the product, the stock unit by default, the ratio kept while the line keeps its product and unit (`InventoryJournalService.fillUnit`, the sales pattern); the negative stock warnings count in the stock unit; posting moves `JournalLineRow.stockQuantity` at `stockUnitCost` (`UnitConversion.costToStock`, new). Price change lines and `product_prices` gain `price_unit_id` (read-only; written with each dated price from the product, which can't change it), and the margin and `BELOW_COST` compare `newPrice` with the cost converted to the price unit (`costFromStock`). Shelf labels print the sales unit's price, and when the units differ each price with its unit, the price unit's in small type. Decided with the user 2026-12-19: **a journal line's `unitCost` is per the line's unit** (what the counter types for what they count); **journals don't check the unit's decimals** (counts and corrections may need half a piece; inventory keeps 4 decimals), only a line that converts to less than 0.0001 of the stock unit is `ZERO`; **a price change line's `unitCost` stays per the stock unit**, as the product holds it, only the margin and the warning are converted.

**What steps 4 and 5 taught us** (2026-12-17). Patterns the next steps reuse, and traps already hit once:

- **A till feature** is a route on `/pos/carts/...` or `/pos/receipts/...` taking `pos.sale.make`, its own permission checked in the service through `TillApprovals.requireOrApprove`, or inside `checkApprovals` when a cart save needs it, so one approval still covers the whole save. Policy numbers are columns on `pos_stores` (`return_days`, `price_adjustment_days`, `no_receipt_price_days`). A new permission is declared by the step that checks it, and added to `PosRolesMySqlTest`'s lists.
- **Cart saves go through `DocumentEndpoints`**: `calculate` runs before the field checks, and **a value the client sends is written over what `calculate` computes**. A field the server must clear or override when the client sent it is normalised in the request body (`PosCartService.todayIsNoPastPrice`); a field the server always sets is read-only on its line kind (`READ_ONLY` when sent). `Draft.set(..., (Object) null)` for a null that isn't money: plain `null` picks the `Money` overload and throws.
- **Completion posts through `SalesApi`** (`postSale`, `postCredit`, `postReturn`) in the cart's transaction, every document settled in full in the customer ledger, one tenders' entry carrying the net, one register entry linking them all. A new document kind (on account, deposits, gift cards) is another posting call and another ledger entry type, not a new pipeline.
- **Credits are priced from what remains** (`CreditPricing`, in order, the last units taking the rest), so any later credit of a sale (a deposit refund, a layaway cancellation) nets to zero to the cent with what came before.
- **Each kind of cart is counted on the X and Z reports** under `sales` (`returns`, `postVoids`, `priceAdjustments`), and the receipt marks its lines (`isReturn`, `isPriceAdjustment`, `priceDate`) with a `receipt.*` label.
- **Tests**: one end-to-end `Pos*MySqlTest` per step, built on `PosExchangesMySqlTest`'s helpers (`openTill`, `signIn`, `sell`). Prices are seeded by SQL into `product_prices`; a product's unit cost is master data (`unitCost` on the product), not the stock's, so a below-cost test sets it. A new migration is registered in `MigrationChecksumsTest`.

**Still open from the built steps**

- The invoice's own GL entry carries no store dimension (sales posting takes none; the tenders' and session entries do).
- `CASH_DRAWER_NOT_WIRED` shows only when a session opens: record rules give no warnings on the register itself.
- The 150 ms scan-to-price target (§33.17) is not measured: it needs the store's network.
- No PST number on the company yet (PST provinces later); emailing a receipt waits for the outbox (§18).
- On the desktop: printing the original right after `complete` (the server writes the bytes since 2026-12-22, §33.14).
- An employee changing their own PIN (§37.7). Cheque limits per store are built (7c2).

**Next**

7. **Sales on account and the receivables**: the `ON_ACCOUNT` tender, credit limits per customer, balances and statements, payments on account at the register and in the back office (§33.6, §28.11), and cheque limits per store (from 4f). The customer ledger is already there (V19: `INVOICE`, `CREDIT_NOTE`, `PAYMENT`, `REFUND`, applied entries); today every POS document is settled in full at completion, and on account is the first case that leaves one open. Learned in step 5: a return, post-void or price adjustment of a sale paid on account gives back to the account first (it reduces the open invoice, no money out), so `ON_ACCOUNT` is a tender that "kept" its amount for the refund rules (`LoadKeptByTenderOperation`, `refundApprover`).
   - **Decided with the user 2026-12-19**, before any of it was built:
     - **Who may buy on account**: a customer with a credit limit set (0 included). A NULL limit now means "no account" (it meant "no limit" before), so an `ON_ACCOUNT` tender or a back-office invoice for such a customer is refused (`NO_CREDIT_ACCOUNT`) unless the override below applies. The walk-in customer never buys on account.
     - **Over the limit** (balance, the open entries, plus the new amount, above the limit): at the till an approval (`pos.account.overLimit`, staff ID and PIN, `TillApprovals`); in the back office, posting refused unless the user holds `sales.invoice.overCreditLimit`. The same permission lets a back-office invoice go to a customer without an account.
     - **Due dates**: `paymentDays` on the customer (net days), else the company default on the sales setup (30). A back-office draft's due date may still be changed; a sale on account at the till takes it from the customer.
     - **Applying a payment**: oldest due date first by default; the user may name the entries and amounts instead. What is left stays open as a credit on the account, applied later. A credit (a return of a sale on account whose invoice is already paid) stays open the same way.
     - **Back-office payments**: a posted document `sales.payment`, gapless series `PAY-{SEQ:6}`, naming a **payment method** (per company: cheque, transfer, cash..., each with its GL account, such as undeposited cheques or the bank). Debit the method's account, credit receivables.
     - **Statements**: an activity statement for a period (opening balance, each entry with a running balance, closing balance, the ageing at the foot), JSON and PDF (§29) in the customer's language, one customer or every customer with a balance.
     - **Ageing**: by due date, fixed buckets: not yet due, 1 to 30, 31 to 60, 61 to 90, over 90 days past due.
     - **Cheque limits**: `pos_stores.cheque_limit` (NULL: none), per cheque; above it `pos.cheque.overLimit` or an approval.
     - Kept as defaults: everything on account is in the base currency, as the ledger already is; foreign-currency payments and their exchange differences come later.
   - **7a Balances and credit limits in the back office**. Done 2026-12-19 (V27). `customers.payment_days`, `sales_setup.default_payment_days` (30 for existing setups; a new one's default is the entity's), `customer_ledger_entries.due_date`; a draft's due date from the customer's terms, else the setup's, else 30 (`SalesInvoiceService.fillDueDate`); the customer's balance as the hidden report `salesCustomerBalance` and a FactBox on customers and invoices; the credit check (`CustomerCreditService`, pure `CreditCheck`, `SalesApi.creditCheck` for 7c) when a back-office invoice posts, after the rate and before the number, never for a credit note or a POS sale (`ownEntry`). Decisions while building: **the refusals are `409 NO_CREDIT_ACCOUNT` and `OVER_CREDIT_LIMIT`**, codes of their own rather than the discounts' `OVER_LIMIT` (a 422 on a field, and error texts are per code); their amounts are in the message, since a top-level error carries no params (§28.11). **The check locks the customer (`CustomersApi.lock`) and reads the balance `FOR SHARE`**: under REPEATABLE READ a check that waited for the lock would otherwise read its older snapshot, and two invoices posted at once both passed. No draft warning yet (it would need the rate on every save); the overdue figure has no drill-down (a report's drill-down may not use today's date).
   - **7b Payments in the back office**, split with the user 2026-12-19 into 7b1 and 7b2.
   - **7b1 Payments, applications and reversals**. Done 2026-12-19 (V28). `payment_methods` (code, name, GL account, sort order, enabled; `ca-accounts` seeds CHEQUE and TRANSFER on 1010; a setup step), `sales_payments` (`SalesPayment`, `SalesPaymentService`, `/sales/payments`), `customer_ledger_applications` (§33.6), `POST /sales/customer-ledger/{id}/apply` and `/unapply`, unapplying one application, and the reversal. Decisions: **posted on create** (with the user): no draft, one `POST` with an `Idempotency-Key`, refusals before the number is taken; the generic create form posts to it (`declareWrite`). **Reversal in 7b1** (with the user): it covers NSF (no NSF fee yet); it undoes the payment's applications, posts the mirror GL entry on the reversal date (`GeneralLedgerApi.reverse`, §22.7), writes a `PAYMENT_REVERSAL` entry applied to the payment's, so both are settled and the balance is back; that application can't be undone (`ENTRY_REVERSED`). **Applications**: none given, oldest due date first; a list, exactly those; `[]`, none; what is left stays open as a credit. An invoice can be applied to open credits too. **A payment writes no register entry** (`SALES_PAYMENT` is a ledger source only); 7d's payments at the till will. **A customer without an account, or disabled, may still pay.** A customer with any ledger entry can't be deleted (`customerHasInvoices` counts them). Roles: AR_CLERK posts and applies, not reverses; SALES_MANAGER and CONTROLLER reverse; CONTROLLER manages payment methods. Tests: `LedgerApplicationsTest`, `SalesPaymentsMySqlTest` (two payments of one invoice at once settle it once).
   - **7b2 Statements and the ageing report**. Done 2026-12-19 (no migration: the V19 and V27 indexes serve it). The reports `salesCustomerStatement` and `salesAgeing` (`CustomerStatementController`, `CustomerStatementService`), pure `StatementLines` (the running balance) and `Ageing` (the buckets), the rebuilt open amounts in `CustomerLedgerRepository.openAt`; the statement's PDF (`pdf/customer-statement.html`), one customer or several joined. Decided with the user before building: **the ageing takes an `asOf` (the work date by default) and ages what was open that day**, rebuilt from the entries and the applications in force then, so a month's end keeps its figures and ties to the receivables account; **the statement lists the period's entries only**, a reversed payment and its reversal both shown, not what settled each; **"every customer with a balance" prints each statement on its own and joins them** (§29.8), 30 per call; **no new permission**: both read `sales.customerLedger.read`, which every role concerned already holds. Decisions while building: **an application counts from its `application_date`** once both its entries are dated by then, until `unapplied_at` (as a day in the company's zone); **a reversed payment's applications count as undone from the reversal's date**, since the reversal undoes them when it is made (`unapplied_at` today) but takes effect on its own date: without it, a day between the two saw the payment applied twice. **A credit left open ages by its own date** like any entry, so the buckets add up to the balance. **Statement lines** are the entries dated in the period by date then id, a `charge` or a `credit` each, the due date on invoices only, a `description` in the reader's language ("Facture INV-000031"), each opening its ledger entry. **`from` defaults to the first of `to`'s month**, so the ageing's row drill-down passes only `customerId` and `to` = `asOf`: a parameter, never today (the trap 7a hit). **The PDF is in the customer's language** (theirs, else `companies.default_language`), `language` overrides; it prints the customer's current address (a statement freezes nothing). Without `ids`, the bulk print takes the customers whose balance at `to` isn't zero (credits included) by customer number, `offset` and `X-Next-Offset` paging them; unknown ids are skipped and named as in bulk print. Platform: `EntityEndpoints.sendPrinted(ctx, rc, jobs, manyTitle)` with `PrintJob(language, page)` prints pages that aren't records (§29.8); `printLanguage`, `ReportParams.from` and `BulkActions.ids` / `object` became public for module routes; `CustomersApi.customers` reads many customers at once. Tests: `AgeingTest`, `StatementLinesTest`, `CustomerStatementsMySqlTest` (the rebuilt ageing compared with today's open amounts on a far date, an application made later, one undone later, a payment reversed later but dated earlier, the PDFs through Gotenberg).
   - **7c On account at the till**, split with the user 2026-12-22 into 7c1 and 7c2.
   - **7c1 The tender, the check, the open invoice, the receipt**. Done 2026-12-22 (V30). `TenderKind.ON_ACCOUNT` (no account: `TenderTypeRules`, `NO_ACCOUNT_FOR_KIND`; the `pos` profile's `ACCOUNT`), paid through `PosCheckoutService.pay` like any non-cash tender, `reference` the customer's purchase order; `pos.account.overLimit`; `SalesApi.dueDate` and `Sale.dueDate`; the cart's `on_account_amount`, `account_due_date`, `account_balance`; `Receipt.Account` and its lines in `ReceiptLayout`. Decisions while building: **the check runs when the payment is taken**, where the cashier can still get an approval (the till's inline `approval`, recorded on the payment's `approved_by_employee_id`, as a refund's), **and again at completion** under the customer's lock, since another till or the back office may have raised the balance meanwhile; an approved on-account payment, or a cashier holding the permission, skips the second check; otherwise `409` and the payment is voided and taken again. A cart with payments can't change, so its customer is the one checked. **The refusals are field errors at the till** (`tenderTypeId: NO_CREDIT_ACCOUNT`, `amount: CREDIT_LIMIT_EXCEEDED` with the amounts), not the back office's 409 `OVER_CREDIT_LIMIT`, whose French text speaks of an invoice. **No account and no GL line for the tender**: the invoice's own entry already debits receivables, so the tenders' entry credits receivables only with the money taken, and the open invoice is what is owed; `paidAmount` and the register's `paid` are the money, `onAccount` the rest. **The balance on the receipt is stored at completion**, not read when printing, so a copy shows the counter's figures. **The walk-in never buys on account** (`CUSTOMER_REQUIRED`). Left to 7c2: a return, post-void or price adjustment of such a sale refunds on its other tenders only and leaves the invoice open (a post-void of a receipt with an on-account tender can't complete), and `ON_ACCOUNT` on a refund is `TENDER_NOT_SUPPORTED`. Tests: `PosOnAccountMySqlTest`, `ReceiptLayoutTest`.
   - **7c2 Returns of a sale on account, and cheque limits**. Done 2026-12-22 (V31). `ON_ACCOUNT` as a refund tender, capped like any by what the receipts kept on it (`LoadKeptByTenderOperation` already counted on-account payments); `ACCOUNT_FIRST` in `PosCheckoutService.refundApprover`; `pos_stores.cheque_limit` (`PosStore.CHEQUE_LIMIT`, on `TillRegister`) and `pos.cheque.overLimit`; a return cart takes its receipt's customer (`OriginalLine.invoicedCustomerId`). Decisions while building: **nothing new in sales**: a credit note is already applied to its invoice's open amount when it posts (`RecordLedgerEntryOperation`), so giving back to the account is only leaving out the ledger refund for that part (spread over the cart's credit notes in order) and the receivables line of the tenders' entry; when the invoice is already paid the credit note stays open as a credit on the account. **The account first is enforced at the till** (`422 tenderTypeId: ACCOUNT_FIRST`, `params.left`), with `pos.refund.otherTender` or its approval to give money first, since what the customer owes should go down before cash goes out. **A return cart without a customer takes the customer of the first receipt brought back** (as a post-void does), so its refund may go to their account and the receipt names them. **The cheque limit is per cheque, on sales only**, its approval recorded on the payment like the others. A cash refund of a sale on account approved before 7c2 (or now with the approval) leaves the credit note applied to the invoice and the ledger refund open: the balance is right, the entries less tidy. Tests: `PosOnAccountMySqlTest` (a return in two parts, the account then the cash; a post-void of a sale all on account; the cheque limit), `ReceiptLayoutTest`.
   - **7d Payments at the register**: a cart that only takes a payment on account, applied as 7b, counted on the X and Z reports and printed. Done 2026-12-22 (V32). `pos_transactions.account_payment` (`PosTransaction.ACCOUNT_PAYMENT`, a writable header field: `POST /pos/carts {customerId, accountPayment}`), priced and checked in `CartCalculationService` (`ACCOUNT_PAYMENT_ALONE`, `CUSTOMER_REQUIRED` on `customerId`); `PosCheckoutService.completeAccountPayment`; `SalesApi.payOnAccount`; `Receipt.Account.payment`; `sales.onAccount` and `sales.accountPayments` on the X and Z reports. Decisions while building: **a cart of its own**, with a customer and no lines (its total is the amount), rather than a line kind or a mix with a sale: a sale on account and a payment in one cart would settle each other, and completion stays two separate paths. **No new permission**: taking money toward an account is a sale's work (`pos.sale.make`). **Paid in money only** (`NOT_ON_ACCOUNT`); cash gives change, cheques keep the store's limit. **Applied like a back-office payment without applications** (oldest due date first, `ApplyLedgerEntryOperation`), what is left open as a credit; any customer may pay, with or without a credit limit, as in 7b1. **The tenders' entry credits the sales setup's receivables account**, the one the invoices debit; no invoice, no credit note. **The register entry records it with no sale** (`total` 0, `paid` the money, `onAccount` the payment below zero), so the register's `onAccount` nets to what the customers owe from the till. **Not a sale on the X and Z reports**: `sales.transactions` and `total` leave payments out, `accountPayments` counts them; their tenders are in the expected amounts like any other. **No post-void** of a payment receipt (`ACCOUNT_PAYMENT_RECEIPT`): before completion its payments and the cart are voided; after it there is no undo yet (the back office's reversal is for `sales_payments` only). Reversing a payment taken at the till, and paying out a credit balance there, are left for later, with the refund tenders' rules. Tests: `PosOnAccountMySqlTest` (two invoices, a payment settling the first and part of the second, change given, an overpayment left as a credit, a customer without an account, the X report, the refusals), `ReceiptLayoutTest`.
8. **Tax-exempt customers and sales**: an exemption on the customer or the sale, its certificate number kept on the invoice (for example a First Nations status card), in the tax engine (§19). Returns and adjustments already give back the taxes as charged, so an exempt sale comes back without tax by itself; a return without a receipt is taxed today and takes the cart's exemption. Decided with the user 2026-12-22: **exempt by kind of tax** (types, §19.7), the **status card and exports** as the seeded types, **any cashier** may give one at the till, a **walk-in** needs no customer record as long as the transaction keeps the type, number and holder, and **no rule on delivery** (training). Split into 8a and 8b.
   - **8a Types, customers, back-office invoices**. Done 2026-12-22 (V33). As §19.7 describes. Decisions while building: **the exempt kinds go in the tax request, not as a line's group**, so a credit note's lines priced from the invoice's (§28.7) and the computed ones agree. **The customer's exemption is copied onto the document**, never read at posting, so the posted invoice keeps what was charged; only its expiry is checked again at posting, when the document carries the customer's own number. **The report reads `sales.invoice.read`**, not the customer ledger's: it lists invoices.
   - **8b At the till**. Done 2026-12-22 (V34). `pos_transactions.tax_exemption_code`, `_number`, `_holder`. **Filled like an invoice's**: a new cart with a customer takes theirs while it holds today and its type is enabled; a cart changing customer whose exemption wasn't touched takes the new one's, or none (the walk-in has none); one given or cleared by the cashier stays. The type's kinds come off every line's taxes, so the new lines of an exchange are exempt too; lines returned with a receipt keep the taxes their sale charged. **Checks** (`422`): `taxExemptionCode: REQUIRED` for a number or holder alone, `UNKNOWN_TAX_EXEMPTION`, `TAX_EXEMPTION_DISABLED` when newly chosen, `taxExemptionNumber: REQUIRED` when the type requires one, `taxExemptionHolder: REQUIRED` without a customer or for the walk-in (the transaction keeps what an audit asks, decided with the user), `NO_TAX_TO_EXEMPT` on a payment on account. **Completing** posts it on the cart's invoice (`SalesApi.Sale.taxExemption`) and on the credit note of the returns without a receipt; a post-void's or a receipt return's credit note mirrors its invoice (8a). **The receipt** prints the type's name, the number and the holder after the taxes (`receipt.taxExemption`, none on a gift receipt). **X and Z reports**: `sales.taxExempt {transactions, total}`, the total before tax. Decisions while building: **no `pos` permission and no approval** (any cashier, decided with the user; `pos.sale.make` is enough), so the plan's `pos.tax.exempt` was dropped; **the expiry is not checked at completion**: the cart takes only a card that holds today, and a card typed by the cashier is the cashier's to check.
9. **Inventory step 5 (reservations)**, then **sales orders** (back office: one source location, reservations, posting in parts into invoices, posted sales orders), then **quotes** that become customer orders, then **customer orders** at the register sourced from the sellable locations of the taking store, picked up there or delivered: one sales order per source location from the start, optional deposits, the deposit transfer, pickup and partial posting, holds, posted customer orders (§33.8). Returns already work per posted invoice and location, so an order posted in parts is returned invoice by invoice with no change; a customer order is the first cart that doesn't complete into an invoice, so it needs a completion of its own next to `PosCheckoutService.complete`.
   Split with the user 2026-12-23 (each on its own branch). Decided first: short of stock, a line reserves what is available and the rest stays a backorder (§30.5); a back-office sales order reserves when saved; quotes at the till only, a toggle on the cart; customer order numbers `{STORE:4}{SEQ:6}`, per store, no separator; deposits on a liability account on the POS setup, untaxed (§33.8).
   - **9a Reservations** (inventory step 5). Done 2026-12-23 (V35). As §30.5 describes: `inventory_demands` and `inventory_reservations`; `InventoryApi.demand` / `release` / `demandLines`, `Movement.reservedFor`, `PostingResult.reservationWarnings` (`RESERVED_STOCK_TAKEN`); `ReservationService` and the `inventory.reservations.allocate` job (every minute), the pure `Allocation`; `QUERY /inventory/demands` and `/inventory/reservations`, read-only (`inventory.reservation.read`: SALES_MANAGER, INVENTORY_CLERK, STORE_MANAGER). How it got there, all on 2026-12-23: first designed as one reservation per line and location; redesigned with the user as demand and supply pairs against single receipts, which needed entry application (built and merged as 9a1) and per-receipt reservations (built as 9a2, never merged), with the open entries' and reservations' ids kept as JSON on every balance for the locks; then judged too complex by the user and replaced, before any of it was applied anywhere, by **supply at the location level and a job that allocates** (the user's idea): documents only say what they want, one writer decides. Decided with the user: **oldest order first**, **free stock only** (no reshuffling), **no answer at save** (the line is `PENDING`, "waiting" at the till, until the job's run). Decisions while building: **reservations are current state** (no status, no history: the demand line has the status); **the job skips lines being saved** (`SKIP LOCKED`) rather than wait; **`reserved` stays on the balance**, written with the reservations under its lock, so availability didn't change; **the posting gives a reserved line's reservation up at once**, so stock isn't counted twice until the next run; **no expiry** until POS holds. 9a1's fix to the balance lock stays (§30.12). Tests: `AllocationTest` (oldest first, free stock only, cuts and gone lines, the newest give up first, lines being changed, 2000 random runs), `InventoryReservationsMySqlTest` (waiting then decided, what comes in, cuts and releases at the next run, a line removed and added back in one transaction, a reserved posting, a cash sale's warning and the newest order losing, the job not waiting for a document being saved, the refusals, eight documents, four sales and three job runs at once, the lists; after every test each balance's reserved is the sum of its reservations).
   - **9b Back-office sales orders** (`/sales/orders`, `sales.salesOrder.*`): one source location, lines priced as §32.5, reserved when saved, posted into invoices (stock, COGS and the register entry through the invoice's posting, the reservations consumed), closing, `posted_sales_orders` (§35.9). Split with the user 2026-12-23 into 9b1 to 9b3. Decided: **no partial posting** on a sales order or a transfer order: each posting takes whole lines, a line posts or doesn't; partial posting belongs to customer orders, which hold several sales orders and transfers (§33.8).
     - **9b1 The order**. Done 2026-12-23 (V36). `sales_orders` and `sales_order_lines`, `SalesOrder` and `SalesOrderLine`, the generic document routes under `/sales/orders`, `SalesOrderService`. Numbered `SO-{SEQ:6}` (document type `sales.order`, series `SO`, gaps allowed) when first saved. Priced, discounted and taxed by the invoice's own rules (`SalesInvoiceService`, given the order's date field and no due date), so the order's header and lines name their fields as an invoice's. `locationId` is required, the setup's default on a new order; `orderDate` the work date when left out. **Reserved when saved**: `SalesOrderService.onChange`, subscribed to the order's `EntityChanged` (published in the save's transaction once its lines are written), sends `InventoryApi.demand` the inventory lines in the stock unit at the order's location, or `release` once it is deleted; `ordered_at` is the order's `created_at`, so changing an order keeps its place in the queue. `GET /sales/orders/{id}/reservations` gives each line's `demandLines`. Roles: `sales.salesOrder.*` for AR_CLERK and SALES_REP (SALES_MANAGER has `sales.**`), read for ACCOUNTANT and STORE_MANAGER. Decisions while building: **`DocumentEndpoints` now calls `RecordRules.assignOnCreate`** on a new document's save, once its checks passed, so neither a calculation nor a refused save takes a number; **the event, not a hook of its own**, as the product's first price already does (§9): the order's row is locked by the save, which is what `demand` asks of its caller; **the queue's time is the order's creation**, not its `orderDate`, which may be any day. Tests: `SalesOrdersMySqlTest` (numbered, dated, priced, waiting then reserved; short of stock a backorder and the oldest order first; a deleted order's stock going to the next; a changed line waiting again, a removed line and a new location giving stock back; services and text lines reserving nothing; the refusals).
     - **9b2 Posting**. Done 2026-12-23 (V37). `POST /sales/orders/{id}/post` (`sales.salesOrder.post`; not SALES_REP's), body optional: `version`, `lineIds` (left out: every line not posted yet), `postingDate` (left out: the work date). `SalesOrderService.post` locks the order and its lines (`FOR UPDATE`), writes an invoice draft of the chosen lines with the order's prices, discounts and shares of its discount, and posts it through the invoice's own posting (`SalesPostingService.postOrder`): taxed on its date, its `INV-` number, stock and cost of goods sold, the GL entry, commissions, the customer ledger and the credit check, due after the customer's payment days. Each line's stock leaves with its reservation (`Movement.reservedFor`, through `SalesStockService.move`); the order lines name the posted invoice line they went out on (`postedInvoiceId`, `postedInvoiceLineId`, `postedAt`); the audit entry `POSTED` is on the order; the lines left want what they wanted. The register entry is the order's (`SALES_ORDER`, its id and number, linking the invoice, the GL entry and the ledger entry): one per posting. `post()`'s `ownEntry` flag became a `Source` (POS, INVOICE or a sales order's lines). Refusals: `409 ORDER_NOT_OPEN`, `VERSION_CONFLICT` (with the order as it is), `NOTHING_TO_POST`; `422 lineIds[k]` `NOT_A_LINE_OF_THE_ORDER` (or given twice), `LINE_ALREADY_POSTED`; the invoice posting's own, on the order's line paths. Decisions while building: **an order with a posted line no longer changes** (`RECORD_LOCKED` on PATCH and DELETE): its lines' amounts and shares of its discount are what the invoices charged, and editing the rest would spread the discount again over lines already invoiced; what is left is posted later, or closed (9b3); **each invoice rounds its own taxes**, so an order posted in several invoices may total a cent more or less than the order showed (the subtotals add up exactly); **the order's prices hold**, not the posting date's: the customer was quoted them; **free-text lines post** like any invoice line (a delivery charge). Tests: `SalesOrdersMySqlTest` (all lines at once: the invoice, the stock and its reservation gone, the register entry, nothing left to post, the order locked; some lines now and the rest later, each whole, the discount's shares, the posting date, a stale version, unknown and posted lines).
     - **9b3 Closing and the posted orders**. Done 2026-12-23 (V38). `posted_sales_orders` and `posted_sales_order_lines` (§35.9: the active ids kept, no `deleted_at`), `PostedSalesOrder` and `PostedSalesOrderLine` (every field read only), `GET`/`QUERY /sales/posted-orders` read only under `sales.salesOrder.read`, the history starting at the active order's (`historyAlso`). An order is **done** when its last line posts (`POSTED`, in that posting's transaction: the answer says `"done": true` and gives the order from the posted table) or when it is **closed** (`POST /sales/orders/{id}/close`, `sales.salesOrder.close`, body optional `{version, reason}`, the reason at most 255 characters): `CLOSED`, its lines not posted moved with it (`postedInvoiceId` null), their reservations released (`InventoryApi.release`; the stock is free at the job's next run). The posted order keeps `completedAt`, `completedBy` and `closeReason`; the audit entry `POSTED` or `CLOSED` is on it (`CompleteOrderOperation`). Removed lines are deleted with the active rows, as an invoice's. Refusals: `409 ORDER_NOT_OPEN`, `VERSION_CONFLICT`; `404` once the order has moved. Decisions while building: **an order never posted may be closed**, to keep it rather than delete it; **closing needs its own permission**, given with `sales.salesOrder.*` (AR_CLERK and SALES_REP: a rep closes what the customer no longer wants, without posting anything). Tests: `SalesOrdersMySqlTest` (the last posting moving the order with its lines' ids and leaving no active row; closing what is left, its reservation gone at the next run, the reason and its length, a stale version, closing twice; closing an order never posted; the history across the move).
   - **9c Quotes**. Done 2026-12-23 (V39). `pos_transactions.is_quote` (`isQuote`, the toggle, writable in the start body and by `PATCH`), `quote_no`, `quoted_at`, `quoted_by_employee_id`, `quoted_on`; `pos_transaction_lines.quoted_on`; status `QUOTE`; receipt kind `QUOTE`; series `QT`, `Q{STORE:4}{SEQ:6}` (document type `pos.quote`, parameter `STORE`, gaps allowed). **While `isQuote`**: a customer other than the store's walk-in (`customerId: QUOTE_CUSTOMER_REQUIRED`), sale lines only (`lines[i].lineKind`, `accountPayment: NOT_IN_A_QUOTE`), no payment, completion or suspension (`409 CART_IS_QUOTE`). **Saving** (`POST /pos/carts/{id}/quote {note, version}`, `pos.sale.make`): `409 NOT_A_QUOTE`, `EMPTY_CART`; the number once (the store it was first saved at), status `QUOTE`, off the register, audited `QUOTED`; its `SALE` lines not quoted yet get `quotedOn`, the session's business date. **A quoted line keeps its list price as saved** (`CartCalculationService.quoted`: the stored `listPrice` and `priceUnitPrice`) on every later save, its conversion to a sale included; a new unit or another price date prices it again and drops `quotedOn`; a scan never adds to it, as to a past price. Taxes are always today's: a quote states the price, the sale is taxed when made. **Found** by `GET /pos/carts/quotes` (company-wide, newest first, by `quoteNo`, `customerId`, `from`/`to`), read by `GET /pos/carts/{id}`, **resumed** at any store (`POST /pos/carts/{id}/resume`: a quote of another store moves to the register's, its location and place of supply cleared for the calculation to take the new store's), printed (`POST /pos/carts/{id}/receipts`: kind `QUOTE`, never a copy, so no `pos.receipt.reprint`; a gift receipt is `409 NOT_COMPLETED`; the back office's preview too) or voided (`pos.transaction.void`, as a suspended cart). Switched off and completed, the sale keeps `quoteNo` and its receipt prints "From quote ...". Decisions while building: **no permission of its own** (a quote binds the store to prices the cashier could charge anyway); **a quote is never suspended**, it is saved; **a reopened quote may be edited and saved again**, keeping its number, its new lines quoted at that save's prices; **quotes don't count on the X and Z reports** (nothing is sold). Turning a quote into a customer order comes with 9d. Tests: `PosQuotesMySqlTest` (saved, numbered, printed twice, found and resumed at another store after a price rise at its prices, a line added at today's price and quoted at the next save, switched back, paid and completed with the quoted price on the invoice; the refusals; a saved quote voided from another store).
   - **9d Taking a customer order at the register**, split with the user 2026-12-23 into 9d1 (the order) and 9d2 (deposits). Decided before 9d1: **a cart-level toggle** (`isOrder`, as `isQuote`: the whole cart is an order or a sale, no `ORDER` line kind); **pickup or delivery**: picked up at the taking store, or delivered (an address, a requested date), the delivery posted in the back office through its sales orders' post; **sources** are the taking store site's sellable locations only; **the customer order has its own lines** (`pos_customer_order_lines`), each linked to the sales order line that carries it.
   - **9d1 The order**. Done 2026-12-23 (V40). `pos_transactions.is_order` (`isOrder`, writable in the start body and by `PATCH`), `fulfillment` (`PICKUP`, the default, or `DELIVERY`), `requested_date`, `delivery_address_*` (line1, line2, city, province, postal code, country), `customer_order_id`; a `SALE` line's `locationId` is its source while the cart is an order. **While `isOrder`** (`CartCalculationService.checkOrder`): not a quote too (`isOrder: NOT_WITH_A_QUOTE`), a customer other than the store's walk-in (`ORDER_CUSTOMER_REQUIRED`), sale lines only (`NOT_IN_AN_ORDER`), a line's source a location of the store's site (`LOCATION_OF_ANOTHER_SITE`), enabled and sellable (`LOCATION_NOT_SELLABLE`); a delivery takes its customer's address when it names none, needs a street, city, province and postal code (`REQUIRED`), and is **taxed where it goes** (`placeOfSupply` "CA-" and its province; a pickup, or a sale, the store's). Switched back to a sale, the cart drops its order fields and its lines' sources; given to a sale they are `NOT_APPLICABLE`. Paying was `409 CART_IS_ORDER` in 9d1 (it takes the deposit since 9d2). **Completing** (`PosCheckoutService.completeOrder`; `409 ORDER_CUSTOMER_REQUIRED`): its receipt number, the customer order (`pos_customer_orders`, status `OPEN`, series `CO`, `{STORE:4}{SEQ:6}`, document type `pos.customer-order`, parameter `STORE`, gaps allowed) with the cart's amounts, then **one sales order per source location** (a line's, else the cart's), placed by `SalesApi.placeOrder`: written as the cart priced it (its prices, discounts and shares of the cart's discount), taxed on its own (so orders split from one cart may differ from it by a cent), numbered from `sales.order`, audited `CREATED`, reserved at once (`InventoryApi.demand`); then the order's lines, each with its source, sales order and sales order line (no foreign key to them: a done sales order moves to its posted table). The cart is `COMPLETED` with `customerOrderId`, and no invoice, GL entry, customer ledger entry or register entry: nothing is sold yet. **A sales order made by a customer order** (`sales_orders.customer_order_id`, `customer_order_no`, kept on the posted order) is read and posted in the back office (a delivery), but not changed or deleted (`locked`), nor closed (`409 PART_OF_A_CUSTOMER_ORDER`): it changes and closes with its customer order (9e, 9f). **X and Z reports leave order carts out** (`is_order = FALSE`): they come back with their deposits in 9d2. The receipt titles "CUSTOMER ORDER", prints its number, pickup or the delivery address, the requested date; no return policy, no tenders. Back office: `/pos/customer-orders` and `/pos/customer-order-lines`, read-only (`posAdmin.customerOrder.read`); the transaction's "Customer order" section. Statuses `PARTLY_FULFILLED` and `FULFILLED` come with 9e, `CANCELLED` with 9f. Tests: `PosCustomerOrdersMySqlTest` (an order from two sources completed into its customer order and two reserved sales orders, its receipt, the X report without it, the close refusal; a delivery to Ontario taxed there; the refusals and a switch back to a sale).
   - **9d2 Deposits**. Done 2026-12-23 (V41). Decided with the user: deposits are taken **at taking and later** (a cart of its own paying on an existing order); the store's `minimumDepositPercent` applies to **the order's total, taxes in**, and below it completion needs `pos.customerOrder.depositOverride` or an approval; deposits are paid in **any tender but on account, up to the order's total** (cash may still give change). Decided while building: **`DEPOSIT` customer ledger entries are left out of the customer's balance, ageing, statements and applications** (`CustomerLedgerRepository`, `LedgerApplications.settles`): their money credits the deposits liability, not receivables, so only the order's invoices apply them (9e); and **a receipt that took an order or a deposit is not post-voided** (`409 ORDER_RECEIPT`: cancelling comes with 9f). V41: `pos_transactions.deposit_order_id`, `order_payment` (a deposit cart: the order and its total, like `account_payment`), `deposit_amount` (what the cart left as a deposit), `deposit_approved_by_employee_id`; `pos_customer_orders.deposit_total`. **On the order's cart** (`completeOrder`): the deposit is what its payments kept less the cash rounding, no `BALANCE_DUE`; `409 DEPOSIT_BELOW_MINIMUM` (params `minimum`, `deposit`). **A deposit cart** (`depositOrderId`, `orderPayment`; `CartCalculationService.checkOrderPayment`: `REQUIRED`, `MUST_BE_POSITIVE`, `ORDER_PAYMENT_ALONE`, `NOT_FOUND`, `CUSTOMER_ORDER_NOT_OPEN`, `ORDER_OTHER_CUSTOMER`, `DEPOSIT_EXCEEDS_BALANCE`; its customer the order's by default) is paid in full and completed by `completeOrderPayment`, which locks the order (`FindOrderToPayOperation`) and checks again. **Either way** (`takeDeposit`): `SalesApi.recordDeposit` (a `DEPOSIT` entry below zero, `customerOrderId` set), the tenders' GL entry crediting the POS setup's `depositsAccountId` (`409 POS_SETUP_INCOMPLETE` without one), a register entry (`depositTaken`), `AddDepositOperation` (the order's `depositTotal`, audited `DEPOSIT`). `ON_ACCOUNT` on either cart is `422 NOT_ON_ACCOUNT`. **X and Z**: order and deposit carts count in neither `transactions` nor `total`, but their change and cash rounding count (their tenders always did), and `sales.deposits` counts the deposits. **Receipt**: "Deposit", "Deposits to date" (the order's deposits up to this receipt, so a copy says the same) and "Left to pay"; a deposit cart's titles "DEPOSIT" with "Payment on the order" in place of lines. Tests: `PosCustomerOrdersMySqlTest.depositsAreTakenWithTheOrderAndLater` (the minimum and its approval, `NOT_ON_ACCOUNT`, the GL entries, the ledger and the balance, the receipts, `ORDER_RECEIPT`, a later deposit with change, its refusals, the X report).
   - **9e Fulfilling**. Done 2026-12-23 (V42), in one step. Decided with the user: **a line is ready when its sales order line is fully reserved** (no partial readiness); **no ready notification** for now; **the rest of a pickup goes on account only for a customer with an account** (the till's usual checks: `NO_CREDIT_ACCOUNT`, the credit limit and its approval). Decided while building: **a pickup is a cart of its own** (`409 PICKUP_ALONE`: no lines, returns, deposits, account payments, order or quote with it); **pickups happen at the store that took the order** (`409 ORDER_OF_ANOTHER_STORE`) and **only for `PICKUP` orders** (`409 NOT_A_PICKUP`: a delivery is posted in the back office through its sales orders); **readiness is read live** from the sales order lines' reservations (`InventoryApi.demandLines`), so the statuses `PARTLY_READY` and `READY` were dropped: an order is `OPEN`, `PARTLY_FULFILLED`, `FULFILLED` (or `CANCELLED`, 9f); **deposits are applied by sales posting** for any sales order of a customer order, the oldest first, up to the invoice (`ApplyDepositsOperation`), at the till and in the back office alike; **a deposit's application is not undone** (`409 DEPOSIT_APPLIED` on unapply: 9f's cancelling or transfer handles it); **what is left to pay** on an order is its total less its deposits less what its invoices took beyond the deposits applied (`OrderToPay.balance`), and deposits are taken on a `PARTLY_FULFILLED` order too. V42: `pos_transactions.pickup_order_id`, `pickup_total` (what the pickup's invoices come to), `deposit_applied`; `pos_customer_orders.deposit_applied`; `pos_customer_order_lines.pickup_transaction_id` (the pickup cart holding it), `invoice_id`, `invoice_no`, `fulfilled_on`. **Choosing** (`PosPickupService`; `GET /pos/carts/pickup?orderNo=` reads an order with each line's reserved quantity, `ready`, `fulfilled` and `heldByCartId`; `POST /pos/carts/{id}/pickup {version, orderId, lineIds}`): the lines asked (`422 lineIds[i]`: `NOT_A_LINE_OF_THE_ORDER`, `LINE_FULFILLED`, `LINE_IN_ANOTHER_CART`, `LINE_NOT_READY`) or every ready line (`409 NOTHING_READY`), held by the cart (`HoldPickupOperation`, audited `PICKUP`; released when the cart is voided or picks again); the cart takes the order's customer and is quoted per sales order (`SalesApi.quoteOrderLines`: the invoice each would make today), the deposits held paying first: `pickupTotal`, `depositApplied`, `total` the rest. **Completing** (`completePickup`, the order locked): `BALANCE_DUE`, `CUSTOMER_ORDER_NOT_OPEN`, each held line still ready (`409 LINE_NOT_READY`), on account through the usual checks; each sales order's lines posted (`SalesApi.postOrderLines`, its invoice and ledger entry, the deposits applied in the ledger) and the totals checked against the cart (`409 PICKUP_CHANGED`); one GL entry (the tenders kept and the deposits account debited, receivables credited less what goes on account); the invoices paid in the ledger as far as the money goes; a register entry (`customerOrderId`, `depositApplied`); `RecordFulfilmentOperation` (the lines' invoice and date, the order's `depositApplied` and status, audited `FULFILLED`). **A delivery** posted in the back office publishes `CustomerOrderLinesPosted` (sales does not know the POS): `PosDeliveryService` moves what was applied from the deposits account to receivables (a GL entry, source `pos.customer-order`) and records the fulfilment. **X and Z**: pickups are not counted as sales (they are invoices of orders already taken): `sales.pickups` `{transactions, total, depositApplied}`; their tenders count in the drawer. **Receipt**: titled "PICKUP", the order's lines taken, "Invoiced" and "Deposits applied" above the total left to pay; no post-void (`ORDER_RECEIPT`). Tests: `PosCustomerOrdersMySqlTest.aPickupTakesWhatIsReadyTheDepositsPayingFirst` (readiness after the allocation job, `PICKUP_ALONE`, `LINE_NOT_READY`, `LINE_IN_ANOTHER_CART` released by a void, the deposit applied and the rest paid in cash, `PARTLY_FULFILLED`, the GL entry, `DEPOSIT_APPLIED`, the receipt, the X report, the rest on account once restocked, `FULFILLED`) and `aDeliveryIsPostedInTheBackOfficeItsDepositsApplied`. Also fixed: "Deposits to date" on a receipt counted deposits completed in the same second as the order's cart.
   - **9f Changes and the end of an order**, split with the user 2026-12-23 into 9f1 (the end of an order) and 9f2 (editing an open order: adding lines, re-sourcing, re-pricing).
   - **9f1 The end of an order**. Done 2026-12-23 (V43). Decided with the user: **cancelling happens in a change cart** (like a pickup: an empty cart takes the order, the lines to cancel, and completes; a refund is paid out in the same cart); **what the deposits hold beyond the open lines goes back in tenders or is transferred to another order** (no store credit before step 11); **a cancellation is final** (no undo). Decided while building: **a change cart is a cart of its own** (`409 CHANGE_ALONE`); **an order is changed at any store**, unless the POS setup's `orderChangesAnyStore` (decided with the user: a setting, true by default) is off, then only at the store that took it (`409 ORDER_OF_ANOTHER_STORE`); **nothing of the order changes before the change cart completes** (decided with the user): choosing writes only the cart (its amounts) and a hold on the order's lines (`change_transaction_id`, like a pickup's), and payments are rows of the cart, so a reload or a closed app finds the cart and its payments again (`GET /pos/carts/current`) and no step is skipped (the permission or approval, and the re-checks, run at completion); completing it needs **`pos.customerOrder.cancel` or an approval**; **reason kind `ORDER_CANCEL`** (seeded `ORD_CUSTOMER`, `ORD_SUPPLY`), required when lines are cancelled; **the excess** is the deposits held (`depositTotal - depositApplied - depositRefunded`) less the open lines left (their amounts as taken, taxes in), at least zero: it goes back automatically with any cancellation, and a change cart may also only give back an overpaid order's excess, a `FULFILLED` order still holding deposits included; **a transfer** goes to another open order of the same customer, up to its balance (`422 transferOrderId`: `NOTHING_TO_TRANSFER`, `SAME_ORDER`, `NOT_FOUND`, `CUSTOMER_ORDER_NOT_OPEN`, `ORDER_OTHER_CUSTOMER`, `DEPOSIT_EXCEEDS_BALANCE`); **a `DEPOSIT_RETURN` ledger entry** (above zero, the order's) takes the deposits out, applied to them, and is kept out of the balance, ageing, statements and applications like `DEPOSIT` (`LedgerEntryType.isDeposit`); **a cancelled sales order line is marked `cancelled_at`, not deleted** (left out of demand, posting and quotes: `409 LINE_CANCELLED`), and a sales order whose lines are all posted or cancelled is completed `CLOSED` (`POSTED` only when nothing was cancelled), moving to the posted orders; **the order's status follows its lines**: `OPEN` or `PARTLY_FULFILLED` while open lines remain, then `FULFILLED` if any line was fulfilled, else `CANCELLED`; **an order `FULFILLED` or `CANCELLED` holding no deposit moves to `posted_customer_orders`** (with its lines, same ids, `completedAt`, `completedBy`; audited `POSTED`), after a pickup, a delivery posted in the back office, or a change; the foreign keys from `pos_transactions` to `pos_customer_orders` were dropped so the order may move. V43: `sales_order_lines.cancelled_at` (and on the posted lines); `pos_transactions.change_order_id`, `change_reason_code`, `change_approved_by_employee_id`, `cancelled_total`, `deposit_refund`, `transfer_order_id`, `transfer_amount`; `pos_customer_orders.cancelled_total`, `deposit_refunded`; `pos_setup.order_changes_any_store`; `pos_customer_order_lines.change_transaction_id`, `cancelled_on`, `cancel_reason_code`; `posted_customer_orders`, `posted_customer_order_lines`. **Choosing** (`PosOrderChangeService`, `POST /pos/carts/{id}/order-change {version, orderId, lineIds, cancelOrder, reasonCode, transferOrderId}`): the lines asked (`422 lineIds[i]`: `NOT_A_LINE_OF_THE_ORDER`, `LINE_FULFILLED`, `LINE_CANCELLED`, `LINE_IN_ANOTHER_CART`) or, with `cancelOrder`, every open line (`409 LINE_IN_ANOTHER_CART`); `409 NOTHING_TO_CHANGE` when nothing is cancelled and nothing held is in excess; held by the cart (`HoldChangeOperation`, audited `ORDER_CHANGE`; released when voided); the cart's `total` is minus the refund (zero for a transfer). **Paying**: the refund is given back in any tender but on account (`NOT_ON_ACCOUNT`); beyond what each tender paid into the order's deposits, `pos.refund.otherTender` or an approval. **Completing** (`completeChange`, the order locked): `BALANCE_DUE`, `CUSTOMER_ORDER_NOT_OPEN`, `ORDER_CHANGED` (the lines or the excess no longer match the cart); the permission or approval (`changeApprovedByEmployeeId`); each sales order's lines cancelled (`SalesApi.cancelOrderLines`, audited `LINES_CANCELLED`, reservations released); the excess out of the deposits (`SalesApi.recordDepositReturn`), then refunded (the tenders' GL entry debiting the deposits account, a register entry with `depositTaken` below zero) or transferred (a `DEPOSIT` on the other order, its `depositTotal`; no GL entry: the money stays in the deposits account); `RecordCancellationOperation` (the lines' `cancelledOn` and reason, the order's `cancelledTotal`, `depositRefunded`, status; audited `CANCELLED` or `CHANGED`); the order posted when done. **X and Z**: change carts are not sales; `sales.depositRefunds` `{transactions, total}`. **Receipt**: titled "ORDER CHANGE", the lines cancelled, "Cancelled", "Deposit refunded" or "To order {orderNo}"; receipts of posted orders still print (the receipt reads open and posted orders). An order posted is no more found for a pickup or a change (`422 orderId NOT_FOUND`). Back office: `/pos/posted-customer-orders` and `/pos/posted-customer-order-lines`, read-only. Tests: `PosCustomerOrdersMySqlTest.aChangeCancelsLinesAndRefundsWhatTheDepositsHoldBeyond` (the refusals, the refund in cash, the GL entry, the ledger, the sales order closed and its reservations released, `LINE_CANCELLED` for a change and a pickup, the receipt, the X report) and `aCancelledOrderTransfersItsDepositsAndIsPosted` (the transfer's refusals, the cashier's approval, the order posted, the receipts); the pickup and delivery tests now see their orders posted.
   - **9f2 Editing an open order**. Done 2026-12-23 (V44). Decided with the user: **the same change cart edits an order** (the order-change route of 9f1, with lines); **a line keeps its price unless overridden**; **a line's quantity is not edited: it is cancelled and another added**; **a deposit on an edit is optional, but the store's minimum is checked** when the edit raises the order's total. Decided while building: **replacing a line** (`replaceLineIds`) holds it like a line cancelled and puts a copy in the cart (`pos_transaction_lines.replaces_order_line_id`): its product, unit and quantity fixed (`422 REPLACEMENT_FIXED`), its price, override reason, discounts and share of the order's discount as taken, its source the line's; the cashier may re-price it (an override against the list price as taken, the usual limits and reason) or re-source it (`locationId`, a sellable location of the site of the store that took the order); the copy asks no approval when made (its figures were approved when the order was taken), a later save asks as usual; **new lines** are scanned or added as in any cart (sale lines only, `NOT_IN_AN_ORDER`; the cart's own discount `NOT_APPLICABLE`), from the order's site, taxed at the order's place of supply and exemption (set on the cart by the route); **the cart's total** is the order's open lines left (not held), plus the cart's lines, less the deposits held, as the route saw them (`pos_transactions.change_open_total`, `change_deposits_held`): above zero, what is paid is a deposit (any tender but on account); below zero, refunded or transferred as in 9f1; **a reason** only for lines cancelled outright (a line replaced is cancelled without one); **`pos.customerOrder.cancel`** only for lines cancelled outright or deposits given back; with `pos.customerOrder.depositOverride` missing too, one approver gives both (`TillApprovals.requireOrApproveAll`); **the route no longer refuses an order with nothing to change** (`NOTHING_TO_CHANGE` moved to completion), and the transfer's amount checks (`NOTHING_TO_TRANSFER`, `DEPOSIT_EXCEEDS_BALANCE`) run at completion; a cart with lines of its own neither becomes a change nor stops being one, nor moves to another order (`409 CHANGE_ALONE`: remove them first); clearing a change drops its copies. V44: `pos_transactions.change_open_total`, `change_deposits_held`; `pos_transaction_lines.replaces_order_line_id`; `pos_customer_order_lines.added_transaction_id`, `replaced_by_line_id` (and on the posted lines). **Completing** (`completeChange`): the 9f1 checks, plus lines added only to an open order, the held lines and the snapshot still the order's (`ORDER_CHANGED`), `REASON_REQUIRED`, `NOTHING_TO_CHANGE` (nothing held, added or given back), `DEPOSIT_BELOW_MINIMUM` (params `minimum`, what to take now, and `deposit`); the cart's lines go, by source, to the order's open sales order at that source (`SalesApi.addOrderLines`: taxed there, totals raised, reserved, audited `LINES_ADDED`), else a new one (`placeOrder`), before the held lines' sales order lines are cancelled; the order takes the lines after its last (`AddCustomerOrderLinesOperation`: `addedTransactionId`, the replaced line's `replacedByLineId`, its totals raised, audited `LINES_ADDED`); the excess goes back as in 9f1, or the deposit is taken as an order's cart takes one; `RecordCancellationOperation` cancels the held lines (those replaced without a reason). **Receipt**: the lines added are the receipt's lines; the lines cancelled are listed under "Cancelled". Tests: `PosCustomerOrdersMySqlTest.aChangeAddsLinesAndReplacesOthersAtAnotherPriceOrSource` (the copy, `REPLACEMENT_FIXED`, `LINE_IN_ANOTHER_CART`, `NOT_APPLICABLE`, a scan added, the copy re-sourced and re-priced, the reload, the order's and sales orders' lines, demands, the receipt) and `aChangeRaisingTheOrderKeepsTheStoresMinimumDeposit` (the deposit, `DEPOSIT_BELOW_MINIMUM`, the approval, the GL entry, the ledger).
   - **9g What a till reads** (client asks). Done 2026-12-23, no migration. A till ran on the store account's back-office permissions for its payment buttons, reasons and customers. **`GET /pos/till-setup` and `GET /pos/customers`** (`PosTillSetupController`, `PosTillSetupService`) give them on `pos.sale.make` alone, so a store account needs no role, and whoever sits at the till can't open those lists in the back office. The setup holds only what a cashier acts on, no account, and is read through the owning modules (`PricingApi.enabledReasons`, `StaffApi.employeesAt`, `TaxApi.enabledExemptions`, `InventoryApi.sellableLocations`, `CustomersApi.search`). It has an `ETag` (`platform/web/ETags`, taken out of `MetaRoutes`). Locations are the store's only, the sources an order may take until step 10. **Customers** are searched live, never copied to the till: number prefix, words of the name, phone digits; the phone match reads the company's customers without an index, fine at a few thousand. **`_refs.customerId`** on a cart is filled whatever the account may read (`PosCartService.read`). **`GET /pos/drawer/movements`** shows a cashier the session's movements without `pos.report.read`, with no totals (the count stays blind). `NOT_AVAILABLE` never gives less than 0. Creating a customer at the till is left for later.
   - **9h Paid in and out by reason, the drawer's kick and slips** (client asks). Done 2026-12-23 (V45). Decided with the user: **the GL account of a paid in or a paid out is its reason's** (`reason_codes.gl_account_id`, the new kind `PAID_IN`, `ReasonCodeRules`: `REASON_TAKES_NO_ACCOUNT` on any other kind). The till no longer sends `accountId`: a cashier doesn't know the chart of accounts, and could post anywhere. The account may be empty, as in the `pos` profile, whose accounts each company chooses; the till then refuses the reason (`REASON_WITHOUT_ACCOUNT`) rather than guess. The movement keeps the account it posted to. **The drawer opens** at the opening (the float goes in), on every movement, and for the closing count by its own route, `POST /pos/drawer/close/kick`, since the count comes before the close; that one is no movement, so `RecordDrawerKickOperation` writes it in the session's history: no opening goes unseen. **Slips and reports**: `DrawerSlips` (pure) lays them out with the receipt's `Writer`, `ReceiptEscPos` makes the job; `PosDrawerService.Printed` puts `layout`, `printer` and `escpos` beside each answer. The reports carry their print rather than having print routes: whoever closes gets the Z report on paper without `pos.report.read`, in one call. A retried movement answers its kick again, as the first answer may never have reached the till. On receipts, `tender_types.opens_drawer` now decides, where only cash did. Past sessions' reports are not printed on a till's printer. Tests: `PosDrawerMySqlTest`, `DrawerSlipsTest`, `PosSetupMySqlTest`, `PosReceiptMySqlTest`.
   - **9i Prices, categories and stock in the till's product list** (client asks). Done 2026-12-23, no migration. **The catalog gives `unitPrice`** (§33.17, reversing "without prices"): today's price of one sales unit, from the reads a cart line is priced with (`PricingApi.prices` at the company's today, else `unitAmount`, `ProductUnits.priceIn`), so the list and the cart agree. It is for display; the cart still decides. A price change writes `products.unit_amount` when it takes effect, so the product comes in the next page by itself; **promotions (§32.6) will start and end without writing the product and must touch it, or the tills keep the old price**. **Categories are a third list** of the page, so renaming one doesn't send its products again. The cursor has a third position (`c2`); a `c1` one starts from the beginning, which gives every till the prices without a client change. **`POST /pos/availability`** (`PosAvailabilityService`) answers from `InventoryApi.availability` on `pos.sale.make` alone: the store, the other enabled sites, and the ETA of one more when the store has none. A `POST` for its list of ids; it writes nothing. What has no stock is left out rather than refused: one product deleted since the last sync must not empty the whole list. No dated receipt exists before step 10 and purchasing. Product pictures are left for later. Tests: `PosCartMySqlTest`, `PosUnitsMySqlTest`, `PosTillSetupMySqlTest`.
   - POS holds (`holdUntil`, §33.4) are left for later unless a store asks for them.
10. **Inventory step 7 (transfer orders)** and the `HOLD` location (§30.3, §30.7): pickup at another store, sources at other sites or at locations that aren't sellable, transfer orders made by the customer order, the ready notification.
11. **Gift cards and store credit**, **layaways**, **sale price promotions** (§32.9 step 4), **fees** (§31.6 steps 2 to 4), the **semi-integrated card terminal** (once the provider is chosen). Left here by step 5: refunds to a gift card or store credit (`TENDER_NOT_SUPPORTED` today), store credit as the refund of a return without a receipt, promotions in `lowestPrices` (the price in effect at the window's start counts promotions once they exist), whether a promotion's price counts as "today's price" for a price adjustment (§33.16), and a returned item's assembly fee credited with it (`forLineNo`).
12. Later promotions (§32.6), financing.

**Why this order** (decided with the user 2026-12-14): the first store is a sawmill's counter, but the POS stays general. The sawmill decides which general mechanisms come first (units, sales on account, quotes, tax exemption), not sawmill-only features. What only some businesses want (layaways, gift cards, assembly fees) is turned on per store or per POS role, and a store that doesn't want it never sees it. No training mode: a dedicated instance, filled with `create-company` and the setup profiles, is the training register.

### 33.16 Open questions

- ~~**Business customers on account**~~: decided 2026-12-14, supported (§33.15 step 7). The sawmill's contractors don't buy on account today, and they get no prices of their own: no customer price lists for now. **Financing** (Financeit, a bank), **US cash**: not decided. Each is a tender kind and an account in this design, so none changes the model.
- **Card provider**: Moneris (decided 2026-12-24). Cards are standalone, or mocked in development, until its adapter exists (§33.5).
- **Quebec mandatory billing (SRS)**: as far as we know it covers restaurants, bars and some other sectors, not general retail. To confirm with the accountant, with the tax on deposits and breakage below.
- **Outage procedure**: paper slips and the terminal in standalone mode, then keyed in. Keyed in as ordinary transactions dated that day, or with a "late entry" flag on the session?
- **Delivery from several sources**: each source has its own sales order (§33.8). Does each ship to the customer on its own (several deliveries, several fees, §31.7), or is everything first moved to one site and delivered once (then transfer orders, as a pickup)? And may a delivery be sourced from a location that isn't sellable?
- **When a delivery is invoiced**: when the 3PL takes the goods, or on its delivery confirmation.
- **Commissions**: basis (sales or margin), earned when invoiced or paid, splits within a single line. Built for now (V34): net sales, earned when invoiced, one member per line; `basis` and `earned_on` are columns, so margin and paid can be added without a migration of the plans.
- **Tax on deposits, and unspent gift card balances (breakage)**: to confirm with the accountant.
- **Layaway rules**: provincial consumer protection rules on cancellation fees and refunds, before the store's policy is set.
- **Returns policy defaults** (30 days, 14 for price adjustments, 90 for the lowest price without a receipt): placeholders to confirm. Each is a store column, so confirming them changes no code.
- **Price adjustments and promotions** (added 2026-12-17, for step 11): when a `SALE` price is in force, does a price adjustment bring a line down to it, or only to a lower regular price? Today there are only regular prices, so the question doesn't arise yet.

### 33.17 Units at the register, and the register catalog

_Status: planned with the user 2026-12-14; the units designed with the user the same day, built at §33.15 step 6: the master data at 6a (2026-12-18, V25), the sales lines at 6b (2026-12-18), journals, price changes and shelf labels at 6c (2026-12-19, V26)._

**Units with conversions** (designed with the user 2026-12-14). The sawmill sells by the piece, the board foot, the linear foot and the bundle. Every size is its own product (a 2x6x12 is one product), so a conversion is **fixed per product**: no lengths keyed at the register, no quantity worked out from dimensions. The same mechanism covers a hardware store selling by the box and by the unit.

- **The stock unit** stays `products.unit_of_measure_id`: what inventory counts, costs and reserves in (§30). Nothing in inventory changes. The sawmill counts its stock in **pieces**.
- **A conversion is a ratio, not a factor**: `product_units` (product, unit of measure, `unit_quantity`, `stock_quantity`, `is_sellable`; later `is_purchasable`) reads "`unit_quantity` of this unit = `stock_quantity` of the stock unit". A 2x4x8 is 5⅓ board feet, which no decimal factor holds: it is "16 FBM = 3 PC". A 2x6x12 is "12 FBM = 1 PC" and "12 LF = 1 PC"; a bundle of 2x6x12 "1 BDL = 208 PC". Both quantities above 0, quantities (`DECIMAL(19, 4)`, decided at step 4c: a ratio of whole numbers needs no more). Conversions are worked with both quantities and rounded once, at the end. The stock unit has no row: its ratio is 1 = 1. One row per unit and product.
- **Two defaults on the product**, both a unit with a conversion (or the stock unit), both defaulting to the stock unit:
  - `sales_unit_id`: what a search, or a barcode without a unit, puts on a line;
  - `price_unit_id`: the unit the product's prices are in (`product_prices`, price changes, `products.unit_amount`). Lumber priced per board foot and sold by the piece names FBM here.
- **Whole units**: `units_of_measure.decimals` (0 to 4): the decimals a quantity in the unit may have. 0 for piece and bundle, 2 for board and linear feet, 3 for kilograms. A line with more is refused (`422 quantity: TOO_MANY_DECIMALS`), so nobody sells 8.33 pieces by mistake. Inventory keeps its 4 decimals in the stock unit.
- **Lines keep their conversion**: a cart, order, invoice and credit note line carries `unitOfMeasureId` and the `unitQuantity` and `stockQuantity` in force when the line was made (1 and 1 for the stock unit). A later change of the product's conversion never changes a sale, a credit note or an open order: a return comes back with its line's conversion. Stock moves `quantity × stockQuantity / unitQuantity` in the stock unit, rounded to 4 decimals; reservations the same.
- **One price per product, converted** (decided 2026-12-14): prices stay one per product and price type, in the price unit. A line in another unit gets the price converted to its unit, **rounded to the cent**, then multiplied by the quantity: at 0.85/FBM a 2x4x8 is 0.85 × 16 / 3 = 4.5333, so 4.53 a piece, and three are 3 × 4.53 = 13.59. The receipt's "3 PC @ 4.53" adds up. The price per the price unit stays on the line (`priceUnitPrice`, read-only) for the receipt and the margin. Discounts, limits and overrides apply to the line's unit price as today (§32.7).
  - **Not now: a price per unit** (a bundle cheaper than its pieces, a box of screws cheaper than loose ones): an optional unit on `product_prices` and on price change lines, a unit with its own price taking it instead of the converted one. Added when a store needs it, without changing the lines.
- **Barcodes name a unit**: `product_barcodes` gains `unit_of_measure_id` (null: the product's sales unit) and keeps `quantity` (how many of that unit one scan is): a bundle's barcode scans as one bundle. The unit is one the product converts to, and sellable.
- **The unit changes after a scan**: a line's unit may be changed to any sellable unit of the product; the line keeps its quantity, takes the new conversion and is priced again. A quantity that doesn't fit the new unit's decimals is refused.
- **Where it shows**: the product page gains a `units` collection (unit, the two quantities, sellable) and the two defaults; the register catalog sends each product's sellable units and conversions, so a unit change shows at once. Shelf labels print the price in the sales unit, and in the price unit when it differs ("4.53 / PC, 0.85 / FBM").
- **Checks on the product**: the sales and price units are the stock unit or one of its `product_units`; a unit with a conversion can't be removed while a default or a barcode names it (lines keep their own copy, so they don't stop it); new at step 6: the stock unit becomes fixed once the product has inventory entries, and the price unit once the product exists, since its dated prices are in it (built at 6a: until the stock is fixed, a default that was the stock unit follows a change of it). Products made before step 6 get both defaults set to the stock unit (V25).

**The register catalog** (a speed measure, not an offline mode, §33.1). The client keeps the company's sellable products with today's price, their barcodes and their categories, so a scan shows its line at once and the list can be browsed (without prices until step 9i); a line's price still follows from the server's `calculate`.

- `GET /pos/catalog?cursor=`: products, barcodes and categories changed since the last sync, disabled and deleted ones included (a normal `QUERY` hides them), and the cursor to ask from next (built with a cursor, not a time, at step 4c).
- The cache is display only: the server's cart and `calculate` decide. **Pay is blocked while a calculation is pending**, so the amount charged is always the server's total.
- A barcode not in the cache asks the server (a product added since the last sync). A line the server refuses stays on screen, marked, never silently dropped.
- **Scan coalescing**: scans made while a cart write is in flight are sent together in the next write, so ten quick scans make one or two writes, not ten.
- Target: a scanned line shows at once; its price within about 150 ms on the store's network. Measured at step 4c.

---

## 34. Company setup profiles

_Status: built 2026-12-11 in two steps: the file format and loader, `CompanySetupApi`, the profiles `base`, `ca-tax` and `ca-accounts`, the `create-company` CLI, the test stack's companies; then the install administration API (`/system/companies`, `/system/setup-profiles`), profiles added to a company in use, and number series in profiles. 2026-12-19: the `standard-roles` profile, the `SENIOR_CASHIER` POS role, and permission patterns in profile files (§34.7); then sites, customers and POS stores in profiles, required fields' defaults, the profiles `units-extended`, `store`, `store-pos`, `warehouse` and the bundles `ca-services`, `ca-retail`, `ca-wholesale` (§34.8). Templates are designed, not built (§34.9)._

A new company is filled from the setup profiles it chooses, instead of fixed seeds. Nothing in the migrations fills a company.

### 34.1 Files

```
modules/src/main/resources/company-setup/profiles.json      {"name": {"description": {"fr": ..., "en": ...}, "requires": [...]}}
modules/src/main/resources/company-setup/<profile>/<resource>.json   an array of rows, in the API's field names
```

- **JSON with comments** (`//`, `/* */`), read by the API's mapper: one parser, and the rows are what the API takes.
- **A text per language**: an object whose keys are all language codes (`{"fr": "Unité", "en": "Unit"}`) becomes the company's `defaultLanguage`'s text, else French, else the first given.
- **References by code**: a reference field (`taxRateId`, `receivablesAccountId`, ...) may hold the target's code, its title field, looked up among the company's live rows (`SetupReferences`); an unknown code is `INVALID_REFERENCE`. Document lines are resolved the same way, per collection.
- `base` is always applied, first, and requires nothing. A profile lists the ones it `requires`; they are applied before it, each once. Cycles, a missing `base` or an unknown requirement fail at startup (`SetupProfiles`).
- The profiles live in `modules`, not `app`, because the module tests build their companies from them.

| Profile | Gives |
| --- | --- |
| `base` | the `ADMINISTRATOR` role (every permission, later ones included), units of measure; the base currency is added from the company's `baseCurrencyCode`, named in its language, unless a profile lists it |
| `ca-tax` | Canada's tax jurisdictions, categories, rates, groups and rules (§19.3), the tax exemption types `FIRST_NATIONS` and `EXPORT` (§19.7) |
| `ca-accounts` | a small chart of accounts, and the sales (§28) and inventory (§30) posting setup on it |
| `pos` | the POS accounts and setup, six tender types (`ACCOUNT` since 7c1), the till's reason codes (16: one `PAID_IN`, two or three each of `VOID`, `DISCOUNT`, `PRICE_OVERRIDE`, `PAST_PRICE`, `PAID_OUT`, `NO_SALE`, `ORDER_CANCEL`; the paid in's and the paid outs' without an account, 2026-12-23), the POS roles `CASHIER`, `SENIOR_CASHIER` and `SUPERVISOR`; requires `ca-accounts` |
| `standard-roles` | ten back-office roles for any kind of business (§34.7) |
| `units-extended` | more units for most trades: metric and imperial, packaging, time (§34.8) |
| `store` | the site `MAIN` (a store) with four locations: stock (its default), sales floor, receiving, defective |
| `store-pos` | the `MAIN` store at the POS and its walk-in customer `WALKIN`; requires `store` and `pos` |
| `warehouse` | the site `WH` (a warehouse) with three locations: storage (its default), receiving, defective |
| `ca-services`, `ca-retail`, `ca-wholesale` | bundles: no files, only what they require (§34.8) |

No shipped profile defines number series: a document type's default series is created on first use (§21). A profile that wants other series lists them in `number-series.json` (`{documentType, code, description, pattern, mode, startValue, isDefault}`, as `POST /numbering/series` takes them).

### 34.2 Steps, order, and rows already there

A module declares what setup may write in the phase `registerSetupSteps(CompanySetupSteps, services)` (§4.1): one `SetupStep` per resource name, the file name. Steps run in registration order, so module order decides (roles and currencies before what references them); within a step, each profile's rows in profile order. A file with no step is a test failure (`CompanySetupMySqlTest`).

**Setup only adds.** Before writing a row, its step says whether the company already has it (`SetupStep.existing`); if so the row is skipped and reported (`"ca-tax/tax-rates[0]: GST_5"`), never changed. So a profile can be added to a company in use, applying one twice changes nothing, and two profiles may hold the same row. A row is known by its code: the entity's title field (`EntitySetupStep`, which refuses an entity without a unique text one), `code` for roles and the tax code tables, `accountNo`, `documentType` and `code` for a number series (a deleted series' code counts: codes are never reused); a one-row setup (`EntitySetupStep.onePerCompany`: `sales-setup`, `inventory-setup`) exists once the company has one; a tax rule exists when a rule of its jurisdiction and category covers some of its days.

- **Generic resources** (`currencies`, `units-of-measure`, `customers`, `sales-setup`, `inventory-setup`, `tender-types`, `pos-setup`, `pos-stores`, `payment-methods`, `reason-codes`) go through `EntitySetupStep`: the entity's create path (`EntityEndpoints.create`, or `DocumentEndpoints.create` for a document), with its field validation, record rules and audit. Those rules are registered with the routes, so a CLI command calls `ModuleHost.registerResources()` first; `CompanySetupService` refuses to run without them. A required field the row leaves out takes what `GET .../new` would prefill it with (`SetupDefaults`, from `EntityEndpoints.newRecordDefaults`: the field's default, then the resource's `RecordRules.defaults`), so a customer gets the company's base currency whatever it is; an optional field left out keeps the meaning its create gives it (a location's `isSellable` follows its purpose).
- **Hand-written resources** call their service's in-transaction methods (`existingForSetup`, `createForSetup`): `roles` (`RoleService`: a permission no loaded module declares is left out with a warning, §16.5), `gl-accounts` (`AccountService`), `number-series` (`NumberingService`: the POST's checks against the document type, no permission), and the five `tax-*` resources (`TaxSetupService`, the tables' only write path; it checks codes, references, percent ranges, duplicate rates in a group and overlapping rules, and writes no audit history, like the other tax admin that does not exist yet).

### 34.3 `CompanySetupApi`

- `create(company, profiles, userId)`: checks the company's fields (`CompanyForm`: `code`, `description`, `baseCurrencyCode` ISO 4217, `defaultLanguage`, `timeZone` region, `countryCode` ISO 3166), inserts it (owned by SYSTEM, audited `CREATED` in its own id), then applies the profiles, all in **one transaction**: a bad row undoes the company.
- `apply(companyId, profiles, userId)`: the same on a company that exists, in use or not, in one transaction; it locks the company's row, so two setups of one company run one after the other. `404` for no such company, `422 NOT_A_WORKING_COMPANY` (on `companyId`) for the SYSTEM company.
- The writes run as `userId` (SYSTEM for the CLI) in the company, with every declared permission; it checks no permission itself: the caller decides who may.
- Errors: 422, a field per problem; a profile row's are relocated to `<profile>/<resource>[<row>].<field>` (`ca-tax/tax-rates[3].percent`); `UNKNOWN_PROFILE` on `profiles`; `ALREADY_EXISTS` on `code`.
- The result (`Result`): `companyId`, `profiles` applied (base first), `created` (rows written), `skipped` (rows the company had), `warnings`.

CLI: `create-company code=MYCO description=... baseCurrencyCode=CAD defaultLanguage=fr timeZone=America/Toronto countryCode=CA profiles=ca-tax,ca-accounts` (README); it prints what it skipped. `apply-profiles MYCO p1,p2` adds profiles to a company that exists (`CompanySetupApi.apply` by code), as the `/system` route does.

### 34.4 Tests

- `SetupProfilesTest` (platform): order, `UNKNOWN_PROFILE`, texts per language, bad indexes.
- `CompanySetupMySqlTest`: what each profile gives, alone and together; the company's field checks; a bad row undoing everything and naming its place; profiles added to a company in use (skipped rows, changed rows left alone, twice is nothing); number series from a profile; every profile file matching a step. Its test profiles are in `src/test/resources/company-setup-test`.
- `CompaniesAdminRoutesMySqlTest`: the routes of §34.5 and who may call them.
- Every MySQL test company is `TestSeed.company()`: inserted, then `apply` with `ca-tax` (or `companyWith(..., WITH_ACCOUNTS)` for books). Tests look ids up by code (`MySqlTestStack.idOf`), never assume them. The sales and inventory tests post invoices and journals on those companies.

### 34.5 Install administration: `/system`

The module `system.companies` (`CompaniesAdminModule`, listed last) serves the SYSTEM company (§16.7) and works only there: in any other company its routes answer `403 SYSTEM_COMPANY_REQUIRED`, whatever the roles hold (a working company's `ADMINISTRATOR` holds every permission, these included, and that gives nothing). Its permissions, held in the SYSTEM company:

| Permission | Allows |
| --- | --- |
| `system.company.create` | `POST /system/companies`, `GET /system/setup-profiles` |
| `system.company.setUp` | `POST /system/companies/{id}/apply-profiles`, `GET /system/setup-profiles` |

- `GET /system/setup-profiles`: `{data: [{name, description, requires, resources, alwaysApplied}]}`, base first, the description in the caller's language, `resources` the files the profile has.
- `POST /system/companies`: the company's fields and `profiles` (a list, optional: base only) in one body; `201` with the `Result`.
- `POST /system/companies/{id}/apply-profiles` `{profiles}`: `200` with the `Result`.

A new company has no members. The install administrator gives its roles with `POST /access/users/{id}/assign-role {role, companies}` (§16, API_GUIDE §12), to someone else: nobody gives themselves permissions, install administrators included. The first company of an install still comes from the CLI: there is no user yet to call the API.

### 34.6 Known gaps and limits

- **Not written yet:** `demo-data` (customers, products and prices to try things on): products need their own setup step (units, category, tax category, prices through a price change, §32).
- **No register in a profile**: each has its own till account and workstation (§33.2); `store-pos` stops at the store.
- **Bundles are Canadian** (`ca-*`), since taxes and the chart of accounts are; another country is another `xx-tax` and `xx-accounts`, then its bundles.
- **No action copies a role's definition** to the same code in other companies; if keeping roles alike becomes tedious, one run on purpose, never a silent sync (§16.2).
- **A profile only adds**, roles included: when a release changes a shipped role (`standard-roles`, `pos`), companies set up earlier keep theirs. Re-applying the profile skips the role, by its code.

### 34.7 Roles in profiles, and permission patterns

A role row (`roles.json`, back office; `pos-roles.json`, POS, §37.2) is the body its POST takes: `code`, `name`, `description`, and either `allPermissions` or a `permissions` list. In a profile file, and only there, that list may hold **patterns** beside names (`PermissionPatterns`, applied by `SetupPermissions` for both kinds of role):

| Entry | Means |
| --- | --- |
| `gl.journal.post` | that permission |
| `gl.*.read` | `*` as a whole segment is exactly one segment: `gl.account.read`, `gl.period.read`, ...; `*.*.read` is every plain read permission, **not** field permissions (five segments) |
| `sales.**` | `**`, as the last segment only, is one segment or more: every `sales` permission, field permissions included |
| `!gl.period.reopen` | takes away what it matches, a name or a pattern, whatever its place in the list |

- Patterns are expanded when the profile is applied, against the declared permissions of the role's kind (back-office or POS); only names are stored. The effective permissions (§16.5) know nothing of patterns, and a permission a later release declares is not given by a role made earlier: that is `allPermissions`' job, or an edit of the role.
- What can't be given is left out with a **warning**, never an error, so a profile still applies when a module drops a permission: a name no module declares, a permission of the other kind, an entry that matches nothing. The shipped profiles are held stricter by `ShippedRolePermissionsTest` (no MySQL): every entry matches something of its kind, every role gives something, none gives `system.*`.
- Holding a `system.*` permission outside the SYSTEM company gives nothing (§34.5), so patterns don't exclude them; the test keeps the shipped roles clear of them anyway.

**`standard-roles`.** For any kind of business; no access management (only someone who holds a permission may give it, §16.15, so a role that manages access without holding the rest would be useless: `ADMINISTRATOR` does it). Each role's exact list is its file.

| Role | Gives |
| --- | --- |
| `CONTROLLER` | reads everything (costs and history included), and changes finance and its setup: GL, taxes, the company's settings and exchange rates, currencies, number series, the sales, inventory and POS posting setups, schedules |
| `ACCOUNTANT` | the GL (not reopening a period), exchange rates; reads what posts to the GL, product costs, history |
| `AR_CLERK` | customers (not deleting them), sales invoices up to posting (not past a credit limit), the register and customer ledger, payments (posting and applying them, not reversing) |
| `SALES_REP` | customers (not deleting them), draft invoices (not posting), prices, availability, the customer ledger |
| `SALES_MANAGER` | customers, every sales permission but changing the sales setup, commission plans |
| `PRODUCT_MANAGER` | products (costs included), categories, barcodes, units, products by site, prices and price changes with their approval |
| `INVENTORY_MANAGER` | inventory but changing its setup: sites, locations, products by site, journals and posting them; product costs |
| `INVENTORY_CLERK` | inventory journals: create and change drafts, not post or delete them |
| `STORE_MANAGER` | staff (employees, PINs, POS roles, commission plans), workstations and store accounts, POS stores, registers, sessions and transactions (not the POS setup or tender types); reads sales, the customer ledger (balances, statements, the ageing; 2026-12-22) and inventory |
| `AUDITOR` | `*.*.read`, product costs and change history: reads everything, changes nothing |

`SENIOR_CASHIER` (`pos`): sells, opens and closes the drawer, drops cash, no sale, the X report, reprints, voids and returns on a receipt, a cheque above the store's limit (2026-12-22); a charge over a customer's credit limit and money refunded before the account, late and no-receipt returns, post-voids, paid in and out, past prices and price adjustments stay the `SUPERVISOR`'s.

---

### 34.8 Sites, stores and bundles (2026-12-19)

- **`sites`** (`SiteSetupStep`, inventory): a site row as `POST /inventory/sites` takes it, plus `locations` (each as `POST /inventory/locations` takes it, without `siteId`) and `defaultLocationId` given as the code of one of them. A site's default location must be its own (§30.3), so the step creates the site, then its locations, then changes the site to point at its default: three ordinary writes with their rules and audit entries (`EntityEndpoints.update`, the in-transaction twin of `create`, at the version the row has). A site is known by its code; one the company has is skipped whole, its locations with it. Errors name the location: `store/sites[0].locations[1].purpose`. Location codes are unique in the company, not the site, so a profile's carry their site's (`MAIN-RECV`, `WH-RECV`).
- **`customers`**: known by `customerNo`, which a profile row must give (without it, each apply would make a new customer). **`pos-stores`**: by code; `siteId` and `walkInCustomerId` by their codes. Module order (§4.1) puts customers and inventory before the POS.
- **Rename, don't recode**: the shipped store, warehouse and walk-in customer are placeholders a company renames and gives an address once set up; their codes are what re-applying a profile recognizes.
- **Bundles** are profiles with no folder, only `requires`, so one name sets up a company: `ca-services` (taxes, accounts, standard roles), `ca-retail` (plus `units-extended` and `store-pos`), `ca-wholesale` (plus `units-extended` and `warehouse`). A bundle is listed in the result's `profiles` like any other. `CompanySetupMySqlTest` accepts a profile without a folder only if it requires something.

### 34.9 Templates (designed 2026-12-19, not built)

Profiles are the install's, shipped as files. Companies also want **their own** starting points, saved from the screens. Two kinds, built in this order:

1. **Record templates**: saved values for one new record (a product of a usual kind, a location, a customer). One generic per-company table, `record_templates` (`company_id`, `entity`, `code`, `name`, `values` JSON, the standard columns), so every entity on the generic routes has them at once. Routes under the resource: `GET {path}/templates`, `POST {path}/templates` (from a body, or `fromId` to copy a record's creatable fields), `DELETE {path}/templates/{id}`, and `GET {path}/new?template=CODE`: the new-record defaults with the template's values over them, which the client shows and POSTs as usual. Nothing new on the write path: validation, rules, audit and numbering are the POST's. A template stores only creatable fields the saver may **write**, and `new?template` drops fields the caller may not write (a template can't hand out `unitCost`, §16.3). Values are stored by field name and checked again when used: a field a release removes is dropped, not an error. Permissions per entity: using a template needs `.create`; saving and deleting one, a new `{prefix}.template.manage`.
2. **Bundle templates**: several resources at once (a new store: site, locations, POS store, tender types), saved from a company and applied to it or to another, through the setup engine of §34.2 with profiles stored in the database instead of files (`setup_templates`: `company_id` null for the install's, `name`, `description`, the rows per resource as profile files hold them, references by code). Apply-only-adds and skipping by code carry over as they are. "Save this company's roles as a template" is one of these, and covers the gap of §34.6: copying role definitions between companies, as one deliberate run.


_Status: decided and built 2026-12-09 to 2026-12-11, in the foundation work that paused features (F1 to F12); the baseline froze at V9 on 2026-12-11 (§35.7)._

One set of rules for every table, checked on every build by `SchemaConventionsMySqlTest` (§35.8). The general rule: validation and logic live in Java; the database keeps as little as possible besides keys.

### 35.1 What stays in the database

| Kept | Why |
| --- | --- |
| Primary keys, foreign keys | References hold whatever code writes them. |
| `NOT NULL` | Part of the column's type, not a rule. Cheap, and it catches a forgotten column in a hand-written insert. |
| `UNIQUE` keys | Uniqueness can't be enforced in code alone: two transactions both check "no product with code X", both see none, both insert. The code checks first for a friendly message (`ALREADY_EXISTS`); the key is the safety net (1062 becomes `DUPLICATE_VALUE`, §5.3). |
| Indexes | Performance only. |

| Not used | Instead |
| --- | --- |
| `CHECK` constraints | Field validation and each module's `*Rules` / services, each with a test asserting its error code. |
| `ENUM` columns | A Java enum's `name()` in a `VARCHAR(32)` (§35.4). |
| Column `DEFAULT`s, `DEFAULT CURRENT_TIMESTAMP` | `Field.defaultValue` is what a create writes for a field it leaves out (`WriteBuilder`, which also writes `version = 0`); hand-written inserts list every `NOT NULL` column and bind times from Java. |
| `ON UPDATE CURRENT_TIMESTAMP` | `updated_at` bound from Java (§8.4). |
| `ON DELETE CASCADE` / `SET NULL` | An explicit delete in the code that deletes the parent. |
| Generated columns | Plain columns written by the code (`live_key`, `product_barcodes.lookup_key`, `number_series.default_key`). |

`INSERT IGNORE` turns a missing value into a silent zero: every use is checked by hand to write every column.

### 35.2 Standard columns and the SYSTEM rows

- A table people edit has `id`, `company_id`, `version`, `created_at/by`, `updated_at/by`, `deleted_at` (and `is_enabled`, `live_key`: §35.5). **Every table**, logs and link tables included, has `created_at` and `created_by NOT NULL` with a foreign key to `users`.
- Left without `updated_*`, `version` or `deleted_at` on purpose: the posted ledger (`gl_journal_*`, reversed instead), immutable or status-only rows (`gl_fiscal_years`, `gl_periods`, `gl_dimension_set*`, `sales_invoice_line_taxes`), logs and queues (`audit_log`, `outbox`, `scheduled_job_runs`, `idempotency_keys`, `user_sessions`), link tables replaced whole and audited on their parent, one-row-per-parent tables (`company_logos`, `user_preferences`, `number_series_counters`). `companies`, `tax_jurisdictions` and `tax_categories` have no `deleted_at`: they are disabled, never deleted (a company with books; codes other rows name, §19.6). The `tax_*` tables were on this list until V10 (2026-12-11).
- **The SYSTEM user and the SYSTEM company**, both id 1 and created by user 1, are seeded by V1 (inserted before the foreign key between them is added). `SystemActor.USER_ID` / `COMPANY_ID` name them. Work nobody asked for in person is SYSTEM's: the CLI (`set-password`, `assign-role`, `create-company`, `apply-profiles`), scheduled runs, outbox deliveries. Test seeds (`TestSeed`) start their companies and users at id 2.
- Who caused an event is part of it (`DomainEvent.userId()`), written as the outbox row's `created_by`.
- Renamed columns keep their API names: `audit_log.created_by` / `created_at` (who acted, when), `gl_journal_entries.created_at` / `created_by` (`postedAt` / `postedBy` in the API).

### 35.3 Company scope

- **Every table has `company_id BIGINT UNSIGNED NOT NULL`** with a foreign key to `companies`; child tables repeat their parent's company (document lines, `role_permissions`, `gl_dimension_set_entries`, `tax_group_lines`).
- **Owned by the SYSTEM company (1):** `users`, `user_credentials`, `user_sessions`, `user_preferences`, `companies` (every row, its own included), the install-wide schedules and runs and what they write to `audit_log`. Install-wide means "the SYSTEM company's rows"; nothing is `NULL`.
- **Each company's own rows:** everything else, the reference data included: currencies and units (§24), tax data (§19), roles and their grants (§16), discount limits. A company starts with them from its setup profiles (§34); no migration fills a company.
- **Company-consistency foreign keys.** Every company-scoped table something references has `UNIQUE (company_id, id)` (`uq_<table>_company_id_id`), and every reference between company-scoped tables is composite, `FOREIGN KEY (company_id, x_id) REFERENCES t (company_id, id)`, its index `(company_id, x_id)`: the database refuses a row pointing into another company, whatever the code does. References to `users` and `companies` stay single-column. `WriteExecutor` keeps its own check for a readable error (`INVALID_REFERENCE`).
- **Business codes are unique per company** (`UNIQUE (company_id, code, live_key)`). `users.user_no` is the login name, unique install-wide (the SYSTEM company's rows).
- **In Java**, an entity is COMPANY-scoped (every generic read and write binds the request's company) or SYSTEM-scoped (`EntityDefinition.systemScope()`, bound to company 1 whatever the request's: `User`). `companyFor(requestCompany)` gives the company to bind. Hand-written queries always take the company; reads of SYSTEM-owned tables need no `company_id = 1` filter.

### 35.4 Enums

A fixed set of values is a Java enum, stored as its `name()` in a `VARCHAR(32)`, never its ordinal, with no `ENUM` and no `CHECK ... IN`: the enum is the only list of allowed values. Renaming a constant needs a data migration that rewrites stored values, like renaming a permission (§16.3). Hand-written repositories read every such column into its enum (`valueOf`; `RunStatus.orNull` for a nullable one). Not enums: language codes (ISO, mapped by `Language.code()`), country and currency codes, MIME types, audit actions, event types, and document and source types (declared at runtime, `Field.oneOf`).

### 35.5 Soft delete, `is_enabled` and `live_key`

- **Soft delete stays**: `deleted_at`, and a deleted row is gone for every read. **`live_key TINYINT NULL`** is 1 while the row is live and NULL once deleted, and every unique key ends with it, so a deleted row's code or number is free again (a key containing `id` needn't). The generic writes set it (`EntityDefinition.softDelete(column, liveKeyColumn)`, `WriteBuilder`), so do the hand-written inserts and deletes, and `MySqlTestStack` checks every row when a test class closes. `unique()` fields are checked among live rows.
- **`is_enabled` on every soft-deleted table**, except these for good: documents and their lines, `commission_entries`, `sales_setup`, `inventory_setup`, the POS drawer's `pos_sessions`, `pos_cash_movements`, `pos_session_counts`, and the live carts' `pos_carts`, `pos_cart_lines`. Disabled is not deleted: lists show disabled rows; `DEF.enabled(...)` declares the flag; `/meta` gives `enabledField` per resource and adds it to every lookup's `where`; `_refs` marks `"disabled": true`; the generic writes refuse a reference newly pointing at a disabled row (`422 DISABLED`) and keep one already held (`platform/write/References`, which hand-written writes call too). Lookups by code (barcodes, exchange rates, commission rates, category accounts, discount limits, availability) ignore disabled rows. Modules may refuse more under their own codes (`ACCOUNT_DISABLED` at posting, `CUSTOMER_DISABLED`...).
- `number_series.default_key` (one default series per document type) is a plain column written by the code, not a lock.

### 35.6 Types

- **Four decimal types**, one per `DecimalKind`: `DECIMAL(19, 4)` for amounts, unit prices and quantities, `DECIMAL(19, 6)` for unit costs, `DECIMAL(9, 6)` for every percentage and rate (discounts, margins, tax and commission rates), `DECIMAL(20, 10)` for exchange rates. An entity declares a decimal field by its kind (`DEF.amount`, `unitPrice`, `quantity`, `unitCost`, `percent`, `exchangeRate`; `DEF.field(..., DECIMAL, ...)` is refused); the kind's scale is always a rule (`TOO_MANY_DECIMALS`), so the database never rounds a value it is sent. `Field.scale(n)` is the display hint and may narrow the rule, never widen it.
- **Date-times are `DATETIME` holding UTC**, never `TIMESTAMP` (it ends in 2038). Correct only because every connection forces its session time zone to UTC (`db.properties`). Bind times from Java, never `NOW()` in SQL (§8.4).
- Language codes are `CHAR(2)`; a time zone is an IANA region name.

### 35.7 Migrations

- **The baseline** (2026-12-09) replaced the history V1 to V36 with one file per area, `V1__users_and_companies` to `V9__sales` (table in §3.1). Sections written before it may name an old migration (V2 to V36): that means the old history.
- **Frozen at V9 on 2026-12-11.** Never edit an applied migration: a change to the schema is a new file.
- **Reset once more on 2026-12-12**, on purpose, for employees and the POS (§37): the files were edited where their tables are defined (the user PIN left `users`, a POS session's columns joined `user_sessions`, `sales_staff` and the approval columns left sales, a workstation gained its store), `V9__staff` was put before sales, which moved sales, tax admin and workstations to V10 to V12, and `V13__pos` added store accounts. No database held anything of value (the setup profiles are reapplied). The baseline is now V1 to V13: the next change is `V14__...`. `MigrationChecksumsTest` (platform, no database) holds each file's SHA-256 and fails when one changes; a new migration adds its line there. Flyway also validates checksums at startup, so an edited file would stop every database already past it.
- **Every migration has a description** (`V5__master_data.sql`), and an applied one is never renamed.
- The staging database (deployed at the old V23, never used for real) is dropped before the first deploy of the baseline, which can't validate against the old history. A local dev database is dropped and its companies recreated with `create-company` (README).

### 35.8 The check

`SchemaConventionsMySqlTest` (modules) reads `information_schema` on the migrated test database, one rule per convention: `COMPANY_ID`, `COMPANY_FK`, `CREATED_BY`, `UPDATED_BY`, `CHECK`, `DEFAULT`, `ON_UPDATE`, `FK_ACTION`, `ENUM`, `GENERATED`, `TIMESTAMP`, `IS_ENABLED`, `LIVE_KEY`, `UNIQUE` (each entity's `unique()` fields against the table's unique keys), `DECIMAL` (each column against the four types, each decimal field's column against its kind). `ALLOWED` lists accepted violations, one entry per rule and table; it is empty, and an entry that stops being a violation fails the test, so the list only shrinks.

### 35.9 Posted documents in their own tables

_Decided with the user 2026-12-14, so the lists of open work stay fast however much history piles up. Built first with sales invoices 2026-12-15 (V18, §28.12, §33.15 step 3b); the platform's side is `Entities.defineWithoutDelete` for the posted entities, `DocumentEndpoints.registerReadOnly` for their routes, and `EntityEndpoints.historyAlso` so a posted document's history starts at its draft._

- **A document that is done moves** from its active tables to `posted_<table>` (header and lines), in the transaction that finishes it, and its active rows are deleted. Done means: an invoice or credit note posted; a sales order fully posted or closed; a transfer order fully received or closed; a customer order whose sales orders and transfers are all done and whose deposits are applied or refunded (§33.8); cancelled ones too; a POS cart completed or voided (V47: `pos_carts` to `pos_transactions`, whose name came first, so without `posted_`; the header and the payments only, its lines being the posted invoice's, §33.4). The active tables hold only open work.
- **It keeps its id**, and its lines theirs: the posted table's `id` is not `AUTO_INCREMENT`, it takes the active row's. GL entries, inventory entries, commission entries and audit rows name a document by its id, so none of them changes. MySQL 8 persists the `AUTO_INCREMENT` counter, so an id that left the active table is never given again; a test checks it across a restart.
- **References**: a row that only ever points at a done document has a foreign key to the posted table (a credit note's invoice). A reference to a document that may still move (a sales order's customer order, an invoice's sales order, a register entry's or a deposit's customer order) holds the id and copies the number, with no foreign key; the check (§35.8) knows these columns by name.
- **Posted tables** have no `deleted_at`, `is_enabled` or `live_key` (never deleted; their numbers' unique keys end without it). They keep `version` and `updated_at/by` for the few things that still change, which each document lists (an invoice's `creditedTotal` and `CANCELLED`, §28.12), each audited.
- **Routes**: the active and the posted tables are two resources (`/sales/invoices` and `/sales/posted-invoices`), the posted one read-only but for its record actions.

---

## 36. Workstations

_Status: built 2026-12-12 (V11), the desktop's "Workstations" ask. Decided with the user 2026-12-11: a computer's settings live on the server, the computer holds only an install id and a device key._

The company's computers, back office and registers alike, and the store accounts that sign in on a store's computers (§36.6). Module `modules/devices` (`DevicesModule`, after `inventory` in `AllModules` since 2026-12-12), paths `/devices/workstations` and `/devices/store-accounts`, resources `workstation` and `storeAccount`.

### 36.1 Decisions this design rests on

- **Settings on the server.** A workstation's peripherals are set up centrally, audited, and kept when a computer is replaced: pair the new one to the same row.
- **The key is the computer's, not a user's.** It never signs anyone in by itself. It tells the server which computer a request comes from, so routes can require a known computer (PIN sign-in, the POS).
- **Replaces the register pairing of §33.2.** A register will reference a workstation; there is no register secret.
- **No secrets in the row.** Payment credentials (merchant id, API keys) stay on the server, in a company setup or a secret store, never in a workstation's fields or `/meta`.

### 36.2 Fields

`code` (20, unique in the company), `description`, `isEnabled`; peripherals, each optional: the receipt printer, `receiptPrinterAddress` (`host` or `host:port`, ESC/POS over TCP) or `receiptPrinterQueue` (a print queue on the computer itself, a USB printer, sent its jobs raw; never both: `NOT_APPLICABLE`, V29), `receiptPrinterWidth` (`MM_58` 32 columns, `MM_80` 48, `MM_80_512` 42, §33.14), `cashDrawer` (`NONE`, `RECEIPT_PRINTER`: needs a receipt printer), `customerDisplay`, `paymentTerminalAddress`, `paymentTerminalId` (strings until a processor is picked), `labelPrinterAddress`. Addresses take no scheme; a port must be 1 to 65535 (`WorkstationService.validateWrite`). `siteId`, the store it stands in: §36.6.

Read only, filled by the server: `paired`, `pairedAt`, `pairedHost`, `pairedPlatform` (`mac` / `win`), `clientVersion` (at pairing), `lastSeenAt` (when the key was last checked, at most every 5 minutes: `FindWorkstationByKeyOperation.TOUCH_INTERVAL`).

### 36.3 Table and pairing (V11)

`workstations`: the fields above, the standard columns with soft delete, and the server's `device_key_hash` (`BINARY(32)`, unique with `live_key`), `install_id` and `is_paired` (which mirrors `device_key_hash IS NOT NULL`, so the API can show and filter it). Neither the hash nor the install id is a field.

- **Pair** (`POST {path}/{id}/pair`, `devices.workstation.pair`), run on the computer being paired, with the row's `version`: a new 256-bit key (`SessionTokens.newToken`), answered once, stored as SHA-256. The row is locked; a paired row's key is replaced; any other live row of the company paired to the same `installId` is unpaired first (one row per install and company). Audited `PAIRED` (and `UNPAIRED` on the row it took the install from), on entity `workstation`, so the generic history shows it.
- **Unpair** (`POST {path}/{id}/unpair`, same permission, any computer): clears the key and what the computer said about itself, keeps `lastSeenAt`. `409 NOT_PAIRED` on an unpaired row. Audited `UNPAIRED`.
- Pairing bumps the version, as any change does; touching `lastSeenAt` doesn't (not a change of the record, not audited).
- A deleted row's key finds nothing (lookups read live rows only).

### 36.4 Identifying the computer

The client sends `X-Device-Key` (`DeviceKeys.HEADER`, allowed by CORS, never logged) on a company's requests once paired. `GET {path}/current` (no permission: the caller's own computer; listed in `RoutePermissionsMySqlTest.OPEN`) answers the row, enabled or not, or `404 DEVICE_NOT_PAIRED`. Elsewhere the header is ignored.

Other modules use `DevicesApi.workstation(uow, companyId, deviceKey)`: the live row of that company holding the key (`id`, `code`, `siteId`, `isEnabled`), or empty. The platform's `AuthFilter` will use `WorkstationKeys` (§36.6). A route that requires a device answers `403 DEVICE_NOT_PAIRED` when it is empty and checks `isEnabled` itself.

### 36.5 Tests

`WorkstationsMySqlTest`: defaults and read-only fields, peripheral rules, the key shown once and stored hashed, `current` with no, unknown and another company's key, pairing again, one row per install, unpair, delete, a disabled row through `DevicesApi`, the pair body's checks, a stale version and the permission.

### 36.6 A workstation's store and store accounts (built 2026-12-12, staff session B1)

Part of the POS sign-in design (§37). No migration: the A1 reset made `workstations.site_id` (V12) and `pos_store_accounts` (V13).

- **A workstation's store:** `siteId`, optional (a head office computer has none), a `STORE` site of the company: `422 siteId: NOT_A_STORE`, param `kind`, or the generic `INVALID_REFERENCE`. It is in the card's `general` section and the list. `DevicesApi.PairedWorkstation` carries it (`siteId`, null when none). A POS sign-in needs it to be the store account's store (`STORE_MISMATCH`, §37.6).
- **Store accounts** (`StoreAccount`, `/devices/store-accounts`, the generic entity routes, `devices.storeAccount.*`): a user account that belongs to one store of the company. It signs in with its password on that store's computers, and employees open POS sessions under it.
  - **Fields:** `userId` (required), `siteId` (required, a `STORE` site: `NOT_A_STORE`) and `isEnabled`.
  - **One per user in a company:** `userId` is unique (`ALREADY_EXISTS`). A deleted one frees the user, and the same user may be a store account in another company.
  - **The account may work in the company:** while the store account is enabled, its user must be enabled, with an enabled membership in the company (`422 userId: NOT_AN_ACTIVE_MEMBER`, through the new `UsersApi.isActiveMember`). A disabled store account isn't checked. The rule runs on every write, so a store account whose user lost access must be fixed or disabled before anything else about it changes. A POS session checks the membership again on every request, through `CompanyAccess` (§37.6).
  - **Why here, not on the membership:** users comes first among the modules and can't check a site.
  - **Shown at the sign-in** (2026-12-23): the login, `GET /auth/session` and `GET /auth/me` answers give a company `storeAccount: {siteId}` where the user is an enabled store account. Users comes first and can't read devices, so `DevicesModule` gives it a lookup at startup (`UsersApi.storeAccounts`, kept in `StoreAccountHints`). A hint for the client; the POS sign-in checks again.
  - `DevicesApi.storeAccount(uow, companyId, userId)` gives `StoreAccountInfo(id, siteId, isEnabled)`, enabled or not, or nothing for a head office account.
- **Module order:** `DevicesModule` moved after `InventoryModule` (`InventoryApi.sites`, `SiteInfo.isStore`). Nothing before inventory uses it, and its menu group comes later in `/meta`.
- **`WorkstationKeys`** (platform, `security`), published by devices (`WorkstationService`), for the `AuthFilter`: `workstationId(companyId, deviceKey)` gives the id of the company's live, enabled workstation paired to the key, in a transaction of its own. It touches `lastSeenAt` as `DevicesApi.workstation` does, at most every 5 minutes. Since B2 the `AuthFilter` calls it on every request made with a POS session (§37.6).
- **Tests:** `StoreAccountsMySqlTest` covers:
  - a workstation's store: a warehouse, another company's site, none;
  - the key lookups with the store, through another company and a disabled workstation;
  - a store account: the lookup, one per user, `NOT_A_STORE`, `REQUIRED`, `NOT_AN_ACTIVE_MEMBER` for no membership, a disabled membership and a disabled user, a disabled store account, moving it to another store, one per company, a deleted one freeing the user;
  - the permissions.

### 36.7 Known gaps and limits

- **`lastSeenAt` is only as fresh as the key checks**: `current` (the client calls it at launch and for "This computer"), the POS sign-in, and every request made with a POS session (§37.6). A computer used only for the back office is seen at launch.
- **`clientVersion` is written at pairing only.** An updated client shows its old version until paired again, unless a later ask adds it to `current` or a header.
- **No throttle on `current`.** A wrong key costs one indexed lookup; guessing a 256-bit key is not a concern.
- **One confirmation text for `pair`.** The client asked for a second text naming `pairedHost` when the row is paired; an action has one, so it says "a computer already paired to it is unpaired".

---

## 37. Staff

_Status: designed 2026-12-12 with the user, and built in four sessions the same day (the design file, docs/STAFF_AND_POS_SIGN_IN.md, was folded into this section and §36.6, then deleted). Session A1 built 2026-12-12: employees and commission plans in the `staff` module, employees as sales staff, back-office approvals removed (§32.7), the schema for the rest (POS roles, store accounts, POS sessions). Session A2 built 2026-12-12: POS roles, the `pos.*` permission split, employee PINs, `StaffApi.checkPin` and `posPermissions` (§37.5). Session B1 built 2026-12-12: a workstation's store and store accounts (§36.6). Session B2 built 2026-12-12: the POS sign-in (§37.6). What comes later is §37.7._

### 37.1 The model

- **Users are app accounts**, and user roles are the back office's: they say what can be done there. Head office accounts have no store; a store account (§36.6) belongs to one store. Both sign in with a password.
- **Employees are people**, for the POS and for sales: a staff ID and a PIN, one POS role, a home store and other stores they may work at, and optionally the user account of the same person.
- In a store, the store account signs the computer in; launching the POS asks for a staff ID and PIN, which open a POS session for that employee on that workstation under the account's session (§37.6). "Switch cashier" ends it and asks again. A head office account never opens the POS.
- **Permissions:** a permission whose name starts with `pos.` is a POS permission, given only by POS roles; every other one is a back-office permission, given only by user roles (§37.5). An account session holds the account's back-office permissions; a POS session holds those plus the employee's POS permissions. Anything set up in the back office is a back-office permission, even when it serves the POS (`staff.posRole.*`, `staff.employee.*`, `devices.storeAccount.*`).

### 37.2 Employees as built (A1)

- **Module** `StaffModule` (`modules/staff/`, menu group "Staff"), in `AllModules` after `PricingModule` and before `SalesModule`: it uses users (the `User` relation), inventory (`InventoryApi.sites`, new, `SiteInfo.isStore`: a store is a `STORE` site) and items (a rate's product or category), and sales uses it.
- **Employees** (`Employee`, `/staff/employees`, a document like `CommissionPlan`, `staff.employee.*`): `employeeNo` (the former sales staff code's pattern `[A-Z0-9][A-Z0-9_-]{0,19}`, create-only, unique in the company), `name`, `userId` (optional, at most one live employee per user in a company: `uq_employees_company_user`, `422 userId: ALREADY_EXISTS`), `homeSiteId` (required), `commissionPlanId`, `isEnabled`. Lines `stores` (`EmployeeSite`, `employee_sites`): `siteId`, the other stores they may work at.
- **Rules** (`EmployeeRules`): the home store and each listed one is a `STORE` site (`NOT_A_STORE`, param `kind`), each listed once (`DUPLICATE_STORE`), never the home store (`HOME_STORE_LISTED`). A site of another company is the generic `INVALID_REFERENCE`.
- **Since A2**: `posRoleId` and `pinSetAt` are fields, and the PIN actions are built (§37.5).
- **Commission plans** moved here unchanged (`CommissionPlan`, `CommissionPlanRate`, `CommissionPlanRules`, `CommissionBasis`, `CommissionEarnedOn`), at `/staff/commission-plans` (`staff.commissionPlan.*`). Commission entries, posting, the reports and reassigning (`sales.salesStaff.reassign`) stay in sales (§33.11), whose `CommissionRepository` (was `SalesStaffRepository`) keeps only the entries and reports.
- **`StaffApi`**: `employees(uow, companyId, ids)` (live, enabled or not: sales checks), `ownEmployee(uow, companyId, userId)` (the user's own enabled employee: a new invoice's default `salesStaffId`), `commissionPlans(uow, companyId, planIds)` (for posting and reassigning). `checkPin` and `posPermissions`: §37.5.

### 37.3 Schema (V9, V13, and V1's POS session)

- `employees`, `employee_sites`, `pos_roles`, `pos_role_permissions` and the commission plan tables are `V9__staff.sql`, before sales, whose `sales_staff_id` columns point at `employees`.
- `user_sessions` (V1) has `parent_session_id`, `pos_company_id`, `employee_id`, `workstation_id`, all NULL on an account session. A session row's `company_id` is always SYSTEM's, so a POS session's company is `pos_company_id`, paired with `employee_id` and `workstation_id` in their composite foreign keys (added by V9 and V12). `SchemaConventionsMySqlTest` knows it (`REFERENCING_COMPANY`), and treats `user_sessions` as a SYSTEM-owned target, for `parent_session_id`.
- `workstations.site_id` (V12) and `pos_store_accounts` (V13) are a workstation's store and store accounts since B1 (§36.6).

### 37.4 Tests

`EmployeesMySqlTest` (the document and its stores, the store rules, the staff ID and the user each once in a company and again in another, the PIN actions: audited, hash never shown, the permissions); `PosRolesMySqlTest` (POS roles give POS permissions only; user roles and overrides refuse them and an `allPermissions` user role holds none; `checkPin` at the home store, a listed one and a disabled line, a wrong PIN, no PIN, no role, a disabled role or employee, the throttle; a test module declares two `pos.test.*` permissions); `PermissionRegistryTest` (the split); `SalesCommissionsMySqlTest` (employees as sales staff, plans at their new path); the other sales tests seed an employee per user (`TestSeed.employee`, at the company's store `STORE`, `TestSeed.store`).

### 37.5 POS roles and PINs as built (A2)

- **The split** (`PermissionRegistry.isPos`): a permission whose name starts with `pos.` is a POS permission; every other one is a back-office permission. `backOfficeNames()` and `posNames()` are fixed at `freeze()`.
  - User roles and member overrides refuse POS permissions: `422 permissions` / `overrides: NOT_A_BACK_OFFICE_PERMISSION` (param `permissions`), checked before `UNKNOWN_PERMISSION`. A setup profile's user role that names one gets a warning, and the permission is left out.
  - A user's effective permissions are computed over the back-office ones (`EffectivePermissions` is given `backOfficeNames()` by every caller), so an `allPermissions` user role holds no `pos.*`. The same applies to the escalation checks (`RoleService.gives`, `AccessSnapshot`).
  - `GET /access/permissions` lists back-office permissions only. `GET /staff/pos-permissions` lists the POS ones.
  - The SYSTEM contexts (scheduler, outbox, setup) still hold every declared permission.
- **POS roles** (`PosRole`, `/staff/pos-roles`, `staff.posRole.read` / `.manage`): built like user roles (§16.15). Reads are generic. `POST` and `PATCH` are hand-written (`EntityEndpoints.writes`, `PosRoleService`, `PosRoleForms`) and take a `permissions` list in the body. `GET {id}/permissions` shows what the role gives.
  - Fields: `code` (create-only, `[A-Z][A-Z0-9_]{0,49}`, unique among live roles), `name`, `allPermissions` (every declared POS permission, including ones added later) and `isEnabled`. Disabled, never deleted.
  - `permissions` names declared POS permissions only: a back-office one is `422 NOT_A_POS_PERMISSION`, an undeclared one `UNKNOWN_PERMISSION`.
  - Audited as `CREATED` / `UPDATED` on `posRole`, with the permission list as one change.
  - No escalation check: a POS role gives nothing in the back office, so `staff.posRole.manage` is trusted with every POS permission.
  - None is seeded.
  - Since 4f (V21), the limits: `maxLineDiscountPercent`, `maxDocumentDiscountPercent`, `mayOverridePrice`, `maxPriceOverridePercent`, `maySellBelowCost` (§32.7, §33.15 step 4f).
- **Employees** gained `posRoleId` (optional, a `PosRole`; a disabled one newly named is the generic `422 DISABLED`, and one already saved stays) and the read-only `pinSetAt` (null: no PIN), in a new `pos` section of the layout.
  - There is no `hasPin` field. A computed field would have meant a `has_pin` column, so the client reads `pinSetAt != null` instead.
  - `pin_hash` is no field, so it never leaves the server, not even through the generic writes.
- **PIN actions** (`EmployeePinService`, `StaffController`, `staff.employee.pin`):
  - `setPin`, `POST /staff/employees/{id}/pin {pin}`: 4 to 8 digits, else `422 pin: INVALID_PIN` (`REQUIRED` when missing). The PIN is hashed with `PasswordHasher` before the transaction and replaces any earlier PIN. The answer is the employee, sent with `Cache-Control: no-store`.
  - `clearPin`, `POST .../clear-pin`: needs confirmation, is offered only when the employee has a PIN, and answers `409 NO_PIN` when they have none.
  - Both move the version and are audited as `PIN_SET` / `PIN_CLEARED` on `employee`, recording only the `pinSetAt` change.
  - A manager sets the PIN. An employee changing their own PIN comes with the POS screens (§33.15).
- **`StaffApi`**:
  - `checkPin(uow, companyId, employeeNo, pin, siteId, permission)` gives a `PosEmployee(id, employeeNo, name, permissions)` when all of these hold: the employee is enabled; their PIN matches; the site is their home store or an enabled line of their `stores`; their POS role is enabled and gives `permission` (the sign-in's is `pos.sale.make`; since the post-B2 fixes, before which the caller checked it after the throttle was cleared). Otherwise it gives nothing, so the result never says which check failed.
    - The staff ID is matched case aside, after trimming. Without a PIN the check still runs against a dummy hash, so it takes as long either way. A stronger hash replaces the stored one on success (`needsRehash`).
    - It is throttled per company and staff ID with `LoginThrottle.reserve`, using the login settings (`auth.login.maxFailures`, `auth.login.lockout`), in a throttle of the staff module's own: every check counts until one succeeds, and past the limit it throws `429 LOGIN_RATE_LIMITED`. Only a full success clears the count: a right PIN refused for want of the permission still counts, so the throttle never tells it apart from a wrong one.
  - `posEmployee(uow, companyId, employeeId, siteId)` (post-B2) gives the `PosEmployee` as it stands, empty in the same cases as `posPermissions`: for `GET /pos/session`.
  - `posPermissions(uow, companyId, employeeId, siteId)` gives what the role gives now: every declared POS permission for `allPermissions`, otherwise the stored ones still declared. It is empty when the employee or the role is disabled, there is no role, or (since B2) they may not work at the site.
  - Since B2, `PosEmployee` also names the POS role (`PosRoleRef(id, code, name)`), and `recordPosSignIn` writes `POS_SIGNED_IN` on the employee (§37.6).
- **Permission names need at least three segments** (`PermissionRegistry.NAME`), so §33.12's `pos.sale` is declared as `pos.sale.make` (B2); `pos.return` will be e.g. `pos.return.make` when the POS declares it.
- **`checkPin` takes the caller's transaction.** The hash check runs inside it, as a password check does at login.

### 37.6 POS sign-in as built (B2)

- **Module** `PosModule` (`modules/pos/`), in `AllModules` after `SalesModule` and before `CompaniesAdminModule`: it uses users (POS sessions), devices (the workstation, the store account), inventory (the store) and staff (the PIN, POS permissions). It declares `pos.sale.make` ("Sell at the POS: sign in to a till"), the first POS permission, and publishes `EmployeeAccess` (`PosService`). It has no entity and no menu group yet.
- **`POST /pos/sign-in {employeeNo, pin}`**, called with the store account's token, `X-Device-Key` and the company (`X-Company-Id` or the default). Open to any session (`RoutePermissionsMySqlTest`): the route makes its own checks. Refusals, in this order:

  | Refusal | When |
  |---|---|
  | `403 POS_SESSION` | called with a POS session's token |
  | `403 COMPANY_ACCESS_DENIED` | the account may not work in the company (the request's company is resolved through `CompanyAccess`, as on every route; this is the membership check B1 asked for) |
  | `422` | `employeeNo` or `pin` missing or not a string, another field |
  | `403 NOT_A_STORE_ACCOUNT` | the account is no enabled store account in the company |
  | `403 DEVICE_NOT_PAIRED` | no key, or not an enabled workstation of the company |
  | `403 STORE_MISMATCH` | the workstation has no store, or another store than the account's |
  | `429 LOGIN_RATE_LIMITED` | 20 failures on this workstation in the login lockout window (`PosModule.TILL_MAX_FAILURES`), or 5 for this staff ID on any workstation (`StaffApi.checkPin`, the login settings) |
  | `401 INVALID_CREDENTIALS` | an unknown or disabled employee, no PIN or a wrong one, not allowed at that store, no enabled POS role, or one that doesn't give `pos.sale.make`. Nothing says which. |

- **On success**, in one transaction:
  - `UsersApi.openPosSession` adds a `user_sessions` row: the account as `user_id`, its session as `parent_session_id`, and `pos_company_id`, `employee_id`, `workstation_id`. It expires with the account session (its `expires_at`), and replaces the account session's earlier POS sessions: one employee at a time on a till.
  - `StaffApi.recordPosSignIn` writes `POS_SIGNED_IN` on the employee's history, by the store account, with `workstationId`.
  - The key lookup touches the workstation's `lastSeenAt` (at most every 5 minutes).
  - The answer, sent with `Cache-Control: no-store`: `{token, expiresAt, idleTimeoutSeconds, employee{id, employeeNo, name, posRole{id, code, name}}, workstation{id, code}, store{id, code, name}, companyId}`.
- **Throttles:** the till's counts every failure on the workstation, whoever it was for; a success gives back only its own attempt (`LoginThrottle.release`, new), so a cashier signing in doesn't wipe someone else's guesses. The staff ID's is `checkPin`'s (§37.5): per company and staff ID, whatever the workstation.
- **The idle timeout:** `auth.posSession.idleTimeout` (an ISO duration like the other auth settings; default 30 minutes, or the account's idle timeout if that is shorter). Longer than `auth.session.idleTimeout` fails at startup.
- **Ending a POS session:**
  - `POST /pos/sign-out` (no company needed): with a POS session's token, ends it; with an account session's, ends that session's POS sessions and keeps the account signed in.
  - `/auth/logout` with a POS session's token ends it only; with the account's, ends the account session and its POS sessions.
  - Everything that ends a user's sessions (a password set, a user disabled, the caller's own password change ending their other sessions) ends their POS sessions too: they share the `user_id`.
  - When the per-request check below refuses the employee, the session is revoked, not only refused (`SessionAuthenticator.endPosSession`): undoing the cause doesn't bring it back.
  - Pairing a workstation again, or unpairing it, ends the POS sessions opened on it (and on a row the pairing took the install from): `UsersApi.endPosSessionsAt`, called by `WorkstationService`. A POS session is bound to the workstation's id, so without this it would follow the workstation to the next computer paired to it.
  - `POST /auth/me/password` with a POS session's token is `403 POS_SESSION`: it would end the account session the till runs under.
- **Requests with a POS session (`AuthFilter`):**
  - `SessionAuthenticator.Principal` gained `pos`, a `Pos(companyId, employeeId, workstationId)`, null for an account session.
  - As soon as the token resolves, on every route: `EmployeeAccess.posPermissions(userId, companyId, employeeId, workstationId)` must answer, else the session is ended and the answer is `401 SESSION_INVALID`. It answers nothing when the employee is disabled or gone, has no enabled POS role or one without `pos.sale.make`, may not work at the workstation's store (home store or an enabled line), the workstation is disabled, gone or has no store, the account is no longer that store's enabled store account, or the account's membership of the company is no longer active (`UsersApi.isActiveMember`, post-B2). Then `X-Device-Key` must find the session's own workstation (`WorkstationKeys`), else `403 DEVICE_NOT_PAIRED`, so a copied token is useless on another computer; that one leaves the session alone, so whoever sends a copied token can't end the till's. (Post-B2, the order was swapped so that a disabled workstation ends its sessions, rather than answering `DEVICE_NOT_PAIRED`.)
  - The company is the session's: another `X-Company-Id` is `403 COMPANY_ACCESS_DENIED`. The permissions are the account's back-office ones there (`CompanyAccess`; none, during its cache's lag after a membership is disabled: `403 COMPANY_ACCESS_DENIED`, as for an account session) plus the employee's POS ones.
  - `RequestContext.employeeId` is the employee, null outside the POS. `RequestContexts.isPosSession(ctx)` says it without resolving a company (the sign-in and the password change use it).
  - Nothing of it is cached: a POS request makes three short transactions (the session, the employee, the key) besides the cached `CompanyAccess`, and a change applies on the next request.
- **The sessions table** (`SessionRepository`):
  - A POS session is live only while its account session is (`findActive` joins it): not revoked, not expired, not idle.
  - Using a POS session touches its account session too, so a till in use keeps the account signed in.
  - Housekeeping (login and `users.purge-expired-sessions`) deletes POS sessions first (dead ones, and any under a dead account session), then the dead account sessions no POS session points at. The parent's foreign key has no cascade, and the baseline is frozen (§35.7).
- **Session restore (§3.4):** `GET /auth/session` with a POS session's token answers with its own expiry and the POS idle timeout. A kept account token keeps its POS sessions while it lives; a kept POS token works while its account session lives and it wasn't idle too long.
- **`GET /pos/session`** (post-B2): with a POS session's token, the sign-in's answer without the token, as it stands now (`PosSessionView`: `UsersApi.posSession`, `DevicesApi.workstationById`, `StaffApi.posEmployee`, the store), so a till restoring a kept POS token can show who is signed in. With an account token, `404 NO_POS_SESSION`. Open to any session (`RoutePermissionsMySqlTest`).
- **What differs from the design:**
  - `pos.sale.make`, not `pos.sale` (three segments, §37.5).
  - `EmployeeAccess` is implemented by `pos`, not `staff`: the check spans the store account and the workstation's store (devices) as well as the employee (staff), the same rules as the sign-in, so they live together.
  - The setting is `auth.posSession.idleTimeout`, not `auth.posIdleTimeoutMinutes`.
  - The staff ID's throttle counts on every workstation, not per workstation (it is `checkPin`'s).
  - Added: a sign-in replaces the account session's earlier POS session; the account's token signs the POS out; `POS_SESSION` on the password change; the per-request check covers the store account and the workstation's store as well as the employee.
- **Tests:** `PosSignInMySqlTest`: a sign-in and its answer and audit entry; each refusal in order; `INVALID_CREDENTIALS` for every bad credential; a POS token holding the account's permissions plus `pos.sale.make` (an account token never holds it) and failing without the key, with another workstation's key, a disabled workstation, or another company; the session ending when the employee is disabled, loses their POS role or their store (home store moved, store line disabled), the till moves to another store, the store account is disabled, the membership is disabled, after the idle timeout, when the account session is idle or expired, at sign-out with either token, at `/auth/logout` with either token, and when a new sign-in replaces it; an ended session staying ended when the cause is undone; pairing again or unpairing the till ending its sessions; `GET /pos/session`; dead sessions deleted at login, POS sessions first; both throttles. `PosRolesMySqlTest` also checks that a right PIN without the permission still counts towards the staff ID's lock. `BuiltInJobsMySqlTest` purges POS sessions; `LoginThrottleTest` covers `release`; `PosRolesMySqlTest` checks `posPermissions` at a store and the role in `PosEmployee`.

### 37.7 Later, with the POS (§33.15)

- **An employee changing their own PIN** at the till: moved out of 4f (2026-12-16), with the desktop's POS screens.
- **The rest of §33.12's permissions**, declared by the step that checks them: `pos.giftCard.*` (step 11), `pos.customerOrder.*` and `posAdmin.customerOrder.read` (step 9).
- Done: POS approvals with limits per POS role (4f, 2026-12-16); registers on a workstation, and sales, sessions and approvals recording the employee (4a to 4f); cheque limits per store (7c2, 2026-12-22).
- Kept from the design review: `price_changes.approved_by` (V8) records who approved a price change, a workflow step unrelated to PIN approvals.

### 37.8 The store account's session on a till

Client ask, done 2026-12-23, no migration. A till's account session idled out overnight (8 hours), so someone had to type the store password every morning, which cashiers shouldn't hold.

- **Decided with the user:** the session is extended at the first successful PIN sign-in, not at the login: for 90 days (`auth.tillSession.maxLifetime`), tied to the workstation, its token useless without that workstation's `X-Device-Key`. The client asked for it at the login, but sends no key there; a PIN also proves that an employee of the store is at that till.
- **Bound, not flagged:** `OpenPosSessionOperation` writes `pos_company_id` and `workstation_id` on the account session's own row (`SessionRepository.bindToTill`), columns only POS sessions used. Without a `parent_session_id` or an `employee_id` it stays an account session. `isTill` says it, and only such a session has no idle timeout, in the check and in the housekeeping. With a setting shorter than what the session has left, it keeps its end. The end is fixed: later sign-ins don't move it, so the password is asked for again at least every 90 days.
- **Checked on every request (`AuthFilter`)**, as a POS session is: `EmployeeAccess.tillAllowed` (the workstation enabled, in the store of that enabled store account, the membership active), else the session and its POS sessions are ended (`SessionAuthenticator.endTillSession`) with `401 SESSION_INVALID`; then the key, else `403 DEVICE_NOT_PAIRED`, which ends nothing. Then the company, which is the till's.
- **Without the key**, only `GET /auth/session` and `POST /auth/logout`: the client restores its kept token before it knows the company, and so which key to send. A copied token can therefore still read the account's name and its companies, and log the till out; nothing else.
- **Pairing again or unpairing** ends it with the workstation's POS sessions (`UsersApi.endPosSessionsAt`, whose rows it now matches).
- A disabled workstation or store account ends the session at its next request, not at the moment of the change; undone before any request, nothing was lost.
- Tests: `PosSignInMySqlTest`.
