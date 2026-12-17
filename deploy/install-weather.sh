#!/bin/bash
# Run as root from the project root. Arguments: weather and release public key files.
set -euo pipefail
umask 077
cd /opt/personal-assistant
for role in weather release; do
  account="pa-$role"
  key="$1"; shift
  ssh-keygen -lf "$key" >/dev/null
  if ! id "$account" >/dev/null 2>&1; then
    useradd --system --user-group -d "/var/lib/$account" -s /bin/sh "$account"
  fi
  [[ "$(getent passwd "$account" | cut -d: -f6)" == "/var/lib/$account" ]]
  install -d -m 755 -o root -g root "/var/lib/$account" "/var/lib/$account/.ssh"
  printf 'restrict,command="/usr/local/bin/%s" %s\n' "$account" "$(cat "$key")" >"/var/lib/$account/.ssh/authorized_keys"
  chmod 644 "/var/lib/$account/.ssh/authorized_keys"
  if command -v restorecon >/dev/null; then restorecon -R "/var/lib/$account"; fi
done
install -m 755 deploy/weather-relay.py /usr/local/bin/pa-weather
install -d -m 750 -g pa-weather /etc/pa-weather
if [[ ! -e /etc/pa-weather/token ]]; then
  python3 -c 'import secrets; print("pa_pat_"+secrets.token_urlsafe(32))' > /etc/pa-weather/token
fi
chown root:pa-weather /etc/pa-weather/token
chmod 640 /etc/pa-weather/token
hash=$(tr -d '\n' </etc/pa-weather/token | sha256sum | cut -d' ' -f1)
prefix=$(head -c14 /etc/pa-weather/token)
docker exec -i personal-assistant-postgres sh -c 'psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' <<SQL
BEGIN;
CREATE TEMP TABLE target AS SELECT user_id FROM notification_channel WHERE enabled AND channel_type='SERVER_CHAN';
DO \$\$ BEGIN IF (SELECT count(*) FROM target) <> 1 THEN RAISE EXCEPTION 'ambiguous channel'; END IF; END \$\$;
INSERT INTO personal_access_token(user_id,name,token_prefix,token_hash,scope)
SELECT user_id,'Codex 深圳天气专用','$prefix','$hash','notification:send' FROM target ON CONFLICT (token_hash) DO NOTHING;
INSERT INTO scheduler_job(user_id,job_name,job_type,cron_expression,enabled,config_json)
SELECT user_id,'深圳天气早报兜底','WEATHER_FALLBACK','0 30,40 7 * * ?',true,'{}' FROM target t
WHERE NOT EXISTS (SELECT 1 FROM scheduler_job WHERE user_id=t.user_id AND job_type='WEATHER_FALLBACK');
COMMIT;
SQL
# No shell or Docker access. The only operation is activating previously built local images.
cat >/usr/local/bin/pa-release <<'EOF'
#!/bin/sh
exec /usr/bin/sudo -n /usr/local/sbin/pa-activate
EOF
cat >/usr/local/sbin/pa-activate <<'EOF'
#!/bin/bash
set -euo pipefail
cd /opt/personal-assistant/deploy
exec </dev/null
/usr/bin/docker compose up -d --no-deps --no-build --pull never --wait --wait-timeout 160 backend
/usr/bin/docker compose up -d --no-deps --no-build --pull never --force-recreate nginx
curl -fsS http://127.0.0.1:8080/api/system/health >/dev/null
echo ready
EOF
chmod 755 /usr/local/bin/pa-release /usr/local/sbin/pa-activate
echo 'pa-release ALL=(root) NOPASSWD: /usr/local/sbin/pa-activate ""' > /etc/sudoers.d/pa-release
chmod 440 /etc/sudoers.d/pa-release
visudo -c -f /etc/sudoers.d/pa-release
