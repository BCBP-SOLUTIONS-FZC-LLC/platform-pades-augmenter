#!/usr/bin/env bash
# Makes a PAdES-B-T PDF signed under the PKI of the running docker-compose.yaml stack (scripts/compose-up.sh) and extends it
# through the augmenter of that stack: .run/out/bt.pdf (the input of POST /v1/extend) and .run/out/lt.pdf (its B-LT answer,
# which platform-sealing's SealPDF has accepted). A B-T PDF is only valid under the PKI that signed it and pkisrv makes a new
# PKI on every start, so run this after each compose-up.
#   SEALING   path of platform-sealing (default ../platform-sealing)
#   IN        a PDF to seal instead of the one-page test PDF
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
SEALING="${SEALING:-$here/../platform-sealing}"
[ -d "$SEALING/test/e2e/mkbt" ] || { echo "platform-sealing not found at $SEALING (set SEALING)" >&2; exit 1; }
args=(-pki-dir "$here/.run/pki" -pki-url "http://localhost:${PKI_PORT:-38081}" -augmenter "http://localhost:${API_PORT:-38080}" -out "$here/.run/out")
[ -z "${IN:-}" ] || args+=(-in "$IN")
cd "$SEALING/test" && go run ./e2e/mkbt "${args[@]}"
