#!/bin/sh
# Package only named inputs; never include a developer's .env, debug key or database.
set -eu
cd "$(dirname "$0")/.."
sh scripts/package-server.sh "$@"
./gradlew "$@" :tv:testDebugUnitTest :tv:lintDebug :tv:lintBenchmark :tv:lintRelease :tv:assembleBenchmark :tv:assembleRelease
version=$(node -p "require('./web/package.json').version")
# The installable local build uses the same debug key as previous ZIPs. Release stays unsigned.
apk=tv/build/outputs/apk/benchmark
node -e 'const {elements:[apk]}=require("./"+process.argv[1]+"/output-metadata.json");
  if (apk.versionName !== process.argv[2]) throw Error("APK and web version differ")' "$apk" "$version"
mkdir -p build/release
tmp=$(mktemp -d build/release/staging.XXXXXX)
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/deploy" "$tmp/docs"
cp build/server/vrubay.jar build/server/docker-compose.yml build/server/.env.example README.md SECURITY.md "$tmp/"
cp build/server/deploy/Dockerfile build/server/deploy/init-env.sh "$tmp/deploy/"
cp docs/server.md docs/behavior.md docs/vrubay-2.0.md "$tmp/docs/"
cp "$apk/tv-benchmark.apk" "$tmp/vrubay.apk"
file=build/release/vrubay-$version.zip
jar --create --no-manifest --file "$tmp.zip" -C "$tmp" .
mv "$tmp.zip" "$file"
echo "Ready: $file"
