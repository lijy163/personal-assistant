#!/bin/bash
# Exercise the actual control flow in a temporary directory, with no Docker daemon.
set -euo pipefail
base=$(cd "$(dirname "$0")" && pwd)
tmp=$(mktemp -d)
trap 'rm -f "$tmp"/{run,trace,lock}; rmdir "$tmp"' EXIT
cd "$tmp"
sed -e 's|^cd /opt/personal-assistant/deploy$|:|' -e 's|/run/pa-activate.lock|lock|' "$base/activate.sh" >run
docker(){
  echo "$*" >>trace
  if [[ "$1" == inspect ]]; then echo "old-image"; fi
  if [[ "$*" == "compose up "*backend && "$SCENARIO" != ok ]]; then
    [[ "$SCENARIO" == recover ]] && grep -q 'previous deploy-backend:latest' trace
    return
  fi
  return 0
}
curl(){
  case "$*" in
    */health) echo '{"data":{"status":"UP","database":"UP"}}' ;;
    */index.html) echo '/assets/index-mock.js' ;;
    */me) echo 401 ;;
    *) return 1 ;;
  esac
}
export -f docker curl
for mode in ok recover fail; do
  : >trace
  rc=0; SCENARIO=$mode bash run || rc=$?
  case $mode in
    ok) test "$rc" = 0 ;;
    recover) test "$rc" = 1; grep -q 'previous deploy-nginx:latest' trace ;;
    fail) test "$rc" = 2 ;;
  esac
done
echo 'activation, image rollback and rollback-failure signals passed'
