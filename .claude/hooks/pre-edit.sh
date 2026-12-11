#!/usr/bin/env bash
# PreToolUse (Edit|Write): refuse edits to files that must not be edited by hand.
set -uo pipefail
f=$(jq -r '.tool_input.file_path // empty')
case "$f" in
  */target/* | */.run/*)
    echo "$f is build or local-stack output: rebuild (scripts/mvn.sh, scripts/compose-up.sh) instead of editing it." >&2
    exit 2
    ;;
  */docs/lld/*)
    echo "docs/lld/ is the LLD owner's and is untracked on purpose: record the gap in docs/delta/lld-delta-report.md instead." >&2
    exit 2
    ;;
  */src/test/resources/testdata/*.pdf | */src/test/resources/testdata/*.pem | */src/test/resources/testdata/eudss-augmented-objects.txt)
    echo "$f is frozen evidence (observed EU DSS output): do not hand-edit or refresh it to make a test pass. A diff here is a contract change (LLD 17.3): tell the user." >&2
    exit 2
    ;;
esac
exit 0
