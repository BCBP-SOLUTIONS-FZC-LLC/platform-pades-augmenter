#!/usr/bin/env bash
# LLD 12.6 check 1: run platform-gincommon's metricslint on the /metrics scrape written by AugmenterContextTest
# (target/conformance/scrape.txt, produced by ./mvnw verify), against the pinned registry.
#
#   METRICSLINT   command that runs metricslint (default: go run the module at $GINCOMMON_REF)
#   GINCOMMON_DIR use a local platform-gincommon checkout instead (go run ./cmd/metricslint inside it)
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
scrape="$here/target/conformance/scrape.txt"
registry="$here/src/test/resources/observability/registry.json"
[ -s "$scrape" ] || { echo "no scrape at $scrape: run ./mvnw verify first" >&2; exit 2; }
args=(check -strict -allow-proposed-owner platform-gincommon,platform-events,platform-pades-augmenter -registry "$registry" "$scrape")
if [ -n "${GINCOMMON_DIR:-}" ]; then
  (cd "$GINCOMMON_DIR" && go run ./cmd/metricslint "${args[@]}")
else
  : "${GINCOMMON_REF:?set GINCOMMON_REF (a tag or commit of platform-gincommon) or GINCOMMON_DIR}"
  # `go run pkg@version` refuses a module whose go.mod has exclude directives (platform-gincommon has some),
  # so check the pinned ref out and run it as the main module. Git credentials come from the caller
  # (CI sets url.insteadOf with GO_PRIVATE_TOKEN).
  work="$(mktemp -d)"
  trap 'rm -rf "$work"' EXIT
  git clone --quiet "https://github.com/BCBP-SOLUTIONS-FZC-LLC/platform-gincommon.git" "$work/gincommon"
  git -C "$work/gincommon" checkout --quiet "$GINCOMMON_REF"
  (cd "$work/gincommon" && go run ./cmd/metricslint "${args[@]}")
fi
