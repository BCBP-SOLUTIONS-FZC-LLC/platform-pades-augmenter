#!/usr/bin/env bash
# PostToolUse (Edit|Write): keep files in the state the pre-commit hook and CI expect.
#   ARCHITECTURE.md, docs/architecture/mermaid/*.mmd → scripts/docs-check.sh (diagrams embedded byte for byte)
#   *.sh, .githooks/*                                → bash -n
#   .github/workflows/*.yml                          → actionlint (if installed)
# Failures are reported back to Claude (exit 2) but never undo the edit.
set -uo pipefail
f=$(jq -r '.tool_input.file_path // empty')
[ -n "$f" ] || exit 0
root="${CLAUDE_PROJECT_DIR:-$(pwd)}"

case "$f" in
  */ARCHITECTURE.md | */docs/architecture/mermaid/*.mmd)
    if ! out=$(cd "$root" && bash scripts/docs-check.sh 2>&1); then
      echo "docs-check failed after editing $f (every .mmd must be embedded byte for byte in ARCHITECTURE.md):" >&2
      echo "$out" | tail -10 >&2
      exit 2
    fi
    ;;
  *.sh | */.githooks/*)
    if ! out=$(bash -n "$f" 2>&1); then
      echo "shell syntax error in $f: $out" >&2
      exit 2
    fi
    ;;
  */.github/workflows/*.yml)
    if command -v actionlint >/dev/null && ! out=$(cd "$root" && actionlint "$f" 2>&1); then
      echo "actionlint failed on $f:" >&2
      echo "$out" | tail -15 >&2
      exit 2
    fi
    ;;
esac
exit 0
