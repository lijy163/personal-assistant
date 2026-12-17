#!/bin/bash
set -euo pipefail
umask 077
cd /opt/personal-assistant
ssh-keygen -lf "$1" >/dev/null
if ! id pa-brief >/dev/null 2>&1; then
  useradd --system --user-group -d /var/lib/pa-brief -s /bin/sh pa-brief
fi
test "$(getent passwd pa-brief | cut -d: -f6)" = /var/lib/pa-brief
install -d -m 755 /var/lib/pa-brief /var/lib/pa-brief/.ssh
install -d -m 750 -g pa-brief /etc/pa-brief
install -m 755 deploy/briefing/relay.py /usr/local/bin/pa-brief
install -m 750 deploy/briefing/news.py /usr/local/sbin/pa-news
printf 'restrict,command="/usr/local/bin/pa-brief" %s\n' "$(cat "$1")" >/var/lib/pa-brief/.ssh/authorized_keys
chmod 644 /var/lib/pa-brief/.ssh/authorized_keys
if command -v restorecon >/dev/null; then restorecon -R /var/lib/pa-brief; fi
if [[ ! -e /etc/pa-brief/token ]]; then
  python3 -c 'import secrets; print("pa_pat_"+secrets.token_urlsafe(32))' >/etc/pa-brief/token
fi
chown root:pa-brief /etc/pa-brief/token
chmod 640 /etc/pa-brief/token
hash=$(tr -d '\n' </etc/pa-brief/token | sha256sum | cut -d' ' -f1)
prefix=$(head -c14 /etc/pa-brief/token)
docker exec -i personal-assistant-postgres sh -c 'psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' <<SQL
BEGIN;
CREATE TEMP TABLE target AS SELECT user_id FROM notification_channel WHERE enabled AND channel_type='SERVER_CHAN';
DO \$\$ BEGIN IF (SELECT count(*) FROM target) <> 1 THEN RAISE EXCEPTION 'ambiguous channel'; END IF; END \$\$;
INSERT INTO personal_access_token(user_id,name,token_prefix,token_hash,scope)
SELECT user_id,'本机简报专用','$prefix','$hash','brief:worker' FROM target ON CONFLICT(token_hash) DO NOTHING;
COMMIT;
SQL
cat > /etc/systemd/system/pa-news.service <<'EOF'
[Unit]
Description=Refresh public technology sources
After=docker.service network-online.target
[Service]
Type=oneshot
ExecStart=/usr/local/sbin/pa-news
TimeoutStartSec=90
NoNewPrivileges=true
PrivateTmp=true
EOF
cat > /etc/systemd/system/pa-news.timer <<'EOF'
[Unit]
Description=Technology sources every four hours
[Timer]
OnCalendar=*-*-* 03,07,11,15,19,23:35:00 Asia/Shanghai
Persistent=true
[Install]
WantedBy=timers.target
EOF
chmod 644 /etc/systemd/system/pa-news.{timer,service}
systemctl daemon-reload
systemctl enable --now pa-news.timer
systemctl start pa-news.service
