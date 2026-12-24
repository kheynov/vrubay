#!/bin/sh
# Exercise the packaged files with a private temporary DB. Never publish a LAN port here.
set -eu
cd "$(dirname "$0")/.."
unset VRUBAY_ORIGIN VRUBAY_PORT VRUBAY_PUBLISH_IP VRUBAY_UID VRUBAY_GID COMPOSE_FILE COMPOSE_PROJECT_NAME
tmp=$(mktemp -d)
project=vrubay-test-$$
compose() { docker compose -p "$project" -f "$tmp/docker-compose.yml" "$@"; }
cleanup() {
    if [ -f "$tmp/.env" ]; then compose down --rmi local || true; fi
    rm -rf "$tmp"
}
trap cleanup EXIT
cp build/server/docker-compose.yml build/server/vrubay.jar "$tmp/"
mkdir "$tmp/deploy"
cp build/server/deploy/Dockerfile build/server/deploy/init-env.sh "$tmp/deploy/"
cd "$tmp"
origin=https://music.example.com
sh deploy/init-env.sh "$origin"
# Compose assigns an unused loopback port. The origin remains the address of the proxy.
export VRUBAY_PORT=0
compose up -d --build --wait --wait-timeout 100
base=http://$(compose port vrubay 8080)
case "$base" in http://127.0.0.1:*) ;; *) exit 1 ;; esac
request() { curl --noproxy '*' -fsS -H 'Host: music.example.com' -H "Origin: $origin" "$@"; }
request "$base/health" | grep -Fxq '{"status":"ok"}'
test -s data-v2/vrubay.sqlite
test -w data-v2/vrubay.sqlite
link=$(compose run --rm -T --no-deps vrubay pair-owner)
case "$link" in "$origin/pair#"*) ;; *) exit 1 ;; esac
token=${link#*#}
request -D headers -H 'Content-Type: application/json' --data "{\"token\":\"$token\"}" "$base/api/v2/pairings/owner/confirm" >/dev/null
cookie=$(sed -n 's/^[Ss]et-[Cc]ookie: \([^;]*\);.*/\1/p' headers | head -1)
test -n "$cookie"
compose up -d --no-build --force-recreate --wait --wait-timeout 100
base=http://$(compose port vrubay 8080)
request -H "Cookie: $cookie" "$base/api/v2/sessions/me" | grep -q '"OWNER"'
echo 'OK: container health, host data, owner and restart'
