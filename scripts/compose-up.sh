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
echo "augmenter: http://localhost:${API_PORT:-38080}/v1/extend   management: http://localhost:${MGMT_PORT:-39090}/readyz   PKI: http://localhost:${PKI_PORT:-38081}"
