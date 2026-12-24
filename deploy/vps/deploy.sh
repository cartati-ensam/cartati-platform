#!/usr/bin/env bash
# Step 2 of deploy/vps/README.md. Installed on the VPS as /opt/cartati/deploy.sh by 01-setup-server.sh.
# It is the forced command of the CI key (user deploy): whatever the CI sends, only this script runs, and
# it accepts only:
#   deploy <service>   pull that service's new image, then bring the stack up to date
#   deploy all         pull every image, then bring the stack up to date
#   status             show the containers
# By hand on the server:  sudo -u deploy /opt/cartati/deploy.sh deploy all
set -euo pipefail

PLATFORM=/opt/cartati/platform
SERVICES="discovery-service gateway-service user-service acquirer-service switch-service fraud-service issuer-service card-service"
HEALTH_TIMEOUT=300   # seconds

# Over SSH the request is in SSH_ORIGINAL_COMMAND; by hand it is in the arguments.
request="${SSH_ORIGINAL_COMMAND:-$*}"
read -r verb target extra <<<"$request" || true

usage() { echo "usage: deploy <service>|all  ·  status   (services: $SERVICES)" >&2; exit 2; }
allowed='^[a-z -]*$'
[[ "$request" =~ $allowed ]] || usage          # letters, spaces and dashes only: no shell tricks
[ -z "${extra:-}" ] || usage

cd "$PLATFORM/deploy"
compose() { docker compose --env-file .env "$@"; }

if [ "${verb:-}" = status ]; then
  [ -z "${target:-}" ] || usage
  compose ps --format 'table {{.Service}}\t{{.Status}}\t{{.Image}}'
  exit 0
fi
[ "${verb:-}" = deploy ] && [ -n "${target:-}" ] || usage
if [ "$target" != all ] && [[ " $SERVICES " != *" $target "* ]]; then
  echo "unknown service: $target" >&2
  usage
fi

# One deployment at a time (two merges a few seconds apart): the second one waits for the first.
exec 9>/opt/cartati/deploy.lock
flock -w 900 9 || { echo "another deployment is still running" >&2; exit 1; }

echo "== $(date -u +%FT%TZ) deploy $target"
git -C "$PLATFORM" pull -q --ff-only
echo "platform at $(git -C "$PLATFORM" log --oneline -1)"

if [ "$target" = all ]; then
  compose pull -q
else
  compose pull -q "$target"
fi
# 'up -d' recreates only what changed: the pulled image, and any container whose compose settings changed.
compose up -d --remove-orphans

echo "== waiting for the containers to be healthy (max ${HEALTH_TIMEOUT}s)"
deadline=$((SECONDS + HEALTH_TIMEOUT))
while :; do
  # A container is not ready while it is not running, or while its healthcheck says starting/unhealthy.
  not_ready=$(compose ps -a --format '{{.Service}} {{.State}} {{.Health}}' \
    | awk '$2 != "running" || ($3 != "" && $3 != "healthy") {print $1}')
  [ -z "$not_ready" ] && break
  if [ $SECONDS -ge $deadline ]; then
    echo "NOT HEALTHY after ${HEALTH_TIMEOUT}s: $not_ready" >&2
    for s in $not_ready; do
      echo "---- last logs of $s" >&2
      compose logs --no-color --tail 60 "$s" >&2 || true
    done
    exit 1
  fi
  sleep 5
done

compose ps --format 'table {{.Service}}\t{{.Status}}\t{{.Image}}'
docker image prune -f >/dev/null
echo "== deploy $target OK"
