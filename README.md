# Stempy ERP Server

A modular ERP (Enterprise Resource Planning) backend for small and medium businesses, written in Java.

Stempy ERP is first and foremost a **learning project**. It started as a PHP / HTML / CSS / JavaScript app, was rebuilt with Node.js and React, and is now being rewritten in Java. The goal is less a finished product than the journey: learning by building, trying ideas as they come up, and refactoring when a better way shows up.

It is still built with real business needs in mind: the first place it is meant to be used is a sawmill. Every business works differently, so the core is kept generic and open. New domains plug in as modules, and adding a plain entity takes a few declarations rather than a full stack of classes.

The code tries to follow real-world practices: explicit layering, enforced module boundaries, transactions, migrations, permissions, and tests against a real database.

---

## Status

Early and evolving. Expect breaking changes.

**Working today**

- Multi-company users: one account can belong to several companies, with roles and per-user GRANT/DENY overrides per company
- Authentication with opaque server-side sessions (revocable), PBKDF2 password hashing, login throttling
- Role-based permissions, down to individual fields
- A declarative entity framework: describe an entity once and get safe, filterable, sortable, paginated queries plus create / update / soft delete endpoints
- Optimistic locking (`version`), soft deletes, RFC 7807 error responses, request ids in logs
- Master data: products and product categories, customers, currencies, units of measure; the company's settings and exchange rates
- Canadian sales taxes for every province and territory (GST, HST, QST, PST), data-driven, rounded on the document
- General ledger: chart of accounts, fiscal years and periods, dimensions, balanced journal entries with gapless numbers, reversals, trial balance and account ledger
- Sales invoices and credit notes: drafts with taxes computed as you type, posted to the general ledger in one transaction, in the customer's currency, printed as PDFs (see [docs/API_GUIDE.md](docs/API_GUIDE.md) §13)
- Every list and report exports as csv, xlsx or PDF; PDFs are rendered by Chromium (Gotenberg) in the user's language, with the company's logo
- Audit trail of every change, and document numbering per company (gapless or not)
- Server-driven UI metadata (`GET /meta`): resources, fields, layouts, actions and reports per caller, in French and English
- A scheduler for recurring jobs (cron or fixed interval, per company or install-wide), configured in the database and editable while the server runs, safe with several server instances, with retries, timeouts, "run now" and run history (see [docs/API_GUIDE.md](docs/API_GUIDE.md) §7)
- An outbox for work that must follow a business transaction without breaking it (emails, webhooks): async event subscribers, delivered after the commit with retries, safe with several server instances
- Flyway database migrations run at startup
- Tests: unit, end-to-end against MySQL, and ArchUnit rules that enforce module boundaries

**Planned** (see "Status and to-dos" at the top of [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md))

- Bulk actions, drill-downs and a Role Center for the desktop client; POS
- Vendors, purchasing, inventory, AR / AP, banking, fixed assets, approvals

---

## Tech stack

| Area        | Choice                                  |
| ----------- | --------------------------------------- |
| Language    | Java 25                                 |
| Build       | Maven (multi-module, wrapper included)  |
| Web         | Javalin 7                               |
| JSON        | Jackson                                 |
| Database    | MySQL 8, HikariCP, Flyway               |
| Documents   | fastexcel (xlsx), JMustache + Gotenberg (PDF) |
| Logging     | SLF4J + Logback                         |
| Tests       | JUnit, ArchUnit                         |

---

## Project layout

