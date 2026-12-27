# Tomato Live — Production Deployment Guide (AWS EC2 Mumbai)

## Target Server Specifications
- **OS:** Ubuntu 24.04 LTS (`x86_64`)
- **Size:** 2 vCPU, 8 GB RAM, 30 GB `gp3` volume
- **Domain:** `tomatolive-backend.duckdns.org` (DNS `A` record pointing to EC2 public IP)
- **Open inbound firewall/security group ports:** `22` (SSH, restricted to your IP), `80` (HTTP), `443` (HTTPS).
- **Do NOT expose:** `5432`, `6379`, `5672`, `15672`, `8080`.

> Local development (`backend/.env` + `docker-compose.redis.yml` + `spring.flyway.enabled=false`) is completely separate from production (`docker-compose.yml` + root `.env` + `SPRING_PROFILES_ACTIVE=prod` + Flyway + `ddl-auto=validate`).

---

## 1. Clone Repository
```bash
git clone https://github.com/Mangalasridharan/Tomato-Live.git
cd Tomato-Live
```

## 2. Create Production `.env` & Generate Secrets
```bash
cp .env.example .env
chmod 600 .env
```

Generate strong random secrets (never reuse dev credentials):
```bash
openssl rand -base64 32   # DB_PASSWORD
openssl rand -base64 32   # REDIS_PASSWORD
openssl rand -base64 32   # RABBITMQ_PASSWORD
openssl rand -base64 48   # JWT_SECRET (>= 32 bytes)
```

Edit `.env` (`nano .env`) and set:
- `DOMAIN=tomatolive-backend.duckdns.org`
- `DB_PASSWORD`, `REDIS_PASSWORD`, `RABBITMQ_PASSWORD`, `JWT_SECRET`
- `PAYMENT_WEBHOOK_SECRET` (evaluator-provided secret)
- `EVALUATION_ENABLED=true` *(for competition evaluation deployment; keep `false` for ordinary production)*
- `GEMINI_API_KEY` and `GEMINI_MODEL=gemini-3.5-flash-lite` *(optional; Google Gemini free tier intended for synthetic competition data; deterministic fallback runs if blank and `AI_SUPPORT_FALLBACK_ENABLED=true`)*

## 3. Build & Start the Stack
```bash
docker compose build
docker compose up -d
```

## 4. Verify Health & Migrations
```bash
# Container health
docker compose ps

# Check Flyway applied V1__initial_schema.sql and Hibernate validate passed
docker compose logs backend | grep -E "Flyway|Started BackendApplication"

# Public HTTPS health, Swagger UI, and OpenAPI JSON
curl -i https://tomatolive-backend.duckdns.org/actuator/health
curl -i https://tomatolive-backend.duckdns.org/v3/api-docs | head -c 300
curl -i -L https://tomatolive-backend.duckdns.org/docs | head -n 20
```

## 5. Verify Evaluation Actors (when `EVALUATION_ENABLED=true`)
```bash
curl -X POST https://tomatolive-backend.duckdns.org/api/eval/actors \
  -H "Content-Type: application/json" \
  -d '{"riders":2,"restaurants":1,"customers":1,"near":{"lat":12.9716,"lng":77.5946},"rider_capacity":2}'
```

## 6. Operations & Maintenance

### View Logs
```bash
docker compose logs -f --tail=100 backend
docker compose logs -f --tail=100 caddy
```

### Safe Restart (Preserves All Volumes)
```bash
docker compose restart backend
# Never run `docker compose down -v` in production — `-v` DELETES persistent volumes!
```

### Update Application
```bash
git pull origin main
docker compose build backend
docker compose up -d backend
docker compose ps
```

### PostgreSQL Backup & Restore (Custom Format)
> Note: Ubuntu users who are not in the `docker` group should prefix commands with `sudo` (e.g., `sudo docker compose ...`).
> Note: `/docker-entrypoint-initdb.d/01-init-app-user.sh` runs **only when initializing a brand-new empty PostgreSQL volume**. It does not run against an existing populated volume.

```bash
# Backup (resolves admin user & DB name inside the postgres container, fails loudly on error)
set -euo pipefail
umask 077
BACKUP_FILE="$HOME/tomato_live_$(date +%F_%H%M%S).dump"
docker compose exec -T postgres sh -c 'pg_dump -Fc -U "$POSTGRES_USER" -d "$POSTGRES_DB"' > "$BACKUP_FILE"

# Check that the archive directory is readable. Verify data with a test restore below.
docker compose exec -T postgres sh -c 'pg_restore --list' < "$BACKUP_FILE" > /dev/null
echo "Archive directory readable: $BACKUP_FILE"

# Copy off-host (example)
# scp "$BACKUP_FILE" user@backup-host:/backups/
# aws s3 cp "$BACKUP_FILE" s3://your-backup-bucket/tomato-live/

```

Test recovery separately in a fresh database on the initialized cluster. Use the same shell with `BACKUP_FILE` set. Choose an unused target name. The running backend stays on the original database.

```bash
set -euo pipefail
docker compose exec -T postgres sh -c 'createdb -U "$POSTGRES_USER" -O "$APP_DB_USER" tomato_live_restore'
docker compose exec -T postgres sh -c 'pg_restore --no-owner --no-privileges --exit-on-error -U "$POSTGRES_USER" --role="$APP_DB_USER" -d tomato_live_restore' < "$BACKUP_FILE"
docker compose exec -T postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$APP_DB_USER" -d tomato_live_restore -c "SELECT count(*) FROM users; SELECT version, success FROM flyway_schema_history;"'
```

### Rollback
```bash
git checkout <previous-commit-sha>
docker compose build backend
docker compose up -d backend
```

### Disk Space Monitoring
```bash
df -h
docker system df
```

## 7. Local Testing Without Public TLS
Use the HTTP-only override on `127.0.0.1:8088`:
```bash
docker compose -f docker-compose.yml -f docker-compose.local-test.yml up -d --build
curl http://127.0.0.1:8088/actuator/health
curl http://127.0.0.1:8088/v3/api-docs
```

## 8. Troubleshooting
- **Backend exits on startup:** Check `docker compose logs backend` for missing env vars, Flyway checksum mismatches, or Hibernate `ddl-auto=validate` errors.
- **Caddy cannot obtain TLS cert:** Confirm `tomatolive-backend.duckdns.org` resolves to the EC2 public IP and ports `80`/`443` are open inbound.
- **Redis healthcheck failing:** Ensure `REDIS_PASSWORD` has no unescaped `$` characters.
- **RabbitMQ failing:** Verify `RABBITMQ_DEFAULT_VHOST` matches `RABBITMQ_VIRTUAL_HOST` (default `tomato-live`).
