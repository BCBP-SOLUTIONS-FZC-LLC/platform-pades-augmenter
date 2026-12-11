#!/usr/bin/env bash
# Release gate: the version recorded in the repository must be the version being released.
#   RELEASE_TAG=v1.2.3 or v1.2.3-rc.1 → base version 1.2.3
#   - the Helm chart's appVersion must equal the base version (the chart deploys what the tag releases);
#   - the pom's <version> must be the base version or its -SNAPSHOT (the release commit may set either).
# Run from the repository root, in the verify job, and locally: RELEASE_TAG=v1.0.0 bash .github/scripts/verify-versions.sh
set -euo pipefail
: "${RELEASE_TAG:?RELEASE_TAG is required}"
cd "$(dirname "$0")/../.."

base=${RELEASE_TAG#v}
base=${base%%-*}
if ! [[ $base =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
  echo "::error title=Version::RELEASE_TAG '${RELEASE_TAG}' is not vMAJOR.MINOR.PATCH[-prerelease]"
  exit 1
fi

app=$(sed -n 's/^appVersion:[[:space:]]*"\{0,1\}\([^"[:space:]]*\)"\{0,1\}.*/\1/p' deploy/helm/platform-pades-augmenter/Chart.yaml | head -1)
pom=$(python3 -c '
import sys, xml.etree.ElementTree as ET
ns = {"m": "http://maven.apache.org/POM/4.0.0"}
print(ET.parse("pom.xml").getroot().find("m:version", ns).text.strip())')

fail=0
if [ "$app" != "$base" ]; then
  echo "::error title=Chart appVersion::deploy/helm/platform-pades-augmenter/Chart.yaml appVersion is '${app}', the release is ${base}"
  fail=1
fi
if [ "$pom" != "$base" ] && [ "$pom" != "${base}-SNAPSHOT" ]; then
  echo "::error title=pom version::pom.xml <version> is '${pom}', the release is ${base} (expected ${base} or ${base}-SNAPSHOT)"
  fail=1
fi
[ "$fail" = 0 ] || exit 1
echo "  ✔  versions agree: tag ${RELEASE_TAG}, chart appVersion ${app}, pom ${pom}"
