#!/usr/bin/env bash
# Starts the standalone prjxp hub (JAR + bundled Angular UI).
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$HERE"

: "${JAVA_OPTS:=-XX:+UseG1GC -XX:MaxRAMPercentage=75.0 --add-modules jdk.incubator.vector}"
: "${SERVER_PORT:=7007}"
export PRJXP_HUB_ENABLED=true

echo "prjxp hub: http://localhost:${SERVER_PORT}/prjxp/"
exec java ${JAVA_OPTS} -jar "${HERE}/prjxp-hub.jar" \
  --prjxp.ui.dist-dir="${HERE}/frontend/browser" \
  --server.port="${SERVER_PORT}" \
  "$@"
