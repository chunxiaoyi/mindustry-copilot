#!/bin/sh
# Linux and Mac
cd "$(dirname "$0")" || exit 1
export MINDUSTRY_DATA_DIR="$PWD/data"
[ "$(uname)" = Darwin ] && set -- -XstartOnFirstThread
exec java "$@" -jar Mindustry.jar
