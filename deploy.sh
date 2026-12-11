#!/usr/bin/env bash
# Deploys Stempy ERP Server to its host (docs/DEPLOYMENT.md). Run ./deploy.sh help for the commands.
#
# The jar is built here and copied to the host with deploy/ (Dockerfile, compose.yaml, Caddyfile,
# mysql/); the host builds the image and restarts the stack with docker compose. Its secrets
# live only on the host, in ~/stempy/.env (uploaded once with ./deploy.sh env).
#
# Settings, from the environment or the repository's .env:
#   DEPLOY_HOST      ssh target, e.g. ubuntu@15.222.1.2 (required)
#   DEPLOY_SSH_KEY   private key file, e.g. ~/.ssh/stempy-staging.pem (optional)
#   DEPLOY_DIR       directory on the host, relative to its home (default stempy)
#   API_HOST         public host name, for the health check (default stempy.api.lesconstructionssapete.com)
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"

JAR="app/target/stempy-erp-server.jar"
BACKUP_DIR="$ROOT/backups"
HEALTH_TIMEOUT="${HEALTH_TIMEOUT:-120}"

c_red=$'\e[31m'; c_green=$'\e[32m'; c_yellow=$'\e[33m'; c_dim=$'\e[2m'; c_off=$'\e[0m'
[[ -t 1 ]] || { c_red=; c_green=; c_yellow=; c_dim=; c_off=; }
info() { printf '%s==>%s %s\n' "$c_green" "$c_off" "$*"; }
warn() { printf '%s==>%s %s\n' "$c_yellow" "$c_off" "$*" >&2; }
die()  { printf '%serror:%s %s\n' "$c_red" "$c_off" "$*" >&2; exit 1; }

usage() {
  cat <<EOF
Usage: ./deploy.sh <command> [args]

Deploy
  env                      Upload deploy/.env to the host as its secrets (first time, or after editing)
  push [--verify]          Build the jar (with --verify: full tests, MySQL required), copy it with
                           deploy/ to the host, rebuild and restart, then check https://\$API_HOST/health/ready
  status                   Containers on the host, and the public health check

Operate
  logs [service] [-n N]    Follow a service's logs (app, mysql, caddy; default app)
  ssh                      Shell on the host, in the deployment directory
  db                       mysql shell on the host's database (stdin works: ./deploy.sh db < file.sql)
  cli <args>               Run a CLI command in the app container, e.g.
                             ./deploy.sh cli set-password ADMIN
                             ./deploy.sh cli create-company code=MYCO baseCurrencyCode=CAD ... profiles=ca-tax
                             ./deploy.sh cli assign-role ADMIN MYCO ADMINISTRATOR
  backup                   mysqldump of the host's database into backups/ (gzipped, git-ignored)

Settings (environment or .env): DEPLOY_HOST (required), DEPLOY_SSH_KEY, DEPLOY_DIR, API_HOST.
EOF
}

# ---- settings ----

# Read only the keys needed from .env, without sourcing it as shell code. Real environment
# variables win, as they do for the server.
load_settings() {
  if [[ -f .env ]]; then
    local key value
    while IFS='=' read -r key value; do
      case "$key" in
        DEPLOY_HOST|DEPLOY_SSH_KEY|DEPLOY_DIR|API_HOST) printf -v "$key" '%s' "${!key:-$value}" ;;
      esac
    done < <(grep -E '^[A-Z_]+=' .env)
  fi
  DEPLOY_HOST="${DEPLOY_HOST:-}"
  DEPLOY_DIR="${DEPLOY_DIR:-stempy}"
  API_HOST="${API_HOST:-stempy.api.lesconstructionssapete.com}"
  DEPLOY_SSH_KEY="${DEPLOY_SSH_KEY:-}"
  DEPLOY_SSH_KEY="${DEPLOY_SSH_KEY/#\~/$HOME}"
  [[ -n "$DEPLOY_HOST" ]] || die "DEPLOY_HOST is not set (add DEPLOY_HOST=ubuntu@<elastic-ip> to .env)"

  SSH_OPTS=(-o ServerAliveInterval=30)
  if [[ -n "$DEPLOY_SSH_KEY" ]]; then
    [[ -f "$DEPLOY_SSH_KEY" ]] || die "DEPLOY_SSH_KEY: $DEPLOY_SSH_KEY not found"
    SSH_OPTS+=(-i "$DEPLOY_SSH_KEY")
  fi
}

