# CARTATI — Platform

Card-payment ecosystem built by three teams (acquirer, switch, issuer). This repo holds
what belongs to everyone:

| Folder | Content | Owner |
|---|---|---|
| `contracts/` | OpenAPI contracts, clearing file schema, event schemas, shared enums | all teams (reviewed changes only) |
| `services/` | starter services: discovery (8761), gateway (8080), user (8081) | project manager (DevOps lead) |
| `deploy/` | Docker Compose for local infra and the shared environment | project manager (DevOps lead) |
| `observability/` | Prometheus, Grafana provisioning | project manager (DevOps lead) |
| `docs/` | conventions, ADRs, AI-usage log, report | everyone |

**Start here:** [1 · Local setup and how to work](docs/guides/01-local-setup.md) ·
[2 · Working in Jira](docs/guides/02-jira.md) · [3 · Database structure](docs/guides/03-database.md) · [4 · Services and flows](docs/guides/04-services-and-flows.md)

Team repos: [`cartati-team-a`](https://github.com/cartati-ensam/cartati-team-a) ·
[`cartati-team-b`](https://github.com/cartati-ensam/cartati-team-b) ·
[`cartati-team-c`](https://github.com/cartati-ensam/cartati-team-c)

## Payment flow

```
Team A acquirer ──authorize──▶ Team B switch ──authorize──▶ Team C issuer
                ◀──decision───                ◀──decision───
evening:                        clearing file ─────────────▶ reconciliation
```

## Run the infrastructure locally

```bash
cd deploy
cp .env.example .env        # set the passwords
docker compose -f docker-compose.infra.yml up -d
```

To run the **whole system** (the shared environment), see [deploy/README.md](deploy/README.md).

| Tool | URL |
|---|---|
| RabbitMQ | http://localhost:15672 |
| Zipkin | http://localhost:9411 |
| Prometheus | http://localhost:9090 |
| Grafana | http://localhost:3000 |

## Whole system (shared environment)

```bash
cd deploy && docker compose --env-file .env up -d
```

Images come from GHCR, tagged by each repo's CI.

## Read next

- `docs/conventions.md` — versions, git, code rules, timeouts, ports, Definition of Done
- `docs/github-setup.md` — org, teams, rulesets, secrets
- `contracts/README.md` — contract rules and versioning
