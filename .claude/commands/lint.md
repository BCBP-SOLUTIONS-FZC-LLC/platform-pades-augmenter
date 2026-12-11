Run the static analysis and fix all issues.

1. Run `scripts/mvn.sh -B -ntp -DskipTests -Djacoco.skip=true verify` (Checkstyle with `config/checkstyle.xml`, SpotBugs with `config/spotbugs-exclude.xml`; both block). Also run `bash scripts/docs-check.sh` and, if workflow files changed, `actionlint`.
2. For each reported issue, apply the fix directly in the source file; do not just describe it.
3. After fixing, re-run the command to confirm zero violations remain. Grep the log for `ERROR|WARN.*violation|BugInstance|BUILD`.
4. If a rule seems wrong for this codebase, flag it rather than adding a suppression or a SpotBugs exclusion. Never weaken `ArchitectureTest`, the Checkstyle rules or `config/spotbugs-exclude.xml` to make a change pass: those encode the layering and the data-handling rules. If a boundary really has to move, stop and ask.
5. A new OWASP suppression is never a lint fix: it goes in `config/dependency-check-suppressions.xml` with a reason, an owner and an expiry, and only with the user's approval.