```
stempy-erp-server/
|-- shared/     Tiny generic value types (Money, CanadianAddress)
|-- platform/   Infrastructure: database, web, entities and queries, security, events, migrations
|-- modules/    Business domains (users, masterdata.items, ...)
|-- app/        Entry point, configuration loading, CLI commands
`-- docs/       Architecture reference, API guide, deployment, client update notes, Postman collection
```

Dependencies only flow one way: `app -> modules -> platform -> shared`.

Inside a business module, work goes through three layers: **Orchestrator -> Operation -> Repository**. The full set of rules lives in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

---

## Getting started

### Prerequisites

- JDK 25
- Docker, for MySQL 8.4 (the same image the server runs). A local MySQL 8.4 works too.

### Configuration

Database connection settings and secrets come from environment variables or a `.env` file at the repository root (git-ignored). Start from the template:

```bash
cp .env.example .env    # then edit the values
```

It holds `DATABASE_HOST`, `DATABASE_PORT`, `DATABASE_NAME`, `DATABASE_USER`, `DATABASE_PASSWORD`, and `TEST_DATABASE_NAME` (MySQL tests only; it must end in `_test`).

Other settings (server port, session lifetimes, login lockout) live in [app/src/main/resources/application.properties](app/src/main/resources/application.properties).

### MySQL in Docker

```bash
./dev deps up       # MySQL 8.4 on 127.0.0.1:${DATABASE_PORT} (with DATABASE_NAME and TEST_DATABASE_NAME),
                    # and Gotenberg (PDFs) on 127.0.0.1:${PDF_PORT:-3000}
./dev deps down     # stop it (the data stays, in the mysql-dev-data volume)
./dev deps reset    # delete both databases and start fresh
```

It is defined in [compose.dev.yaml](compose.dev.yaml) and shares its server settings ([deploy/mysql/my.cnf](deploy/mysql/my.cnf)) with the deployment, so dev and the server run the same MySQL. The database and user come from `.env` and are created when the volume is first made. Your user must be in the `docker` group (`sudo usermod -aG docker $USER`, then log out and back in).

**Moving from a MySQL installed on the machine:** dump the dev database, free port 3306, start the container, and load the dump:

```bash
mysqldump -h 127.0.0.1 -u <DATABASE_USER> -p --single-transaction --no-tablespaces <DATABASE_NAME> > ~/stempy-dev.sql
sudo systemctl disable --now mysql
./dev deps up
./dev db < ~/stempy-dev.sql
./dev verify        # the tests' database is created empty; the tests fill it
```

### Build and run

```bash
./mvnw package -DskipTests
java -jar app/target/stempy-erp-server.jar      # http://localhost:8080
```

Migrations run automatically on startup.

### Deployment

The staging server runs the app, MySQL and Caddy (HTTPS) with Docker Compose on one AWS VM; `./deploy.sh push` builds and ships a new version. See [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md).

### Development script

`./dev` wraps the usual loops (`./dev help` lists everything):

```bash
./dev start | stop | restart | status   # background server; restart keeps the old one up if the build fails
./dev run                              # foreground server, Ctrl+C to stop
./dev compile                          # quick compile check
./dev test [Pattern]                   # e.g. ./dev test 'CustomersE2ETest#creates*'
./dev verify                           # full build + tests, MySQL required
./dev logs | warn                      # follow the main log or the WARN/ERROR log
./dev errors [days] | grep <re> [days] | req <requestId>   # search current and archived logs
./dev deps up | down | reset            # MySQL 8.4 and Gotenberg in Docker (see above)
./dev db                               # mysql shell on the dev database from .env
```

The background server runs from a copy of the jar in `.run/`, so rebuilding (including `./dev verify`) does not pull classes out from under it.

### Logs

The server logs to the console and to `logs/` (set `LOG_DIR` to move it):

- `logs/stempy-erp.log`: INFO and above, rolled daily or at 50MB, gzipped into `logs/archive/`, kept 90 days (3GB cap)
- `logs/stempy-erp-warn.log`: WARN and ERROR only, kept 1 year (1GB cap)

Each line carries the request id (`[...]` after the thread name), so `./dev req <id>` pulls up one whole request. Configuration: [app/src/main/resources/logback.xml](app/src/main/resources/logback.xml).

### Create a first user

On a fresh database nobody can call the API yet, and companies can't be created through it, so insert the first company and user by hand (after the server has started once, so the tables exist). The first migration already holds the SYSTEM user and company, both id 1: rows made by hand name SYSTEM as their creator. Companies and users belong to the SYSTEM company (`company_id = 1`); currencies and roles are the new company's own.

```sql
INSERT INTO companies (company_id, version, code, description, base_currency_code, default_language, time_zone,
                       country_code, is_enabled, created_at, created_by, updated_at, updated_by)
