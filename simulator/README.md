# Tomato Live Competition Simulator

Standalone asynchronous Python load & correctness simulator that exercises the real public HTTP APIs of Tomato Live (never touches Java services, DB, Redis, or RabbitMQ directly).

## Prerequisites
- Python 3.12+
- An isolated running Tomato Live backend with `EVALUATION_ENABLED=true` (defaults to `http://127.0.0.1:8088`).

## Setup (Windows PowerShell)
```powershell
cd simulator
python -m venv .venv
.\.venv\Scripts\Activate.ps1
pip install -r requirements.txt
Copy-Item .env.example .env
# Edit .env and set PAYMENT_WEBHOOK_SECRET to match your isolated test backend
```

## Environment Variables
See [.env.example](.env.example). Key variables:
- `BASE_URL` (default `http://127.0.0.1:8088`) — non-localhost targets require `--allow-remote`.
- `PAYMENT_WEBHOOK_SECRET` — required; must match backend HMAC-SHA256 secret (never hardcoded or printed).
- `RANDOM_SEED`, `OFFER_POLL_INTERVAL_SECONDS`, `LOCATION_UPDATE_INTERVAL_SECONDS`
- `RIDER_ACCEPT_PROBABILITY`, `OFFLINE_RIDER_PERCENT`, `IGNORED_OFFER_PERCENT`
- `RIDER_SPEED_KMPH`, `PICKUP_DELAY_SECONDS`, `DELIVERY_DURATION_SECONDS`, `DRAIN_SECONDS`

## Profiles
| Profile | Riders | Restaurants | Customers | Orders | Window | Capacity |
|---|---|---|---|---|---|---|
| `smoke` | 10 | 2 | 5 | 20 | 30s | 2 |
| `standard` | 100 | 10 | 20 | 200 | 120s | 2 |
| `competition` | 100 | 10 | 20 | 300 | 120s | 2 |
| `hotspot` | 100 | 1 | 20 | 300 | 120s | 2 |

## Commands
```powershell
python main.py --profile smoke
python main.py --profile standard
python main.py --profile competition
python main.py --profile hotspot
```
Optional flags: `--base-url`, `--seed`, `--lat`, `--lng`, `--drain-seconds`, `--report-dir`, `--burst`, `--allow-remote`.

## Simulation Time Compression
Pickup delay (`PICKUP_DELAY_SECONDS=1.0`) and delivery duration (`DELIVERY_DURATION_SECONDS=4.0`) are intentionally compressed so 100 riders with capacity 2 can recycle capacity across 300 orders within a 120-second window. Rider location pings still run independently every ~5 seconds with jitter.

## Metrics & Reports
Every run prints a console summary and writes a structured JSON report under `reports/sim_<profile>_<run_id>.json` (gitignored). Reports never contain JWTs, API keys, passwords, or webhook secrets.
- `window_end_snapshot` reports state at the exact generation-window end before draining.
- `ready_to_first_observed_offer` measures client-observed polling detection time, **not** authoritative server offer creation time.
- `dispatch_distribution` records offers per rider, distinct riders offered, unused riders, and max simultaneous pending offers per rider to establish a baseline before any balancing changes.

## Read-Only SQL Invariant Verification
Run [sql/verify_invariants.sql](sql/verify_invariants.sql) against your **isolated** PostgreSQL database after a run:
```powershell
docker exec -i <postgres-container> psql -U <db-user> -d <db-name> < sql\verify_invariants.sql
```
Every invariant row must report `violations = 0`.

## Safety
- Defaults to `http://127.0.0.1:8088` and refuses non-localhost URLs unless `--allow-remote` is explicitly passed.
- Do not run `competition` or `hotspot` against the AWS production deployment.
