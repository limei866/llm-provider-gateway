#!/usr/bin/env sh
set -eu

APP_HOME=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
exec java -Dfile.encoding=UTF-8 "-Dapp.home=$APP_HOME" \
    -jar "$APP_HOME/lib/gateway-cli-0.1.0-all.jar" "$@"
