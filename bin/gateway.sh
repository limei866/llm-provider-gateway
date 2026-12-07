#!/bin/sh
APP_HOME=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
JAVA=java
if [ -n "$JAVA_HOME" ]; then JAVA="$JAVA_HOME/bin/java"; fi
exec "$JAVA" -Dfile.encoding=UTF-8 "-Dapp.home=$APP_HOME" -cp "$APP_HOME/lib/*" io.llmgw.cli.Main "$@"
