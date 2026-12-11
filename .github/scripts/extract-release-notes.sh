#!/usr/bin/env bash
# Extracts the RELEASE_TAG section from CHANGELOG.md into release-notes.md and
# appends the image and SBOM lines.
set -euo pipefail

: "${RELEASE_TAG:?RELEASE_TAG is required}"

# shellcheck source=changelog-section.sh
source "$(dirname "$0")/changelog-section.sh"

VERSION="${RELEASE_TAG#v}"
if ! SECTION=$(changelog_section_version "$RELEASE_TAG"); then
  echo "::error file=CHANGELOG.md::Missing entry for ${VERSION}"
  exit 1
fi
# Plain redirects, not `| tee file | true`: under pipefail, `true` exits
# without reading, tee can die of SIGPIPE and fail the whole release.
changelog_section_body "$SECTION" > release-notes.md

if [ ! -s release-notes.md ]; then
  echo "::error file=CHANGELOG.md::Section [${SECTION}] for ${VERSION} is empty"
  exit 1
fi
if [ "$SECTION" != "$VERSION" ]; then
  release_notes_prefix="> Release candidate ${RELEASE_TAG} of ${SECTION}."
fi

{
  if [ -n "${release_notes_prefix:-}" ]; then
    echo "${release_notes_prefix}"
    echo ""
  fi
  cat release-notes.md
  echo ""
  echo "---"
  echo "**Image:** \`platform-pades-augmenter\` ${VERSION} (Java 21, distroless, non-root, read-only root). Contract: \`POST /v1/extend\`, stable from v1.0.0 (LLD 17.2)."
  echo "**SBOMs:** CycloneDX, attached to this release (\`sbom-maven-*\`, \`sbom-image-*\`)."
} > release-notes.md.tmp
mv release-notes.md.tmp release-notes.md
cat release-notes.md
