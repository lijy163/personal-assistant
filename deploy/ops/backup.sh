#!/bin/bash
set -euo pipefail
umask 077
cd /var/lib/pa-ops
exec 9>backup.lock
flock -n 9 || exit 1
temp=$(mktemp -d /var/lib/pa-ops/work.XXXXXXXX)
cleanup() {
  if [[ -n "${cid:-}" ]]; then docker rm -f "$cid" >/dev/null || true; fi
  rm -rf -- "$temp"
}
trap cleanup EXIT
stamp=$(date +%Y%m%d-%H%M%S)
docker exec personal-assistant-postgres sh -ec 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc' >"$temp/database.dump"
docker exec personal-assistant-backend tar -C /app/files -czf - . >"$temp/files.tar.gz"
tar -tzf "$temp/files.tar.gz" >/dev/null
cid=$(docker run -d --rm --network none --memory 384m --cpus 0.75 --tmpfs /var/lib/postgresql/data:rw,size=256m --env POSTGRES_HOST_AUTH_METHOD=trust postgres:16-alpine)
for i in {1..60}; do
  if docker exec "$cid" pg_isready -h 127.0.0.1 -U postgres >/dev/null 2>&1; then break; fi
  sleep 1
done
docker exec -i "$cid" pg_restore -U postgres -d postgres --exit-on-error --no-owner --no-privileges <"$temp/database.dump"
docker exec "$cid" psql -X -U postgres -v ON_ERROR_STOP=1 -Atc "select count(*) from public.databasechangelog; select count(*) from public.blog_post; select count(*) from public.notification_channel;" > "$temp/counts"
test "$(head -1 "$temp/counts")" -gt 0
printf 'created=%s\nversion=%s\n' "$(date -Is)" "$(git -C /opt/personal-assistant rev-parse HEAD)" >"$temp/manifest.txt"
(cd "$temp"; sha256sum database.dump files.tar.gz counts >> manifest.txt)
# Only ciphertext is readable by the transfer account.
tar -czf - -C "$temp" database.dump files.tar.gz counts manifest.txt -C /opt/personal-assistant/deploy .env | openssl cms -encrypt -binary -aes-256-cbc -outform DER -out "$temp/archive.cms" /etc/pa-ops/recipient.pem
test -s "$temp/archive.cms"
name="pa-$stamp.cms"
install -m 640 -g pa-backup "$temp/archive.cms" "export/$name"
(cd export; sha256sum "$name" > "$temp/latest")
install -m 640 -g pa-backup "$temp/latest" export/.new
mv -f export/.new export/latest
touch verified
find export -name 'pa-????????-??????.cms' -type f -mtime +13 -delete
echo "restore_verified=$stamp rows=$(paste -sd, "$temp/counts")"
