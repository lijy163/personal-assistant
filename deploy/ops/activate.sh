#!/bin/bash
# Installed root-owned under /usr/local/sbin. Only fixed services may be activated.
set -euo pipefail
export PATH=/usr/sbin:/usr/bin:/sbin:/bin
cd /opt/personal-assistant/deploy
exec </dev/null 9>/run/pa-activate.lock
flock -n 9 || exit 75
docker compose config -q
for s in backend nginx; do
  docker image inspect "deploy-$s:latest" >/dev/null
  docker tag "$(docker inspect -f '{{.Image}}' "personal-assistant-$s")" "deploy-$s:previous"
done
activate() {
  docker compose up -d --no-deps --no-build --pull never --wait --wait-timeout 160 backend || return 1
  docker compose up -d --no-deps --no-build --pull never --force-recreate nginx || return 1
  for attempt in {1..15}; do
    if curl -fsS --max-time 4 http://127.0.0.1:8189/api/system/health |
      python3 -c 'import json,sys; d=json.load(sys.stdin)["data"]; sys.exit(not(d["status"]==d["database"]=="UP"))' &&
      curl -fsS --max-time 4 http://127.0.0.1:8189/index.html | grep -q '/assets/index-' &&
      [[ "$(curl --max-time 4 -sS -o /dev/null -w '%{http_code}' http://127.0.0.1:8189/api/auth/me)" == 401 ]]; then
      return 0
    fi
    sleep 2
  done
  return 1
}
if activate; then echo ready; exit 0; fi
echo 'Health gate failed. Restoring previous application images.' >&2
for s in backend nginx; do
  docker tag "deploy-$s:latest" "deploy-$s:failed"
  docker tag "deploy-$s:previous" "deploy-$s:latest"
done
if activate; then echo 'rollback healthy' >&2; exit 1; fi
echo 'rollback failed, operator intervention required' >&2
exit 2
