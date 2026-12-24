#!/bin/sh
# Run as the Linux account that should own and be able to inspect the database.
set -eu
cd "$(dirname "$0")/.."
if [ "$#" -gt 1 ]; then
    echo 'Usage: sh deploy/init-env.sh https://music.example.com' >&2
    exit 2
fi
if [ "$(id -u)" = 0 ]; then
    echo 'Run without sudo, as the user who will own ./data.' >&2
    exit 1
fi
umask 077
if [ -L .env ]; then
    echo 'Refusing to use a symlink for .env' >&2
    exit 1
fi
if [ ! -e .env ]; then
    origin=${1:-${VRUBAY_ORIGIN:-}}
    case "$origin" in
        https://?*) ;;
        *) echo 'Usage: sh deploy/init-env.sh https://music.example.com' >&2; exit 2 ;;
    esac
    case "${origin#https://}" in
        *[!a-zA-Z0-9.:-]*) echo 'Expected host[:port] without path or trailing slash' >&2; exit 2 ;;
    esac
    set -C
    token=$(openssl rand -hex 32)
    printf 'VRUBAY_ORIGIN=%s\nVRUBAY_TV_TOKEN=%s\n' "$origin" "$token" > .env
fi
mkdir -p data
# Upgrade existing installations without changing the domain, port or credentials.
grep -q '^VRUBAY_PORT=' .env || printf '\nVRUBAY_PORT=8080\n' >> .env
grep -q '^VRUBAY_UID=' .env || printf '\nVRUBAY_UID=%s\n' "$(id -u)" >> .env
grep -q '^VRUBAY_GID=' .env || printf '\nVRUBAY_GID=%s\n' "$(id -g)" >> .env
echo 'Ready: .env and ./data. Keep both private.'
