# Deployment

How the staging server is built and run: from an empty AWS account to `https://stempy.api.lesconstructionssapete.com`, then how to ship new versions, read logs and take backups.

**Current state (2026-12-11):** `./deploy.sh push` hasn't been checked end to end since `feat/deployment` was merged on 2026-12-03; its database (last migrated to the old V23) must be dropped before the next deploy: the schema was rebuilt as a new baseline on 2026-12-09, frozen at V9 on 2026-12-11 and reset again on 2026-12-12 (V1 to V13, ARCHITECTURE.md §35.7), which won't validate against it. Then create the first company with `create-company` (README). PDFs are off (t4g.small, no `pdf` profile) until section 9 is done.

---

## 1. The setup

```
Internet --443/80--> EC2 VM (ca-central-1, Ubuntu 24.04 arm64, Elastic IP)
                     docker compose, one private network
                       caddy   ports 80/443, HTTPS certificate from Let's Encrypt
                         -> app    port 8080, not published (the jar on a Java 25 JRE)
                              -> mysql  port 3306, not published (mysql:8.4, data in a volume)
DNS at domain.com:  A record  stempy.api  ->  the Elastic IP
```

- **One VM runs everything** with Docker Compose. It is simple to reason about, and cheap: about US$20 a month.
- **Caddy** terminates HTTPS. It gets and renews the certificate by itself, and redirects HTTP to HTTPS.
- **The app** is reachable only through Caddy, so it trusts Caddy's `X-Forwarded-For` header for the client IP (`server.behindProxy=true`). Login throttling and sessions then see real client addresses.
- **MySQL** is never exposed to the internet. Its data lives in the `mysql-data` Docker volume.
- The jar is built on the dev machine. `./deploy.sh push` copies it with [deploy/](../deploy/) to the VM, which builds a small image and restarts the stack.

| File | What it is |
| --- | --- |
| [deploy/compose.yaml](../deploy/compose.yaml) | The three services, their volumes and health checks |
| [deploy/Dockerfile](../deploy/Dockerfile) | The app image: JRE + jar, non-root |
| [deploy/Caddyfile](../deploy/Caddyfile) | The HTTPS reverse proxy |
| [deploy/mysql/my.cnf](../deploy/mysql/my.cnf) | MySQL settings, shared with dev (`compose.dev.yaml`) |
| [deploy/.env.example](../deploy/.env.example) | Template of the server's secrets (the real file is only on the server) |
| [deploy.sh](../deploy.sh) | Deploy, logs, database shell, CLI commands, backups |

**Rough monthly cost** (ca-central-1, on-demand, USD):

| Item | Cost |
| --- | --- |
| t4g.small (2 vCPU, 2 GB) | about $12 |
| 30 GB gp3 disk | about $3 |
| Public IPv4 address | about $3.60 |
| Snapshots | about $1 |
| **Total** | **about $20** |

Move up to t4g.medium (4 GB, roughly twice the t4g.small) before turning PDFs on (section 9).

---

## 2. AWS account, once

1. **Protect the root user.** Sign in with the email the account was created with. In the account menu (top right), open **Security credentials** and choose **Assign MFA device**. Use an authenticator app.
2. **Create your everyday user.** In **IAM**, go to **Users > Create user**.
   - Tick **Provide user access to the AWS Management Console**.
   - Attach the **AdministratorAccess** policy.
   - Sign in as that user from now on, and give it MFA as well.
   - Keep the root user for billing and account settings only.
3. **Set a budget alert.** In **Billing and Cost Management**, go to **Budgets > Create budget** and choose **Monthly cost budget**.
   - Set the amount to $25 and enter your email.
   - AWS emails you when spending approaches or passes it.
4. **Pick the region.** In the region menu (top right), choose **Canada (Central) ca-central-1**. Everything below lives there, so the data stays in Quebec. Resources are per region: if something "disappears", check the region first.

---

## 3. The VM

### 3.1 Launch it

In **EC2**, choose **Launch instance**:

| Setting | Value |
| --- | --- |
| Name | `stempy-staging` |
| AMI | **Ubuntu Server 24.04 LTS**, architecture **64-bit (Arm)** |
| Instance type | `t4g.small` |
| Key pair | **Create new key pair**: name `stempy-staging`, type ED25519, format `.pem`. The browser downloads it once: keep it, for example as `~/.ssh/stempy-staging.pem`, never in the repository. |
| Network settings | **Create security group**. Allow SSH from **My IP**. Allow HTTPS and HTTP from the internet. |
| Storage | 30 GiB, gp3 |

Then choose **Launch instance**.

On your machine, protect the key, or ssh refuses it:

```bash
chmod 400 ~/.ssh/stempy-staging.pem
```

**If your home IP changes**, ssh stops working (port 22 only accepts "My IP"). In **EC2 > Security groups**, edit the group's inbound SSH rule and choose **My IP** again.

