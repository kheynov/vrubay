#!/bin/sh
# One origin for QR, browser/WS checks and owner links. Never source user-supplied .env.
set -eu
cd "$(dirname "$0")/.."
fail() { echo "$1" >&2; exit 2; }
usage='Usage: sh deploy/init-env.sh https://music.example.com OR http://192.168.1.50:8080'
[ "$#" -le 1 ] || fail "$usage"
[ "$(id -u)" != 0 ] || fail 'Run as the non-root owner of ./data-v2'
[ ! -L .env ] && [ ! -L data-v2 ] || fail 'Refusing symlinks'
umask 077
if [ -e .env ]; then
    grep -q '^VRUBAY_PUBLISH_IP=' .env || fail 'Use a fresh v2 directory. Existing .env was not changed.'
    origin=$(sed -n 's/^VRUBAY_ORIGIN=//p' .env)
    [ "$#" = 0 ] || [ "${1%/}" = "$origin" ] || [ "${1%/}" = "$origin:80" ] || fail 'Existing .env differs. Edit it explicitly.'
else
    origin=${1:-}
    origin=${origin%/}
    # Require a single canonical authority; never interpolate arbitrary text in Compose.
    case "$origin" in
        *[!a-zA-Z0-9.:/-]*) fail "$usage" ;;
    esac
    authority=${origin#*://}
    host=${authority%:*}
    port=8080
    publish=127.0.0.1
    case "$authority" in
        *:*) external=${authority##*:}
             case "$external" in ''|0*|*[!0-9]*) fail "$usage" ;; esac
             [ "${#external}" -le 5 ] && [ "$external" -le 65535 ] || fail "$usage" ;;
        *) external='' ;;
    esac
    case "$origin" in
        https://*)
            host=$(printf '%s' "$host" | tr '[:upper:]' '[:lower:]')
            printf '%s\n' "$host" | grep -Eq '^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*$' || fail "$usage"
            origin="https://$host"
            if [ -n "$external" ] && [ "$external" != 443 ]; then origin="$origin:$external"; fi ;;
        http://*)
            [ -n "$external" ] || fail "$usage"
            printf '%s\n' "$host" | awk -F '[.]' '
                NF != 4 { exit 1 }
                { for (i=1;i<=4;i++) if ($i !~ /^(0|[1-9][0-9]?[0-9]?)$/ || $i+0 > 255) exit 1 }
                !($1==10 || ($1==172 && $2>=16 && $2<=31) || ($1==192 && $2==168)) { exit 1 }' || fail "$usage"
            publish=$host
            port=$external
            if [ "$external" = 80 ]; then origin="http://$host"; fi ;;
        *) fail "$usage" ;;
    esac
    set -C
    printf 'VRUBAY_ORIGIN=%s\nVRUBAY_PUBLISH_IP=%s\nVRUBAY_PORT=%s\nVRUBAY_UID=%s\nVRUBAY_GID=%s\n' \
        "$origin" "$publish" "$port" "$(id -u)" "$(id -g)" > .env
fi
mkdir -p data-v2
case "$origin" in
    http://*) echo 'Warning: HTTP is unencrypted. Trusted home LAN only. Never expose this port to the internet.' >&2 ;;
esac
echo "Ready. Enter on TV: $origin"
