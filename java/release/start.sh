#!/usr/bin/env sh
set -eu
cd "$(dirname "$0")"
if [ -n "${JAVA_HOME:-}" ]; then
    java="$JAVA_HOME/bin/java"
else
    java=java
fi
exec "$java" -jar calcite-java.jar --play --world "${CALCITE_WORLD:-world}" \
    --assets "${CALCITE_ASSETS:-assets}" --host "${CALCITE_HOST:-127.0.0.1}" \
    --port "${CALCITE_PORT:-25565}" --players "${CALCITE_PLAYERS:-20}" "$@"
