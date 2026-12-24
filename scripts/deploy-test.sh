#!/bin/sh
# Check the actual Compose rendering without starting the Docker daemon.
set -eu
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
scenario() {
    d=$tmp/$1
    mkdir -p "$d/deploy"
    cp docker-compose.yml "$d"
    cp deploy/init-env.sh "$d/deploy"
    (
        cd "$d"
        sh deploy/init-env.sh "$2"
        [ -d data-v2 ]
        cp .env previous
        sh deploy/init-env.sh
        cmp previous .env
        docker compose config --format json > actual.json
        node - "$3" "$4" "$5" <<'JS'
const assert = require('node:assert/strict')
const service = require('./actual.json').services.vrubay
const [origin, host, port] = process.argv.slice(2)
assert.equal(service.environment.VRUBAY_ORIGIN, origin)
assert.ok(service.cap_drop.includes('ALL'))
assert.ok(service.security_opt.includes('no-new-privileges:true'))
assert.doesNotMatch(service.user, /^(0|root)(:|$)/)
assert.ok(service.volumes.some(v => v.target === '/opt/vrubay/vrubay.jar' && v.read_only))
assert.equal(service.ports[0].host_ip, host)
assert.equal(String(service.ports[0].published), port)
assert.equal(service.ports[0].target, 8080)
assert.match(service.healthcheck.test[1], /127\.0\.0\.1:8080\/health/)
assert.ok(service.volumes.some(v => v.source.endsWith('/data-v2') && v.target === '/data'))
JS
    )
}
scenario proxy https://Music.Example.com:443/ https://music.example.com 127.0.0.1 8080
scenario lan http://192.168.10.50:9123 http://192.168.10.50:9123 192.168.10.50 9123
scenario default http://10.2.3.4:80 http://10.2.3.4 10.2.3.4 80
mkdir -p "$tmp/invalid/deploy"
cp deploy/init-env.sh "$tmp/invalid/deploy"
for bad in http://0.0.0.0:80 http://example.com:5000 http://172.32.0.1:8080 http://10.0.0.999:80 http://10.0.0.1:99999 https://host/path; do
    if sh "$tmp/invalid/deploy/init-env.sh" "$bad" 2>/dev/null; then exit 1; fi
    [ ! -e "$tmp/invalid/.env" ]
done
echo 'OK: deploy configuration'
