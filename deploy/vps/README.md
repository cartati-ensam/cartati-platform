# Deploying the backend on the VPS

The shared environment is one VPS (OVHcloud VPS-2: 4 vCores, 8 GB RAM, 75 GB NVMe, Ubuntu 26.04 LTS, Spain)
running `deploy/docker-compose.yml` with the images built by each team's CI and stored in GHCR.

```
team repo: merge on main → CI tests → image pushed to GHCR (:latest and :<sha>)
                                    └─ repository_dispatch "deploy" ──▶ cartati-platform: deploy.yml
                                                                          └─ SSH (forced command) ──▶ VPS: /opt/cartati/deploy.sh
                                                                                                        git pull, compose pull, up -d, wait healthy
```

Frontends are not on the VPS (they go to Vercel, later). Step 5 only prepares HTTPS for them.

| Step | What | Who | Status |
|---|---|---|---|
| 1 | Prepare the server: Docker, swap, `deploy` user, SSH keys, code, `.env`, firewall | DevOps lead | done 2026-12-24 |
| 2 | Deploy script on the server | DevOps lead | done 2026-12-24 |
| 3 | GitHub secrets and workflows (CD) | DevOps lead | done 2026-12-25 |
| 4 | First deployment and checks | DevOps lead | done 2026-12-25 (21/21 scenarios against the VPS) |
| 5 | HTTPS for the frontends (Caddy) | DevOps lead | in review |

## Server layout

| Path | Content |
|---|---|
| `/opt/cartati/platform` | clone of `cartati-platform` (read-only, public repo), updated by `git pull` at each deploy |
| `/opt/cartati/platform/deploy/.env` | the secrets of the server. Created once on the server, `600`, owner `deploy`. **Never** copied into Git or GitHub. |
| `/opt/cartati/deploy.sh` | the deploy script (step 2), the only command the CI key may run |
| `/home/deploy/.ssh/authorized_keys` | the CI public key, restricted to `deploy.sh` |

Users: `ubuntu` (administration, sudo, SSH key only) and `deploy` (member of `docker`, no sudo, used by the CI).

## Step 1: prepare the server

Script: [`01-setup-server.sh`](01-setup-server.sh). It is idempotent: running it again changes nothing that is already done
and **never** regenerates an existing `.env` (the card keys must never change once cards exist).

On your machine, create two SSH keys (no passphrase for the CI one, it is used by GitHub Actions):

```bash
ssh-keygen -t ed25519 -f ~/.ssh/cartati_vps -C "cartati admin"           # your own access as ubuntu
ssh-keygen -t ed25519 -f ~/.ssh/cartati_ci_deploy -N "" -C "cartati ci"   # GitHub Actions, user deploy
```

Copy the script to the server and run it as root with both public keys:

```bash
scp deploy/vps/01-setup-server.sh ubuntu@<VPS_IP>:/tmp/
ssh ubuntu@<VPS_IP> "sudo CI_PUBKEY='$(cat ~/.ssh/cartati_ci_deploy.pub)' ADMIN_PUBKEY='$(cat ~/.ssh/cartati_vps.pub)' bash /tmp/01-setup-server.sh"
```

What it does:

1. Updates Ubuntu, installs `git`, `ufw`, `openssl`, and Docker Engine + the compose plugin from Docker's repository.
2. Rotates the container logs (10 MB × 3 files per container), so the disk never fills up.
3. Adds 2 GB of swap (`vm.swappiness=10`): a safety net, the stack uses about 4 GB of the 8 GB.
4. Creates the `deploy` user (group `docker`), installs the CI key with
   `command="/opt/cartati/deploy.sh",restrict`: even if the private key leaked, it could only start a deployment,
   never open a shell. Adds your admin key to `ubuntu`.
5. Clones `cartati-platform` into `/opt/cartati/platform` and installs `deploy.sh` as `/opt/cartati/deploy.sh` (owner root).
6. Creates `deploy/.env` with **new random secrets** (formats from `.env.example`). Read a value on the server with
   `sudo grep ^ADMIN_ /opt/cartati/platform/deploy/.env`.
