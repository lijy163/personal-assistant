#!/bin/bash
set -euo pipefail
cd /opt/personal-assistant
install -d -m 750 deploy/tls
cat >/opt/pa-certbot/update-tls <<'EOF'
#!/bin/bash
set -euo pipefail
cd /opt/personal-assistant/deploy/tls
install -m 600 /etc/letsencrypt/live/pa-ip/privkey.pem key.tmp
install -m 644 /etc/letsencrypt/live/pa-ip/fullchain.pem chain.tmp
mv key.tmp key.pem
mv chain.tmp chain.pem
docker exec personal-assistant-nginx nginx -t
docker exec personal-assistant-nginx nginx -s reload
EOF
chmod 750 /opt/pa-certbot/update-tls
cat >deploy/tls/ip.conf <<'EOF'
listen 443 ssl;
ssl_certificate /etc/nginx/pa-tls/chain.pem;
ssl_certificate_key /etc/nginx/pa-tls/key.pem;
ssl_protocols TLSv1.2 TLSv1.3;
EOF
/opt/pa-certbot/update-tls
cat >/etc/systemd/system/pa-ip-renew.service <<'EOF'
[Unit]
Description=Renew personal assistant IP certificate
After=network-online.target docker.service
[Service]
Type=oneshot
ExecStart=/opt/pa-certbot/bin/certbot renew --cert-name pa-ip -q --no-random-sleep-on-renew
ExecStartPost=/opt/pa-certbot/update-tls
EOF
cat >/etc/systemd/system/pa-ip-renew.timer <<'EOF'
[Unit]
Description=Check personal assistant certificate twice daily
[Timer]
OnCalendar=*-*-* 02,14:15:00
RandomizedDelaySec=900
Persistent=true
[Install]
WantedBy=timers.target
EOF
systemctl daemon-reload
systemctl enable --now pa-ip-renew.timer