VALUES (1, 0, 'MYCO', 'My company', 'CAD', 'fr', 'America/Toronto', 'CA', TRUE, UTC_TIMESTAMP(), 1, UTC_TIMESTAMP(), 1);
SET @company = LAST_INSERT_ID();
-- The currency the company keeps its books in (base_currency_code is an ISO code, checked by the server).
INSERT INTO currencies (company_id, version, code, name, is_enabled, created_at, created_by, updated_at, updated_by,
                        live_key)
VALUES (@company, 0, 'CAD', 'Canadian dollar', TRUE, UTC_TIMESTAMP(), 1, UTC_TIMESTAMP(), 1, 1);
-- Roles are each company's own: this one gives every permission, including those of later releases.
INSERT INTO roles (company_id, version, code, name, description, all_permissions, is_enabled, created_at, created_by,
                   updated_at, updated_by, live_key)
VALUES (@company, 0, 'ADMINISTRATOR', 'Administrator', 'Every permission, including those added by future releases',
        TRUE, TRUE, UTC_TIMESTAMP(), 1, UTC_TIMESTAMP(), 1, 1);
INSERT INTO users (company_id, version, user_no, name, is_enabled, created_at, created_by, updated_at, updated_by,
                   live_key)
VALUES (1, 0, 'ADMIN', 'Administrator', TRUE, UTC_TIMESTAMP(), 1, UTC_TIMESTAMP(), 1, 1);
```

The company has no units of measure or tax data yet: setup profiles will provide them (docs/FOUNDATION.md F11).

Then give it a password and the company's `ADMINISTRATOR` role:

```bash
java -jar app/target/stempy-erp-server.jar set-password ADMIN                  # prompts, no echo
java -jar app/target/stempy-erp-server.jar assign-role ADMIN MYCO ADMINISTRATOR
```

`assign-role` also adds the company membership and makes it the user's default company.

After that, the administrator creates the other users, roles and company access through the API (`/access`, docs/API_GUIDE.md §12).

The SYSTEM company has an `ADMINISTRATOR` role of its own: whoever holds `users.access.manage` there is an install administrator, who may give roles in every company at once (`/access/users/{id}/assign-role`), and the SYSTEM company's members manage the install-wide schedules (`/scheduler/schedules` with `X-Company-Id: 1`). It has no books: a request there reaches only users, access and schedules. To make the first user one too (it never becomes their default company):

```bash
java -jar app/target/stempy-erp-server.jar assign-role ADMIN SYSTEM ADMINISTRATOR
```

Then log in with `POST /auth/login`. See [docs/API_GUIDE.md](docs/API_GUIDE.md) for the request formats, or import the Postman collection in [docs/postman/](docs/postman/).

### Run the tests

```bash
./mvnw test
```

The MySQL end-to-end tests use the database named by `TEST_DATABASE_NAME` and are skipped if it is unavailable; the PDF rendering test uses Gotenberg (`PDF_URL`, default the dev container) and is skipped likewise. Before merging to main, require both (`./dev deps up`), so an unreachable dependency fails the build instead of skipping its tests:

```bash
./mvnw verify -Dtests.requireDb=true -Dtests.requirePdf=true
```

---

## Documentation

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): what's in progress and what's next (at the top), then layout, layer rules, entity framework, and the design of each part
- [docs/FOUNDATION.md](docs/FOUNDATION.md): the foundation work in progress (schema rebuild, permissions, events), one item per session
- [docs/API_GUIDE.md](docs/API_GUIDE.md): how to call the API by hand
- [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md): the AWS staging server, from an empty account to deploying a new version
- [docs/CLIENT_UPDATES.md](docs/CLIENT_UPDATES.md): what changed on the server for the desktop client, newest first

---

## Feedback

This is a personal learning project, so I am not looking for large pull requests. Feedback is very welcome, though: if you spot a bug, a security issue, a design that could be simpler, or a Java idiom I am missing, feel free to open an issue.

---

## License

[MIT](LICENSE)
