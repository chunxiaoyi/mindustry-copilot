#!/bin/bash
# The official v160.9 jars (and, with --src, the game's source) into vendor/. They are not part of this repository.
set -euo pipefail
cd "$(dirname "$0")/.."; mkdir -p vendor; V=v160.9
get(){ # url file sha256
  if [ -f "$2" ] && echo "$3  $2" | sha256sum -c --quiet 2>/dev/null; then echo "ok   $2"; return; fi
  curl -fL --retry 3 -o "$2.part" "$1"; echo "$3  $2.part" | sha256sum -c --quiet; mv "$2.part" "$2"; echo "got  $2"
}
R=https://github.com/Anuken/Mindustry/releases/download/$V
get $R/Mindustry.jar vendor/Mindustry.jar 6ba1e7d9464d212eba7b1aa1808a1812b9924c0be766faa4a54a2f1511fb31a1
get $R/server-release.jar vendor/server-release.jar 426719062d280a3c5cef02a203ea37d708b829873ea8055877932e10a651839d
if [ "${1:-}" = --src ] && [ ! -d vendor/Mindustry ]; then git clone --depth 1 --branch $V https://github.com/Anuken/Mindustry vendor/Mindustry; fi
# the maps that come with the game
[ -d build/maps/serpulo ] || { mkdir -p build/maps; (cd build/maps && unzip -qo ../../vendor/server-release.jar 'maps/*' && mv maps/* . && rmdir maps); echo "got  build/maps"; }