### 3.2 Give it a fixed address

The public IP of an instance changes when it is stopped and started. An Elastic IP does not.

1. In **EC2 > Network & Security > Elastic IPs**, choose **Allocate Elastic IP address**.
2. Select the new address, then choose **Actions > Associate Elastic IP address** and pick the `stempy-staging` instance.

The rest of this guide calls that address `<EIP>`.

### 3.3 Prepare it

```bash
ssh -i ~/.ssh/stempy-staging.pem ubuntu@<EIP>
```

On the VM:

```bash
# Updates
sudo apt-get update && sudo apt-get -y upgrade

# Docker Engine and the compose plugin, from Docker's own repository
sudo apt-get install -y ca-certificates curl rsync
sudo install -m 0755 -d /etc/apt/keyrings
sudo curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
sudo chmod a+r /etc/apt/keyrings/docker.asc
echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu $(. /etc/os-release && echo "$VERSION_CODENAME") stable" \
  | sudo tee /etc/apt/sources.list.d/docker.list >/dev/null
sudo apt-get update
sudo apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
sudo usermod -aG docker ubuntu     # docker without sudo, from the next login

# 2 GB of swap: a safety margin for a 2 GB machine running a JVM and MySQL
sudo fallocate -l 2G /swapfile && sudo chmod 600 /swapfile
sudo mkswap /swapfile && sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab

# Security updates install themselves (on by default on Ubuntu; this confirms it)
sudo dpkg-reconfigure -plow unattended-upgrades

sudo reboot   # picks up the kernel updates and the docker group
```

Log in again and check that `docker ps` works without sudo.

---

## 4. DNS at domain.com

The domain stays at domain.com; only one record is added.

1. Sign in to domain.com, open **lesconstructionssapete.com**, and go to its **DNS** settings.
2. Add a record:

| Type | Host / Name | Points to / Value | TTL |
| --- | --- | --- | --- |
| A | `stempy.api` | `<EIP>` | 300 (or the lowest offered) |

The host is relative to the domain: `stempy.api` gives `stempy.api.lesconstructionssapete.com`. If the domain's nameservers point somewhere else (Cloudflare, for example), add the record there instead.

Check from your machine. It can take a few minutes:

```bash
dig +short stempy.api.lesconstructionssapete.com    # must print <EIP>
```

Caddy can only get its certificate once this resolves and ports 80 and 443 are open.

---

## 5. First deploy

On your machine, in the repository:

1. **Tell `./deploy.sh` where the server is.** Add to the root `.env`:

   ```
   DEPLOY_HOST=ubuntu@<EIP>
   DEPLOY_SSH_KEY=~/.ssh/stempy-staging.pem
   ```

2. **Write the server's secrets:**

   ```bash
   cp deploy/.env.example deploy/.env     # git-ignored
   openssl rand -base64 24 | tr -d '/+='  # run twice: MYSQL_ROOT_PASSWORD and DATABASE_PASSWORD
   ```

   Edit `deploy/.env` with those passwords. Keep a copy in your password manager: MySQL is created with them, and changing them in the file later does not change them in MySQL.

3. **Upload the secrets, then deploy:**

   ```bash
   ./deploy.sh env     # becomes ~/stempy/.env on the server, readable by its owner only
   ./deploy.sh push    # build, copy, start; ends with a check of https://stempy.api.../health/ready
   ```

   The first start takes longer: Docker downloads the images, MySQL initializes, Flyway creates the schema, and Caddy gets the certificate.

4. **Create the first company and administrator.** This is the same as in the README, with the commands running on the server:

   ```bash
   ./deploy.sh cli create-company code=MYCO "description=My company" baseCurrencyCode=CAD \
       defaultLanguage=fr timeZone=America/Toronto countryCode=CA profiles=ca-tax,ca-accounts
   ./deploy.sh db
   ```

   In the database, run the SQL of the README's "Create a first company and user", which inserts the first user (one copy, so the two can't drift apart). Then:

   ```bash
   ./deploy.sh cli set-password ADMIN                    # prompts, no echo
   ./deploy.sh cli assign-role ADMIN MYCO ADMINISTRATOR
   ```

5. **Check it from outside:**

   ```bash
   curl -i https://stempy.api.lesconstructionssapete.com/health/ready    # 200
   curl -I http://stempy.api.lesconstructionssapete.com/health/ready     # 308 redirect to https
   ```

   Then log in with `POST /auth/login` (Postman: set the base URL to the new host). In `./deploy.sh db`, run `SELECT client_ip FROM user_sessions ORDER BY id DESC LIMIT 1;`. It should show your own public IP, not a 172.x Docker address.

---

## 6. Everyday use

