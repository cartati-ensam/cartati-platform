# ADR-0003 — Docker Compose only, no Kubernetes

- Status: accepted
- Date: 2026-12-11

## Context

The cahier des charges lists Kubernetes (k3s) as "strongly recommended", not mandatory.
Docker Compose is an accepted option for containers. The project lasts four one-week sprints,
and every milestone counts only once it runs on the shared environment.

## Decision

The shared environment and local development use Docker Compose only
(`deploy/docker-compose.yml` and `deploy/docker-compose.infra.yml`).
The project uses no Kubernetes or k3s manifests and no Helm charts.

## Consequences

- One deployment tool to learn and debug, which leaves more time for the mandatory scope
  (OTP, timeout and reversal, idempotency, refunds, clearing, reconciliation).
- The cahier's DevOps requirements are still met with Compose:
  - each service has a health check, and `restart: unless-stopped` restarts it when it fails;
  - each CI pipeline publishes versioned images to GHCR;
  - the shared server is deployed automatically with `docker compose pull && up -d`.
- Things the project gives up: horizontal scaling, rolling updates and self-healing across
  several machines. None of them is needed for a single shared environment.
