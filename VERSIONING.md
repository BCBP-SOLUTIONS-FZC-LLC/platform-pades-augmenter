# Versioning and releases

This repository is a **deployed service**: a container image plus a Helm chart, called over HTTP by `platform-sealing`. Versions are published with **Git tags** and described in [CHANGELOG.md](./CHANGELOG.md). A tag builds and validates the release and attaches the SBOMs; Platform decides when and where the image runs, and this repository does not deploy.

## Semantic versioning (SemVer) and the API version (LLD §17.2)

We use [SemVer 2.0.0](https://semver.org/): `MAJOR.MINOR.PATCH` (e.g. `v1.0.0`) for the **image**, and a **path version** (`/v1`) for the **API**. There is no `v0` period: the contract with `platform-sealing` is fixed by the two LLDs before the first release, so the first release is `v1.0.0` and `/v1/extend` is stable from it.

| Bump | When you change | Examples |
|------|------------------|----------|
| **MAJOR** | The contract of a served path version breaks, or a path version is retired | Removing `/v1/extend` after `platform-sealing` has moved to `/v2/extend`; a `/v1` request `platform-sealing` sends today being refused or answered differently |
| **MINOR** | A new backward-compatible capability | A new path version served **alongside** `/v1` (for example `/v2/extend`); a new optional setting; a new bounded `reason`; a new management endpoint; a new metric or span attribute; an EU DSS upgrade that changes the appended objects but stays inside `platform-sealing` §7.5.2 |
| **PATCH** | A backward-compatible fix | Bug fix, performance, a dependency or base-image update that does not change the output or the contract, a stricter check that only refuses what was never valid, a docs-only correction |

A change to the request, the response, the error `code` values or their HTTP statuses is **never** made inside `/v1`: it is a new path version (`/v2/extend`) served alongside `/v1` until `platform-sealing` has moved, and only then is `/v1` removed in a MAJOR release.

### What counts as the public contract

| In scope (SemVer applies) | Out of scope (may change without MAJOR) |
|---------------------------|----------------------------------------|
| `POST /v1/extend`: the request (`application/pdf`, one B-T PDF), the response (`application/pdf`, B-LT) and the error body (`code`, `chain`, `message`) | The wording of `message` (short English text; callers branch on `code`) |
| The `code` values (`revoked`, `evidence_unavailable`, `bad_input`, `unavailable`), their HTTP statuses (422, 503, 400 and 413, 503 and 500) and the `chain` values (`signer`, `tsa`) | Which of the retryable `unavailable` situations returns 503 or 500, as long as both stay 5xx |
| **The output rules** (`platform-sealing` §7.5.2): the signed revision byte-identical, exactly one DSS-only update, the objects EU DSS writes | The second `/ID` element and the order of `/Certs`: they vary per run and are not part of the contract |
| The management endpoints and ports: `GET /healthz`, `/readyz`, `/metrics` on `AUGMENTER_MANAGEMENT_PORT`; the API port serves only `/v1/extend` | Metric names while the `platform_pades_augment_*` entries are `proposed`; log message text; span names beyond those in the LLD |
| Documented settings (`AUGMENTER_*` and the identity variables) when their behaviour is guaranteed in the README | Internal Java packages and classes: there is no library API; `ArchitectureTest` fixes the layering, not a compatibility promise |
| The evidence policy `platform-sealing` §7.5.1 depends on (fresh OCSP for both leaves, the Root CRL for the intermediates, refusal on a revoked certificate) | The Helm chart's value names are versioned with the chart (below), not with the image |
| The security posture in `SECURITY.md` (memory only, no key, no content in telemetry, non-root read-only) | Test code, `loadtest/`, `docker-compose.yaml` and the scripts that exist to run tests |

### Guarantees

- **PATCH:** a drop-in replacement; deploy it for security fixes. It changes neither the contract nor the appended objects.
- **MINOR:** safe to deploy without changing `platform-sealing`; a caller that does not use the new capability sees no difference. A MINOR that changes the appended objects (an EU DSS upgrade) is deployed together with, or after, the `platform-sealing` release that allows them (see below).
- **MAJOR:** never deployed ahead of the caller. The previous path version stays served until `platform-sealing` has moved.

## The output contract and EU DSS (LLD §17.3)

The bytes this service appends are part of the evidence `platform-sealing` accepts, so an EU DSS or PDFBox change is classified by what it does to them, not by the version number of the dependency.

| Change | Is | Release |
|--------|----|---------|
| A dependency or base-image update; the frozen-evidence contract test passes unchanged | PATCH | May ship alone after `FrozenEvidenceTest` and `EuDssValidatorInteropTest` pass |
| EU DSS writes different objects, still inside `platform-sealing` §7.5.2 | MINOR | Both LLDs updated; this service and `platform-sealing` released together. If the allowlist only widens, deploy `platform-sealing` first |
| EU DSS writes something outside §7.5.2 (a new object type, an `/Extensions` entry, a page or form change) | **Not allowed in `/v1`** | Needs a `platform-sealing` LLD change first; if its checker must refuse the old form, a new path version and a coordinated MAJOR |
| A stricter check here that makes `/v1` refuse a request `platform-sealing` sends today (for example a new `bad_input` for a PDF that was extended before) | MAJOR | Never as a PATCH, however correct the check is |
| A looser check here, or a fix to a wrong `revoked` or `evidence_unavailable` verdict | PATCH | Record in the CHANGELOG under `### Security` or `### Fixed`; name what was wrongly accepted or refused |

A request that extended yesterday must extend tomorrow, and a PDF that came back B-LT must still pass `platform-sealing`'s checker: a release that breaks either is a breaking change, whatever the path version says.

## Dependency pinning policy

See [CONTRIBUTING.md](./CONTRIBUTING.md#dependency-policy). In short: dependencies come from the pinned BOMs; an override is a recorded decision in `docs/delta/lld-delta-report.md`; the base image (`gcr.io/distroless/java21-debian13:nonroot`) and the OpenTelemetry agent (by version and SHA-256) are bumped on purpose. The **runtime baseline** is Java 21, Spring Boot 4.2.0 and EU DSS 6.5.1; moving one of them is a Platform-visible decision with a CHANGELOG entry, never a silent bump. A move of the EU DSS minor or major follows [the section above](#the-output-contract-and-eu-dss-lld-173).

**Weekly rebuilds (LLD §17.4).** The image is rebuilt weekly on the latest patched base, and on any critical CVE in the JVM, PDFBox, BouncyCastle or Spring, with the full gate set. A rebuild of unchanged source is not a new version. How a rebuilt image is tagged and published depends on the registry, which Platform has not named: **open**. Until it is named, deploy by the release tag and rebuild from it.

## Supported releases

| Version | Status | Artefact | Supported until |
|---------|--------|----------|-----------------|
| `v1.0.x` | `v1.0.0` prepared 2026-12-12, **awaiting the maintainer's tag** | image `platform-pades-augmenter`, chart `platform-pades-augmenter` | Active |
| `< v1.0.0` | n/a | n/a | No tagged releases |

Only the latest release is supported. After a new **MAJOR** line ships, the previous major receives **security fixes only**, and `/v1` stays served for as long as `platform-sealing` needs it, for a period the platform team sets.

## Consume a release

Platform deploys the image by its release tag, through the chart:

```bash
helm upgrade --install platform-pades-augmenter deploy/helm/platform-pades-augmenter \
  -f values-<env>.yaml --set image.tag=v1.0.0
```

| Pin style | Use when |
|-----------|----------|
| `image.tag=v1.0.0` | Production; exact reproducibility |
| `image.tag=v1.0.3` | Production; latest patch on `1.0` |
| `image.tag=v1.1.0` | Accept a new MINOR after reading its CHANGELOG |
| An image digest | Production, when the registry supports it: the strongest pin |
| `latest` or a branch tag | Never |

The chart is versioned on its own: `version` in `Chart.yaml` changes when a template or a value name changes (a new required value is a chart MINOR that needs a note in the CHANGELOG), and `appVersion` is the image version it was released with. A caller's configuration is separate: `platform-sealing` points `AUGMENTER_URL` at `/v1/extend` and sets `SEALING_MAX_PDF_BYTES` no higher than the chart's `config.maxPdfBytes`.

## Maintainer release process (LLD §17)

The release workflow (`.github/workflows/release.yml`) automates validation and the GitHub Release. Your job is to prepare the commit and push the tag. **A maintainer tags. Tags are never created by automation or by a contributor's tooling, and no image is published from a laptop.**

1. **Merge** all changes for the release to `main`.

2. **Set the version** where it is recorded: `Chart.yaml` `appVersion` (and `version` if the chart changed) and `<version>` in `pom.xml` (the base version, or its `-SNAPSHOT`: `release.yml` runs `.github/scripts/verify-versions.sh` and refuses a tag whose base version differs from the chart's `appVersion` or the pom's). Then update `CHANGELOG.md`: move `[Unreleased]` entries into a new `## [X.Y.Z] - YYYY-MM-DD` section, and fold the entries of `docs/delta/lld-delta-report.md` into the LLD where the LLD owner agrees (or tell them what is left). The release workflow reads this section for the GitHub Release body and fails with a clear error if it is missing.

3. **Run the gates locally** to confirm everything is green before tagging:
   ```bash
   ./mvnw -B -ntp verify                              # tests, JaCoCo gate, Checkstyle, SpotBugs, SBOM
   ./mvnw -B -ntp -Plicense-check -DskipTests verify
   NVD_API_KEY=... ./mvnw -B -ntp -Pdependency-scan -DskipTests verify
   docker build --pull -t platform-pades-augmenter:dev . && ./mvnw -B -ntp -Pe2e -Dcheckstyle.skip -Dspotbugs.skip test
   bash scripts/docs-check.sh && scripts/conformance-metrics.sh && IMAGE=platform-pades-augmenter:dev scripts/conformance-spans.sh
   ```
   Before the **first** production deployment, the EU DSS licence answer from Legal (AUG-OQ-1) is approved (2026-12-11, no further obligations set) and `THIRD-PARTY-NOTICES.md` holds the LGPL-2.1 text. Nothing is outstanding.

4. **Create and push an annotated tag** on `main`; this triggers the release workflow:
   ```bash
   git tag -a v1.0.0 -m "v1.0.0"
   git push origin v1.0.0
   ```

5. **The release workflow** (triggered by the tag) will:
   - Verify that the tag points at HEAD and is reachable from `origin/main`, and that the CHANGELOG has a section for it.
   - Re-run, at the exact tagged commit, the test gate (JaCoCo, metrics conformance, e2e on the built image), the quality gate (Checkstyle, SpotBugs, docs-check, licence, Helm lint, `chart-check.sh` and kubeconform), the dependency scan, and the image gate (Trivy, span conformance).
   - Create a **GitHub Release** with the CHANGELOG section as release notes and the CycloneDX SBOMs attached.
   - Push the image to the registry through `publish-image.yml` (GitHub Container Registry today, AWS ECR later) as `vX.Y.Z` and `X.Y.Z` (never overwritten) and, for a stable release that is the highest version, `latest`, after every gate has passed. Deploying it is Platform's step.

6. **Tell Platform and the caller** what to deploy and what changed: a new setting, a sizing change, a chart value, or a `platform-sealing` release that must deploy first or together (LLD §17.3). A change to the contract is a new path version, never a patch.

### Pre-release tags (optional)

| Tag pattern | Meaning |
|-------------|---------|
| `v1.1.0-rc.1` | Release candidate; may use its base version's CHANGELOG section; deploy to DEV or UAT only unless approved |
| `v1.1.0-beta.1` | Early integration testing against `platform-sealing`'s e2e suite |

A pre-release is published as a GitHub pre-release.

## Compatibility matrix (service ↔ caller ↔ runtime)

| platform-pades-augmenter | platform-sealing | EU DSS | Java | Spring Boot | Chart |
|--------------------------|------------------|--------|------|-------------|-------|
| `v1.0.x` | `v0.1.x`, its LLD rev 1.12 (§1.10, §7.5) | `6.5.1` | `21` | `4.2.0` | `0.1.x` |

The caller must send only PDFs within this service's size limit, and a `platform-sealing` release whose §7.5.2 allowlist matches the objects this release appends. Deploy order follows LLD §17.3: `platform-sealing` first if its allowlist only widens, together if the appended objects change.

## Related files

| File | Purpose |
|------|---------|
| [CHANGELOG.md](./CHANGELOG.md) | User-facing history per version |
| [README.md](./README.md#releases) | Summary and quick links |
| [CONTRIBUTING.md](./CONTRIBUTING.md) | Development guide, dependency policy and PR checklist |
| [SECURITY.md](./SECURITY.md) | Supported versions and the coordinated-release rule |
| [`docs/delta/lld-delta-report.md`](./docs/delta/lld-delta-report.md) | Where the code departs from the LLD |
| [`docs/lld/platform-pades-augmenter-lld.md`](./docs/lld/platform-pades-augmenter-lld.md) | §17 build, release and supply chain |
| [.github/workflows/release.yml](./.github/workflows/release.yml) | Automated release pipeline |
| [`deploy/helm/platform-pades-augmenter/Chart.yaml`](./deploy/helm/platform-pades-augmenter/Chart.yaml) | Chart version and app version |
| [pom.xml](./pom.xml) | Build, pinned BOMs and the Java and DSS versions |
