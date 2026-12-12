#!/usr/bin/env bash
# Builds the home hub and puts what the NAS needs in family/server/build/dist: copy that folder to the NAS and run
#   sudo docker compose up -d --build
# in it. Its data/ folder keeps the family between updates; copying a new build over leaves it alone.
set -e
here="$(cd "$(dirname "$0")" && pwd)"
. "$here/../../tools/env.sh"
cd "$TV_ROOT"
./gradlew -q :familyhub:installDist
out="$here/build/dist"
rm -rf "$out/familyhub"
mkdir -p "$out"
cp -r "$here/build/install/familyhub" "$out/"
cp "$here/Dockerfile" "$here/compose.yml" "$here/zimaos.yml" "$out/"
# The apps the hub hands out: the release APKs from the last ./gradlew :family:assembleRelease, if any.
rm -rf "$out/apps"
mkdir -p "$out/apps"
cp "$here"/../build/outputs/apk/*/release/FedoraFamily-*-release.apk "$out/apps/" 2>/dev/null || true
echo "Ready: $out"
