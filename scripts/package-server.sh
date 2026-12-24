#!/bin/sh
# Build the one file needed for updates. No Docker or access to the home server.
set -eu
cd "$(dirname "$0")/.."
case "$*" in
    '') ;;
    --offline) export npm_config_offline=true ;;
    *) echo 'Usage: sh scripts/package-server.sh [--offline]' >&2; exit 2 ;;
esac

./gradlew "$@" -PserverOnly :core:test :protocol:test :backend:test :backend:fatJar
npm --prefix web test
node scripts/smoke.mjs

out=build/server
mkdir -p "$out/deploy"
cp docker-compose.yml .env.example "$out/"
cp deploy/Dockerfile deploy/init-env.sh "$out/deploy/"
# Replace by rename so a running JVM never reads a partially overwritten archive.
staged=$(mktemp "$out/vrubay.jar.XXXXXX")
trap 'rm -f "$staged"' EXIT
install -m 0644 backend/build/libs/vrubay.jar "$staged"
mv "$staged" "$out/vrubay.jar"
echo "First install: $out/   Updates: $out/vrubay.jar"