7. Firewall: only 22, 80 and 443 are open.
8. Checks that the server can pull the GHCR images.

Then, **after checking that `ssh -i ~/.ssh/cartati_vps ubuntu@<VPS_IP>` works**, turn off SSH passwords:

```bash
ssh -i ~/.ssh/cartati_vps ubuntu@<VPS_IP> "sudo bash -s" < deploy/vps/02-disable-ssh-passwords.sh
```

If you ever lock yourself out: OVHcloud control panel → VPS → KVM console (or rescue mode).

> **Docker and the firewall.** Docker writes its own iptables rules: a port published as `"8080:8080"` is reachable
> from the internet **even if ufw blocks it**. That is why `docker-compose.yml` and `docker-compose.infra.yml` publish every port
> on `127.0.0.1` only (gateway, Eureka, PostgreSQL, RabbitMQ, Zipkin, Prometheus, Grafana included). The only public entry will be Caddy on 80/443 (step 5).

## Step 2: the deploy script

[`deploy.sh`](deploy.sh), installed as `/opt/cartati/deploy.sh` by the setup script (rerun the setup script after
changing it: the server keeps a copy, a `git pull` does not update it). It is the forced command of the CI key, so it
accepts only three requests, from `$SSH_ORIGINAL_COMMAND` (or its arguments when run by hand):

| Request | Effect |
|---|---|
| `deploy <service>` | pulls that service's new image, then `docker compose up -d` (recreates only what changed) |
| `deploy all` | pulls every image, then `docker compose up -d` |
| `status` | `docker compose ps` |

Anything else (another word, a service that is not one of the 8, `;`, `$`...) is refused with exit code 2.
A deployment also:

- `git pull --ff-only` in `/opt/cartati/platform` first, so compose and init-script changes are deployed too;
- waits until every container is running and `healthy`; after 5 minutes it fails and prints the last logs of the
  containers that are not;
- removes the old images (`docker image prune -f`);
- takes a lock: two deployments a few seconds apart run one after the other.

By hand on the server: `sudo -u deploy /opt/cartati/deploy.sh deploy all`. From your machine, with the CI key:
`ssh -i ~/.ssh/cartati_ci_deploy deploy@<VPS_IP> status`.

**Rollback:** set the tag of the broken service to the last good commit SHA in the server `.env`
(e.g. `TAG_SWITCH=<sha>`; every image is also pushed as `:<sha>`), then run `deploy <service>` again.
Set it back to `latest` once the fix is merged.

## Step 3: GitHub (continuous deployment)

Organization secrets (`cartati-ensam` → Settings → Secrets and variables → Actions), visible to the 4 repositories:

| Secret | Value |
|---|---|
| `DEPLOY_HOST` | the VPS IP |
| `DEPLOY_USER` | `deploy` |
| `DEPLOY_SSH_KEY` | content of `~/.ssh/cartati_ci_deploy` (the **private** key) |
| `DEPLOY_KNOWN_HOSTS` | output of `ssh-keyscan -t ed25519 <VPS_IP>`: the CI refuses any other server |
| `DEPLOY_DISPATCH_TOKEN` | fine-grained token, repository `cartati-platform` only, permission *Contents: read and write* (needed by `repository_dispatch`) |

Workflows:

- [`deploy.yml`](../../.github/workflows/deploy.yml) (cartati-platform): connects as `deploy` with `DEPLOY_SSH_KEY`,
  accepts only the server in `DEPLOY_KNOWN_HOSTS`, and sends `deploy <service>`. One deployment at a time
  (`concurrency: shared-environment`, none cancelled). Started by:
  - `repository_dispatch` type `deploy`, payload `{"service", "tag", "repository"}`, sent by the other workflows;
  - a change of `deploy/docker-compose*.yml` or `deploy/postgres/**` on main (`deploy all`);
  - by hand: Actions → deploy-shared-environment → Run workflow (choose the service, default `all`).
  Automatic runs always deploy `all`: GitHub keeps only one waiting run per concurrency group, so a request that
  arrives while another one waits replaces it. Deploying everything means the replaced request is not lost
  (images that did not change are not recreated). A run by hand deploys exactly the chosen service.