# Runs a shell command on the host, in the deployment directory. -t when we have a terminal,
# so interactive commands (logs -f, mysql, password prompts) behave.
remote() {
  local tty=()
  [[ -t 0 && -t 1 ]] && tty=(-t)
  ssh "${SSH_OPTS[@]}" "${tty[@]}" "$DEPLOY_HOST" "cd $DEPLOY_DIR && $1"
}

# The same, never with a terminal: for piped input or output (dumps, uploads).
remote_pipe() { ssh "${SSH_OPTS[@]}" "$DEPLOY_HOST" "cd $DEPLOY_DIR && $1"; }

# "-T" for docker compose exec when there is no terminal on our side.
exec_tty_flag() { [[ -t 0 && -t 1 ]] || printf -- '-T'; }

public_healthy() { curl -fs -o /dev/null --max-time 5 "https://$API_HOST/health/ready"; }

# ---- commands ----

upload_env() {
  [[ -f deploy/.env ]] || die "deploy/.env not found: cp deploy/.env.example deploy/.env, then fill it in"
  grep -q 'change-me' deploy/.env && die "deploy/.env still has 'change-me' values; set real passwords first"
  ssh "${SSH_OPTS[@]}" "$DEPLOY_HOST" "mkdir -p $DEPLOY_DIR"
  if remote_pipe "test -f .env"; then
    warn "The host already has a .env. MySQL keeps the passwords it was created with:"
    warn "changing DATABASE_PASSWORD or MYSQL_ROOT_PASSWORD here does not change them in MySQL."
    local answer
    read -r -p "Replace the host's .env? [y/N] " answer
    [[ "$answer" == [yY] ]] || die "cancelled"
  fi
  remote_pipe "umask 077 && cat > .env" < deploy/.env
  info "Uploaded deploy/.env to $DEPLOY_HOST:$DEPLOY_DIR/.env (mode 600)"
}

push() {
  local verify=false
  [[ "${1:-}" == --verify ]] && verify=true

  remote_pipe "test -f .env" 2>/dev/null \
    || die "cannot reach $DEPLOY_HOST, or it has no $DEPLOY_DIR/.env yet (./deploy.sh env)"

  export MAVEN_OPTS="${MAVEN_OPTS:---sun-misc-unsafe-memory-access=allow}"
  if $verify; then
    info "Full verify (MySQL required), then building the jar"
    ./mvnw -q verify -Dtests.requireDb=true
  else
    info "Building the jar (tests skipped; --verify runs them)"
    ./mvnw -q package -DskipTests
  fi
  [[ -f "$JAR" ]] || die "build finished but $JAR is missing"

  local commit
  commit="$(git rev-parse --short HEAD)$(git diff --quiet HEAD || echo '-dirty')"
  info "Copying $commit to $DEPLOY_HOST:$DEPLOY_DIR"
  # deploy/ without its secrets files, and the jar next to the Dockerfile. No --delete:
  # the host's .env lives there too.
  rsync -az --exclude '.env' --exclude '.env.example' -e "ssh ${SSH_OPTS[*]}" \
    deploy/ "$DEPLOY_HOST:$DEPLOY_DIR/"
  rsync -az -e "ssh ${SSH_OPTS[*]}" "$JAR" "$DEPLOY_HOST:$DEPLOY_DIR/stempy-erp-server.jar"
  remote_pipe "echo '$commit' > DEPLOYED_VERSION"

  info "Rebuilding the image and restarting (waits for the containers to be healthy)"
  remote_pipe "docker compose up -d --build --remove-orphans --wait --wait-timeout $HEALTH_TIMEOUT" \
    || { warn "not healthy; last app logs:"; remote_pipe "docker compose logs --tail 40 app" >&2; exit 1; }
  remote_pipe "docker image prune -f >/dev/null"

  info "Checking https://$API_HOST/health/ready"
  local waited=0
  until public_healthy; do
    if (( waited >= 60 )); then
      warn "the containers are healthy, but https://$API_HOST/health/ready does not answer."
      warn "Does DNS point at the host (dig +short $API_HOST)? Are ports 80/443 open? ./deploy.sh logs caddy"
      exit 1
    fi
    sleep 3; (( waited += 3 ))
  done
  info "Deployed $commit: https://$API_HOST"
}

