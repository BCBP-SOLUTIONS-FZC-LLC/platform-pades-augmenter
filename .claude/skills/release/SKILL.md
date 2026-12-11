---
name: release
description: Prepare a platform-pades-augmenter release: pick the version from [Unreleased], move the CHANGELOG entries into a [X.Y.Z] section, settle the version in pom.xml and the chart, run the gates, and hand the tag to a maintainer. Use when asked to release / prepare vX.Y.Z. Claude never pushes, tags or publishes an image unless the user explicitly asks.
disable-model-invocation: true
argument-hint: [vX.Y.Z | vX.Y.Z-rc.N] (optional; v1.0.0 is the first release)
---

# Release

Requested version: `$ARGUMENTS` (if empty, work it out in step 1). The service starts at `v1.0.0`; `/v1/extend` is stable from it. **The contract with `platform-sealing` is versioned by path**: if anything in this release changes the request, the response, the error `code` values or statuses, or what the output contains beyond what EU DSS writes at the pinned release, stop: that is a new path version, not a release (see `VERSIONING.md`).

**Standing rules:** do not push, open a pull request, create a tag or publish an image unless the user asks, in those words, for that step. A maintainer tags; tags are never created by automation. `release.yml` pushes **no image** (the registry is Platform's). Use explicit `git add <paths>`, never `git add -A`; `docs/lld/`, `.run/` and `target/` are never staged.

## 1. Pre-flight

```bash
git fetch origin --tags && git switch main && git pull --ff-only
git log --oneline "$(git describe --tags --abbrev=0 2>/dev/null || git rev-list --max-parents=0 HEAD)"..HEAD
sed -n '/## \[Unreleased\]/,/^## \[/p' CHANGELOG.md
gh run list --branch main --workflow CI --limit 1   # main must be green
gh pr list --state open                              # anything that should go in first?
```

- `[Unreleased]` must not be empty and every merged change since the last tag should have a bullet. If one is missing, add it in the release commit.
- Version: **PATCH** = `### Fixed` / `### Security` only, the output and contract unchanged. **MINOR** = anything additive (a new path version alongside `/v1`, a new setting, a new reason) or an EU DSS upgrade that changes the appended objects but stays inside `platform-sealing` §7.5.2 (released together with `platform-sealing`). **MAJOR** = retiring a path version or any change that makes `/v1` refuse what the caller sends today: stop and discuss.
- If the dependency scan or Trivy is red, do `/dependency-bump` first; the release workflow runs the same gates.
- **EU DSS licence (AUG-OQ-1): closed.** Legal approved it with no further obligations (2026-12-11), recorded in `THIRD-PARTY-NOTICES.md`. Nothing to check unless the use changes (a patched DSS, distribution outside the organisation).

## 2. Release commit

Branch `chore/release-vX.Y.Z` from `main`. In `CHANGELOG.md`:

- Rename `## [Unreleased]` to `## [X.Y.Z] - <today, YYYY-MM-DD>` and add a new empty `## [Unreleased]` above it. For the first release, replace the "nothing is tagged yet" note with a short versioning note.
- Keep `### Not yet` under the new `[Unreleased]` if those items still stand.
- Update the link references at the bottom: add `[X.Y.Z]: https://github.com/BCBP-SOLUTIONS-FZC-LLC/platform-pades-augmenter/releases/tag/vX.Y.Z` and point `[Unreleased]` at `compare/vX.Y.Z...HEAD`.

Settle the version where it is recorded and say which you changed: `deploy/helm/platform-pades-augmenter/Chart.yaml` (`appVersion`, and `version` if the chart changed) and `<version>` in `pom.xml` (`X.Y.Z` or `X.Y.Z-SNAPSHOT`). Check with `RELEASE_TAG=vX.Y.Z bash .github/scripts/verify-versions.sh`, which the release workflow also runs. Also: fold the entries of `docs/delta/lld-delta-report.md` into the LLD **only if the LLD owner agrees** (the LLD is untracked and theirs; otherwise tell the user what is left); update `VERSIONING.md` (supported releases, compatibility matrix) and the *Current Status* section of `.claude/CLAUDE.md`; update the README status line.

Check locally:

```bash
RELEASE_TAG=vX.Y.Z bash .github/scripts/verify-changelog-entry.sh   # must pass (an -rc.N may use its base section)
scripts/mvn.sh -B -ntp clean verify
scripts/mvn.sh -B -ntp -Plicense-check -DskipTests verify
NVD_API_KEY=... scripts/mvn.sh -B -ntp -Pdependency-scan -DskipTests verify   # needs the key; ask the user if it is not set
docker build --pull -t platform-pades-augmenter:dev . && <the -Pe2e run from .claude/CLAUDE.md>
bash scripts/docs-check.sh && scripts/conformance-metrics.sh && IMAGE=platform-pades-augmenter:dev scripts/conformance-spans.sh
```

Grep the gate logs for `ERROR|FAIL|violation|BUILD`. Commit `chore(release): vX.Y.Z` with a body like `Moves <entries> from [Unreleased] into [X.Y.Z] - <date>.` and the session's attribution line. Open a pull request **only when the user asks**.

## 3. Tag (after the release commit is merged to `main`, only when the user asks)

```bash
git switch main && git pull --ff-only
git log --oneline -5                  # find the merged chore(release) commit
git tag -a vX.Y.Z -m "vX.Y.Z" <release-sha> && git push origin vX.Y.Z
```

Tag the merged `chore(release)` commit by its SHA. If code changed after it, stop and ask: that code is not in the CHANGELOG section. `verify-release-tag.sh` refuses a tag that is not on HEAD of the checkout or not reachable from `origin/main`. Never tag a branch. If `release.yml` is started manually, it must be from `main` or from the tag.

Watch it: `gh run list --workflow release.yml --limit 1`, then `gh run watch <id> --exit-status`. The workflow runs verify → the test, quality, dependency and image gates → GitHub Release with the SBOMs.

## 4. Afterwards

- `gh release view vX.Y.Z`; the SBOMs are attached.
- Tell the user what Platform must do: check that the image is in the registry (`publish-image.yml` pushes it after the gates; GHCR today, ECR later), deploy with `image.tag=vX.Y.Z`, any new setting or chart value, and a `platform-sealing` release that must deploy first or together (LLD §17.3). A new path version needs the caller moved before `/v1` is retired.
