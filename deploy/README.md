# Shared environment: run the whole CARTATI system

There is no server (decision of 2026-12-12). The **shared environment** is one **integration machine**
that runs `docker-compose.yml` with the images built by each team's CI on GitHub (GHCR). Today the
integration machine is the project manager's PC. Every team can run the same thing on its own machine.

| File | What it starts |
|---|---|
| `docker-compose.infra.yml` | Infrastructure only: PostgreSQL (one database per service), RabbitMQ, Zipkin, plus Prometheus and Grafana with `--profile observability`. For a team that runs its own services from its IDE. |
| `docker-compose.yml` | The whole system: the infrastructure above **plus** the 8 services, from their GHCR images. Never builds anything. Each service is capped at 512 MB. |
| `.env.example` | Every setting and secret. Copy it to `.env` (never committed). |
| `postgres/init-databases.sh` | Creates the 6 databases and their roles at the first start of PostgreSQL. |

## 1. Prerequisites (once)

- **Docker Desktop** running, with at least **6 GB of memory** for Docker (Settings → Resources).
- **Access to the images on GHCR.** Two cases:
  - the org's packages are **public**: nothing to do;
  - they are **private** (`docker pull` answers `unauthorized`): log in once with a GitHub personal
    access token (classic) that has the `read:packages` scope:
    ```
    docker login ghcr.io -u <your-github-login>
    ```
    and paste the token as the password.

## 2. First start

From `cartati-platform/deploy/`:

```
cp .env.example .env
```

Edit `.env`:
1. Replace every `change-me` with a real password.
2. Generate the two card-service keys (card-service refuses to start without them) and paste them
   into `CARD_PAN_KEY` and `CARD_HMAC_KEY`:
   - Git Bash: `openssl rand -base64 32` (run it twice: one value per key)
   - PowerShell:
     ```
     $b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
     ```
   Keep these two keys: if they change, the cards already issued can no longer be read or found.
3. Generate the two issuer-service keys of the one-time codes the same way (issuer-service
   refuses to start without them; run the command twice, one value per key):
   - `OTP_HMAC_SECRET`: checks the code typed by the customer.
   - `OTP_ENCRYPTION_KEY`: keeps the waiting code encrypted until the customer reads it in the app.
     It must be exactly the output of the command (32 bytes in Base64).
   Changing them later only affects the codes waiting to be typed (5 minutes at most).
4. Generate the JWT signing key the same way and paste it into `JWT_SECRET` (shared by user-service
   and the gateway). user-service refuses to start without it, or with the old `change-me…` value.
   Changing it later only forces everyone to log in again.

Then:

```
docker compose --env-file .env pull
docker compose --env-file .env up -d
```

The first start takes 2 to 3 minutes: each service waits for PostgreSQL, RabbitMQ and Eureka to be
healthy before it starts.

## 3. Check that everything runs

```
docker compose --env-file .env ps
```

Every line must show `healthy`. Then open:

| What | Address |
|---|---|
| Eureka: every service must be listed | http://localhost:8761 |
| Gateway (entry for clients) | http://localhost:8080 |
| RabbitMQ console (user and password from `.env`) | http://localhost:15672 |
| Zipkin: traces | http://localhost:9411 |
| Prometheus: metrics (only with `--profile observability`) | http://localhost:9090 |
| Grafana (`admin` / `GRAFANA_ADMIN_PASSWORD`, only with `--profile observability`) | http://localhost:3000 |

Each team service is also published **on this machine only** (127.0.0.1), for Swagger
(`/swagger-ui.html`) and the endpoints the gateway does not expose. The frontends call the gateway only
(routes and CORS: `services/README.md`):

| Service | Port | Team | Modules (owner) |
|---|---|---|---|
| acquirer-service | 8082 | A | `payment` (P1 Hanane), `merchant` (P2 Mohamed) |
| switch-service | 8084 | B | `routing` (P3 Azar), `clearing` (P4 Safia) |
| fraud-service | 8089 | B | `detection` (P4 Safia), `token` (P4 Safia, bonus) |
| issuer-service | 8087 | C | `authorization` (P5 Btissam), `reconciliation` (P7 Mouad) |
| card-service | 8090 | C | (P6 Soufiane) |

`user-service` (8081) is **not** published (CFL-60): called directly, it would trust any `X-User-Id`. Go through
the gateway: `http://localhost:8080/api/auth/login` and `/api/users/**`. Its Swagger is available when it runs
alone in local development (`./mvnw` or IntelliJ).

Ports 8083, 8085, 8086 and 8088 are free since the services were merged (ADR-0004).

