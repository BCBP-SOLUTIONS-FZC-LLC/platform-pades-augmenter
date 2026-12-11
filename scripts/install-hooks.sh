#!/usr/bin/env bash
# Installs .githooks/pre-commit and pre-push into .git/hooks (a copy, like platform-sealing's `make setup`).
# Run it again after the hooks change. Bypass once with `git commit --no-verify` or `git push --no-verify`.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p .git/hooks
cp .githooks/pre-commit .git/hooks/pre-commit
cp .githooks/pre-push .git/hooks/pre-push
chmod +x .git/hooks/pre-commit .git/hooks/pre-push
echo "Installed git hooks (pre-commit: content guard, workflow hygiene, docs-check, Checkstyle and SpotBugs; pre-push: tests, Trivy)"