| Task | Command |
| --- | --- |
| Ship the current code | `./deploy.sh push` (add `--verify` to run the full test suite first) |
| What is running? | `./deploy.sh status` (the deployed commit, container health, public check) |
| Follow the app's logs | `./deploy.sh logs` (or `logs caddy`, `logs mysql`; `-n 500` for more history) |
| SQL on the server | `./deploy.sh db` |
| CLI commands | `./deploy.sh cli <args>` |
| A shell on the VM | `./deploy.sh ssh` |
| Dump the database here | `./deploy.sh backup` (into `backups/`, git-ignored) |

**What `push` does:**
1. Builds the jar.
2. Copies it and `deploy/` to `~/stempy` with rsync. The server's `.env` is never touched.
3. Runs `docker compose up -d --build --wait`, which rebuilds the app image and replaces the container. Flyway applies any new migrations as the app starts.
4. Waits for every container to be healthy, then checks the public URL.

Expect a short outage while the new container starts (tens of seconds). That is fine for staging.

**The app's own log files** (rolled daily, the same as in dev) are in the `app-logs` volume:

```bash
./deploy.sh ssh
docker compose exec app ls /app/logs
docker compose exec app grep '<requestId>' /app/logs/stempy-erp.log
```

**After a reboot**, the containers start again by themselves (`restart: unless-stopped`).

---

## 7. Backups

Two layers. Both are on for staging; make them stronger before real data (section 9).

1. **Daily snapshots of the whole disk.** These are taken by AWS and kept 7 days. Set them up once:
   1. In **EC2 > Elastic Block Store > Volumes**, select the instance's volume and add the tag `Backup` = `daily`.
   2. In **EC2 > Elastic Block Store > Lifecycle Manager**, choose **Create lifecycle policy** and pick **EBS snapshot policy**.
      - Target: volumes tagged `Backup=daily`.
      - Schedule: every 24 hours.
      - Retention: 7.
      - Keep the default IAM role.

   To restore one, create a volume from the snapshot and swap it in, or launch a new instance from it.

2. **Database dumps on demand.** Run `./deploy.sh backup` before anything risky: a big migration, or an experiment on the data. It writes a consistent `mysqldump` to `backups/` on your machine.

   To restore a dump on the server:

   ```bash
   gunzip -c backups/stempy-<date>.sql.gz | ./deploy.sh db
   ```

   To load a copy of the server's data into dev:

   ```bash
   gunzip -c backups/stempy-<date>.sql.gz | ./dev db
   ```

   The dump includes `CREATE DATABASE`/`USE` for the server's database name. Edit those lines first if dev uses another name.

---

## 8. Troubleshooting

| Symptom | Look at |
| --- | --- |
| `push` says the containers are not healthy | It prints the last app logs. Usually a wrong `.env` value, or MySQL still initializing on the first run (run push again). |
| Containers healthy, but the public check fails | `dig +short stempy.api.lesconstructionssapete.com` must give `<EIP>`. The security group must allow 80 and 443. `./deploy.sh logs caddy` shows certificate errors. |
| `ssh: connection timed out` | Your IP changed: update the SSH rule in the security group (section 3.1). |
| The app restarts in a loop with `OutOfMemoryError` | Raise `-Xmx` in the server's `.env` (`JAVA_OPTS`), or move to a bigger instance. `free -h` on the VM shows the memory left. |
| Access denied for the database after editing `.env` | MySQL kept the passwords it was created with. Put the old ones back, or change them in MySQL first (`ALTER USER`, as root). |
| Disk filling up | `df -h` and `docker system df` on the VM. `docker image prune` removes old images (push already does it). |

---

## 9. Later

- **Turn PDFs on** (ARCHITECTURE.md §29): `compose.yaml` already has a `gotenberg` service (`gotenberg/gotenberg:9.12-chromium`, private network only, 1 GB limit) behind the `pdf` profile, and the app already points at it (`PDF_URL`). Until it runs, a PDF is `503 PDF_UNAVAILABLE` and the rest works. To turn it on:
  1. Move the VM to **t4g.medium** (EC2: stop the instance, **Actions > Instance settings > Change instance type**, start it; the Elastic IP stays).
  2. In the server's `.env`: `COMPOSE_PROFILES=pdf` (and raise `JAVA_OPTS` to `-Xmx1g` while at it), then `./deploy.sh env` and `./deploy.sh push`.
  3. Check: `./deploy.sh logs gotenberg` shows it healthy; a report's `export?format=pdf` answers a PDF.
- **Before real sawmill data**: accounting records must be kept 6+ years. Do one of these:
  - Move MySQL to **RDS** (managed backups, point-in-time restore, a standby if needed). The app only needs a new `DATABASE_HOST` and `DATABASE_USE_SSL=true`.
  - Keep MySQL here and send nightly dumps off the machine to **S3**, with a lifecycle rule for long retention.

  Also test a restore once: a backup that was never restored is a hope, not a backup.
- **Deploys from GitHub Actions**: the same steps as `push`, with the ssh key stored as a repository secret.