- each team's `backend.yml`: a last step on main, after the GHCR push of a service, sends the dispatch with the
  service name (`DEPLOY_DISPATCH_TOKEN`).
- `platform-services.yml`: a `deploy` job after the 3 platform images, which sends `all`. A dispatch made with the
  `GITHUB_TOKEN` would start no workflow, so it also uses `DEPLOY_DISPATCH_TOKEN`.

The result of every deployment is in cartati-platform → Actions → deploy-shared-environment.
If `DEPLOY_DISPATCH_TOKEN` is missing, the image is still pushed and the step only prints a warning.

The workflows stay owned by the DevOps lead (CODEOWNERS).

## Step 4: first deployment and checks

1. `deploy all` from the Actions tab (workflow_dispatch).
2. On the server: `docker compose ps` (12 containers healthy) and `docker stats --no-stream` (memory).
3. Scenarios against the server through an SSH tunnel
   (`ssh -i ~/.ssh/cartati_vps -L 8080:127.0.0.1:8080 -L 8084:127.0.0.1:8084 -L 8089:127.0.0.1:8089 ubuntu@<VPS_IP>`,
   then `./mvnw -B -Pscenarios -pl scenarios -am test` with `CLEARING_ACCESS_TOKEN` of the server).
4. A small merge in a team repo: check that the CI deploys it by itself.

Notes from the first run (2026-12-25):

- Use local ports 18080/18084/18089 for the tunnel (`-L 18080:127.0.0.1:8080 ...`) and `SCENARIO_BASE_URL`,
  `SCENARIO_SWITCH_URL`, `SCENARIO_FRAUD_URL` set to them, so the tunnel does not clash with a local stack.
- The scenarios change the admin password on its first login: afterwards it is the `.env` value followed by `A1!`.
- They leave test users and cards in the database (random phone numbers) and every fault-mode rule disabled.
- A brand-new database needs the BIN routes: switch-service V9 (CFL-125) provisions the issuer and 497010/11/12.

## Step 5: HTTPS for the frontends (Caddy)

Public address: **`https://159-173-84-247.sslip.io`** (no domain yet: sslip.io resolves `<ip-with-dashes>.sslip.io`
to that IP, and Let's Encrypt accepts it).

- [`deploy/caddy/Caddyfile`](../caddy/Caddyfile): HTTPS with a Let's Encrypt certificate that Caddy gets and renews
  by itself, forwarded to `gateway-service:8080`. Of the actuator only `/actuator/health` is public. Request bodies
  are capped at 1 MB, and security headers (HSTS, nosniff, no framing) are added.
- Service `caddy` in `docker-compose.yml`, profile `public`: it only starts where the `.env` has
  `COMPOSE_PROFILES=public` (the VPS), never on a dev machine. Certificates are kept in the `caddy_data` volume.
- Server `.env`: `COMPOSE_PROFILES=public` and `PUBLIC_HOST=159-173-84-247.sslip.io` (added by the setup script
  on a new server).

Everything else stays on `127.0.0.1`: the team services' own ports, the switch fault mode, Eureka, PostgreSQL,
RabbitMQ and Zipkin. Only what the gateway exposes is public, behind its JWT and role checks.

**Frontends (Vercel)**, for whoever deploys them:

1. Production environment of each frontend: `gatewayBaseUrl: 'https://159-173-84-247.sslip.io'`, `useMocks: false`.
2. Once the two Vercel addresses are known, add them to the server `.env` (keep the 4 local origins, exact origins,
   no final `/`):
   `CORS_ALLOWED_ORIGINS=http://localhost:4200,https://localhost,capacitor://localhost,http://localhost,https://<merchant-web>.vercel.app,https://<cardholder-app>.vercel.app`
   then recreate the gateway: `sudo -u deploy docker compose --env-file .env up -d gateway-service` in
   `/opt/cartati/platform/deploy`.

**With a domain later:** an `A` record to the VPS IP, then change `PUBLIC_HOST` in the server `.env`, run
`deploy all`, and update the frontends' `gatewayBaseUrl` and the CORS list.