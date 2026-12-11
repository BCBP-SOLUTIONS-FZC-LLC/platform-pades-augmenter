#!/usr/bin/env bash
# Every docs/architecture/mermaid/*.mmd must be embedded byte-identically in
# ARCHITECTURE.md as a ```mermaid block, and every ```mermaid block in
# ARCHITECTURE.md must come from one of those files. Same rule as platform-sealing.
set -euo pipefail
cd "$(dirname "$0")/.."
python3 - <<'PY'
import glob, re, sys
doc = open("ARCHITECTURE.md").read()
files = sorted(glob.glob("docs/architecture/mermaid/*.mmd"))
bodies = set()
bad = 0
for f in files:
    body = open(f).read().rstrip("\n")
    bodies.add(body)
    if "```mermaid\n" + body + "\n```" not in doc:
        print(f"FAIL: {f} is not embedded byte-identically in ARCHITECTURE.md"); bad = 1
for m in re.finditer(r"```mermaid\n(.*?)\n```", doc, re.S):
    if m.group(1) not in bodies:
        print("FAIL: a mermaid block in ARCHITECTURE.md has no source file in docs/architecture/mermaid/"); bad = 1
if not bad:
    print(f"docs-check: {len(files)} diagrams in sync")
sys.exit(bad)
PY