status() {
  remote_pipe "echo \"deployed: \$(cat DEPLOYED_VERSION 2>/dev/null || echo unknown)\"; docker compose ps"
  if public_healthy; then
    info "https://$API_HOST/health/ready: OK"
  else
    warn "https://$API_HOST/health/ready: not answering OK"
    return 1
  fi
}

logs() {
  local service=app
  if [[ $# -gt 0 && "$1" != -* ]]; then service="$1"; shift; fi
  local tail=100
  [[ "${1:-}" == -n && -n "${2:-}" ]] && tail="$2"
  remote "docker compose logs -f --tail $(printf '%q' "$tail") $(printf '%q' "$service")"
}

db_shell() {
  # The container's own MYSQL_USER / MYSQL_PASSWORD: no password on any command line.
  remote "docker compose exec $(exec_tty_flag) mysql sh -c 'MYSQL_PWD=\"\$MYSQL_PASSWORD\" exec mysql -u\"\$MYSQL_USER\" \"\$MYSQL_DATABASE\"'"
}

cli() {
  (( $# )) || die "usage: ./deploy.sh cli <set-password USER_NO | assign-role USER_NO COMPANY ROLE | create-company key=value... profiles=...>"
  local args
  args="$(printf '%q ' "$@")"
  remote "docker compose exec $(exec_tty_flag) app java -jar /app/app.jar $args"
}

backup() {
  mkdir -p "$BACKUP_DIR"
  local file
  file="$BACKUP_DIR/stempy-$(date -u +%Y%m%d-%H%M%S).sql.gz"
  info "Dumping the host's database to ${file#"$ROOT"/}"
  # One consistent snapshot (InnoDB), with CREATE DATABASE, so it restores on its own:
  # ./deploy.sh db < <(gunzip -c file)  or  gunzip -c file | ./dev db
  if remote_pipe "docker compose exec -T mysql sh -c 'MYSQL_PWD=\"\$MYSQL_ROOT_PASSWORD\" exec mysqldump -uroot --single-transaction --routines --events --databases \"\$MYSQL_DATABASE\"'" \
      | gzip >"$file"; then # pipefail: a failed dump fails the whole pipeline
    info "Backup done ($(du -h "$file" | cut -f1))"
  else
    rm -f "$file"
    die "backup failed"
  fi
}

cmd="${1:-help}"
shift || true

case "$cmd" in
  help|-h|--help) usage; exit 0 ;;
esac

load_settings
case "$cmd" in
  env)    upload_env ;;
  push)   push "$@" ;;
  status) status ;;
  logs)   logs "$@" ;;
  ssh)    ssh "${SSH_OPTS[@]}" -t "$DEPLOY_HOST" "cd $DEPLOY_DIR 2>/dev/null; exec bash -l" ;;
  db)     db_shell ;;
  cli)    cli "$@" ;;
  backup) backup ;;
  *) usage >&2; die "unknown command: $cmd" ;;
esac
