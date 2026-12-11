#!/usr/bin/env bash
# Builds pkisrv from the sibling platform-sealing repository for the Docker host's architecture, then starts docker-compose.yaml.
#   SEALING   path of platform-sealing (default ../platform-sealing)
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
SEALING="${SEALING:-$here/../platform-sealing}"
[ -d "$SEALING/test/e2e/pkisrv" ] || { echo "platform-sealing not found at $SEALING (set SEALING)" >&2; exit 1; }
arch="$(docker info --format '{{.Architecture}}')"
case "$arch" in aarch64|arm64) goarch=arm64 ;; x86_64|amd64) goarch=amd64 ;; *) echo "unsupported architecture $arch" >&2; exit 1 ;; esac
mkdir -p "$here/.run/pki"
(cd "$SEALING/test" && GOOS=linux GOARCH="$goarch" CGO_ENABLED=0 go build -o "$here/.run/pkisrv" ./e2e/pkisrv)
cd "$here"
docker compose up --build -d --wait --wait-timeout 180
# The image has no shell, so compose cannot health-check it: wait for readiness here, or the first request races the JVM start.
for _ in $(seq 1 90); do
  curl -fs "http://localhost:${MGMT_PORT:-39090}/readyz" >/dev/null 2>&1 && break
  sleep 1
done
curl -fs "http://localhost:${MGMT_PORT:-39090}/readyz" >/dev/null || { echo "augmenter did not become ready" >&2; docker compose logs augmenter | tail -20 >&2; exit 1; }
echo "augmenter: http://localhost:${API_PORT:-38080}/v1/extend   management: http://localhost:${MGMT_PORT:-39090}/readyz   PKI: http://localhost:${PKI_PORT:-38081}"
