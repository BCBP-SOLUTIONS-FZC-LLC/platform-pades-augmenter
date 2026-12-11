#!/usr/bin/env bash
# Creates the GitHub release for the tag. It carries the CHANGELOG notes from
# extract-release-notes.sh and the CycloneDX SBOMs downloaded into ./sbom.
set -euo pipefail

: "${RELEASE_TAG:?RELEASE_TAG is required}"
: "${GH_TOKEN:?GH_TOKEN is required}"

test -f release-notes.md || {
  echo "::error::release-notes.md missing — run extract-release-notes.sh first"
  exit 1
}

PRERELEASE_FLAG=""
if echo "$RELEASE_TAG" | grep -q -- '-'; then
  PRERELEASE_FLAG="--prerelease"
fi

# Lists, not word-splitting: the flag is empty or one word, the SBOMs are 0 or more files.
args=(--title "$RELEASE_TAG" --notes-file release-notes.md)
[ -n "$PRERELEASE_FLAG" ] && args+=("$PRERELEASE_FLAG")
shopt -s nullglob
for f in sbom/*.json; do args+=("$f"); done

gh release create "$RELEASE_TAG" "${args[@]}"
