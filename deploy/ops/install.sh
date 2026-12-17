#!/bin/bash
set -euo pipefail
cd /opt/personal-assistant/deploy/ops
ssh-keygen -lf "$1" >/dev/null
openssl x509 -in "$2" -noout -checkend 86400
if ! id pa-backup >/dev/null 2>&1; then
  useradd --system --user-group -d /var/lib/pa-backup -s /bin/sh pa-backup
fi
test "$(getent passwd pa-backup | cut -d: -f6)" = /var/lib/pa-backup
install -d -m 755 /var/lib/pa-backup /var/lib/pa-backup/.ssh /etc/pa-ops /usr/local/lib/pa-ops
install -d -m 710 -g pa-backup /var/lib/pa-ops
install -d -m 750 -g pa-backup /var/lib/pa-ops/export
install -m 644 "$2" /etc/pa-ops/recipient.pem
install -m 755 monitor.py backup.sh export.sh /usr/local/lib/pa-ops/
printf 'restrict,command="/usr/local/lib/pa-ops/export.sh" %s\n' "$(cat "$1")" >/var/lib/pa-backup/.ssh/authorized_keys
chmod 644 /var/lib/pa-backup/.ssh/authorized_keys
if command -v restorecon >/dev/null; then restorecon -R /var/lib/pa-backup; fi
for task in backup monitor; do
  if [[ "$task" = backup ]]; then
    schedule='OnCalendar=*-*-* 03:15:00 Asia/Shanghai'
    script=backup.sh
  else
    schedule=$'OnBootSec=3min\nOnUnitInactiveSec=5min'
    script=monitor.py
  fi
  cat >"/etc/systemd/system/pa-$task.service" <<EOF
[Unit]
Description=Personal Assistant $task
After=docker.service network-online.target
[Service]
Type=oneshot
UMask=0077
ExecStart=/usr/local/lib/pa-ops/$script
TimeoutStartSec=15min
PrivateTmp=true
NoNewPrivileges=true
EOF
  cat >"/etc/systemd/system/pa-$task.timer" <<EOF
[Unit]
Description=Personal Assistant $task
[Timer]
$schedule
Persistent=true
[Install]
WantedBy=timers.target
EOF
done
systemctl daemon-reload
systemctl enable --now pa-backup.timer
systemctl start pa-backup.service
/usr/local/lib/pa-ops/monitor.py --check
systemctl enable --now pa-monitor.timer
