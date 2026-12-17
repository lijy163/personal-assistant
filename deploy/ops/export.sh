#!/bin/bash
set -euo pipefail
cd /var/lib/pa-ops/export
read -r digest file <latest
[[ "$file" =~ ^pa-[0-9]{8}-[0-9]{6}\.cms$ && "$digest" =~ ^[0-9a-f]{64}$ ]]
printf '%s %s\n' "$digest" "$file"
base64 "$file"
