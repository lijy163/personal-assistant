#!/bin/bash
set -euo pipefail
cd /opt/personal-assistant/deploy
exec 8>/run/pa-build.lock
flock -n 8 || exit 75
docker compose config -q
docker compose build backend nginx
bash workbench-smoke.sh
systemctl start pa-backup.service
/usr/local/sbin/pa-activate