### Find a payment in Zipkin

1. Open http://localhost:9411 and click **Run Query** once to list recent traces.
2. In the search bar choose **tagQuery** and type `transactionId=<the payment's transactionId>`.
3. Open the trace: each service the payment went through is one line, with its duration. A red line is
   the service that failed, and a long one is the service that timed out.

The same id appears in the logs as `txn=<transactionId>`:
`docker compose --env-file .env logs card-service | grep txn=<transactionId>`.
A service that is missing from the trace has not applied the tracing rule yet
(`docs/conventions.md`, "Tracing").

### Dashboards (Prometheus + Grafana, CFL-55)

Start them with `docker compose --env-file .env --profile observability up -d`, then open
http://localhost:3000 (`admin` / `GRAFANA_ADMIN_PASSWORD`), menu **Dashboards**, folder **CARTATI**:

| Dashboard | Source | Shows |
|---|---|---|
| CARTATI — Paiements | the switch journal (`switch_db`), where every payment passes | number of payments, acceptance rate, refusals by code, payments waiting (EN_ATTENTE, OTP), amount accepted, switch latency p50/p95, automatic reversals, fraud refusals, the last 20 payments (masked card number only) |
| CARTATI — Services | Prometheus (Micrometer, `/actuator/prometheus` of the 8 services) | UP/DOWN per service, requests/s, 5xx errors, latency p95 per service and along the payment path (acquirer 5 s, switch 3 s, issuer 2 s), heap memory, active DB connections |

- The dashboards are files in `observability/grafana/dashboards/`: Grafana loads them at startup. A change made
  in the Grafana UI is lost at the next restart unless you export the JSON into that folder.
- Grafana reads `switch_db` with the role **`grafana_reader`**: SELECT only, no other database
  (`postgres/grafana-reader.sh`). Its password is `GRAFANA_DB_PASSWORD` in `.env`.
- The role is created automatically on a **new** volume. On a volume created before CFL-55, run once:
  `docker compose --env-file .env exec postgres bash /docker-entrypoint-initdb.d/20-grafana-reader.sh`
  (in Git Bash, put `MSYS_NO_PATHCONV=1 ` before the command).
- A refused payment is HTTP 200 + `REFUSEE`: refusals are counted on the Paiements dashboard, not as errors.
- Prometheus targets: http://localhost:9090/targets. Every service must be `UP`.

## 4. Day to day

| Need | Command (from `deploy/`) |
|---|---|
| Logs of one service | `docker compose --env-file .env logs -f card-service` |
| Take the new images after merges | `docker compose --env-file .env pull` then `docker compose --env-file .env up -d` |
| Restart one service | `docker compose --env-file .env restart card-service` |
| Also start Prometheus and Grafana | `docker compose --env-file .env --profile observability up -d` |
| Stop everything, **keep** the data | `docker compose --env-file .env down` |
| Stop everything and **delete all data** | `docker compose --env-file .env down -v` (the databases are recreated empty at the next start) |

## 5. Reproducible deployment (demo, sprint review)

`latest` is the last image built from `main`: it changes at every merge. Before a demo, pin the versions
you tested: each CI also pushes the image with the **git SHA** of its commit. In `.env`:

```
TAG_CARD=d660fc8...        # the full commit SHA shown in the repo's Actions run
```

then `docker compose --env-file .env up -d`. The same `.env` gives the same system every time.

## 6. When something goes wrong

| Symptom | Cause and fix |
|---|---|
| `pull` → `unauthorized` | The packages are private: `docker login ghcr.io` (step 1). |
| `pull` → `manifest unknown` | That image was never built: the CI of its repo is red. Tell the team that owns it. |
| `required variable CARD_PAN_KEY is missing a value` | Generate the two card keys in `.env` (step 2). |
| `required variable OTP_HMAC_SECRET is missing a value` | Generate the OTP key in `.env` (step 3). |
| `required variable OTP_ENCRYPTION_KEY is missing a value`, or issuer-service stops with `cartati.otp.encryption-key must be 32 random bytes in Base64` | Generate the OTP encryption key in `.env` (step 3), with the command as is. |
| `required variable JWT_SECRET is missing a value`, or user-service stops with `JWT_SECRET …` | Generate the JWT key in `.env` (step 4). |
| A service stays `unhealthy` or restarts in a loop | `docker compose --env-file .env logs <service>`. Most often: a database password that differs from `SERVICE_DB_PASSWORD` used at the FIRST start of PostgreSQL. Fix `.env`, then `down -v` and `up -d`. |
| `port is already allocated` | Something else uses the port (often a service started from the IDE). Stop it. |
