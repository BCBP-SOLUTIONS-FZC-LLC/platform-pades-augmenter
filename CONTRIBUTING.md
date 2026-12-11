# Contributing

This is an internal Platform service that extends PAdES-B-T PDFs to PAdES-B-LT. This guide covers how to set up a development environment, where code belongs, how to change the service, how to write tests, and how a release is cut. The service handles **tender documents**: read [Data handling](#data-handling-the-rules-that-never-bend) before you write any code that touches a request.

## Prerequisites

- Java 21 (Temurin) and the Maven Wrapper (`./mvnw`; Maven itself is not needed). With no local JDK, run Maven in Docker (see below).
- Docker, for the image, the end-to-end tests and the local stack. Linux for `NoTempFilesTest` (it skips on other systems; CI runs it).
- Go and a checkout of `platform-sealing` next to this repository, only for the local stack's PKI and `scripts/make-bt.sh`.
- Python 3, for `scripts/docs-check.sh` (and PyYAML plus `helm` or Docker for `scripts/chart-check.sh`).
- Read access to the private `platform-gincommon` module (`GOPRIVATE=github.com/BCBP-SOLUTIONS-FZC-LLC/*`), only for `scripts/conformance-metrics.sh` (`metricslint`).
- Checkstyle, SpotBugs, JaCoCo and the OWASP plugin are Maven plugins pinned in `pom.xml`; no separate install is needed.

## Development setup

```bash
git clone https://github.com/BCBP-SOLUTIONS-FZC-LLC/platform-pades-augmenter
cd platform-pades-augmenter
scripts/install-hooks.sh       # install the git hooks (see below)
./mvnw verify                  # build, tests, JaCoCo gate, Checkstyle, SpotBugs, SBOM: the fast loop is -Dtest=...
docker build -t platform-pades-augmenter:dev .
./mvnw -Pe2e test              # end to end on the built image
```

Without a local JDK, `scripts/mvn.sh -B -ntp verify` runs the same command in the `eclipse-temurin:21-jdk` container. To run Docker by hand (the e2e tests need extra mounts):

```bash
docker run --rm -v "$PWD":/w -v "$HOME/.m2":/root/.m2 -w /w eclipse-temurin:21-jdk ./mvnw -B -ntp verify
```

The e2e tests need the Docker socket as well: add `--group-add 0 -v /var/run/docker.sock:/var/run/docker.sock -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal -e DOCKER_HOST=unix:///var/run/docker.sock` and `-Pe2e`. Use `clean` after a dependency change.

`scripts/install-hooks.sh` installs the git hooks from `.githooks/` into `.git/hooks` (run it once, and again after the hooks change):

- **pre-commit** (fast): refuses staged documents, keystores, dumps, `target/`, `.run/` and private keys outside test code; checks workflow files (HTML-entity guard, `actionlint` if installed) and shell syntax; runs `scripts/docs-check.sh`; and, only when Java, `pom.xml` or the analysis config is staged, runs Checkstyle and SpotBugs (about two minutes through Docker, less with a local JDK).
- **pre-push**: the unit, integration, contract, fuzz, data-handling and architecture tests, and `trivy fs` on the dependency manifests (CRITICAL and HIGH, fixed only; needs the `trivy` binary). The JaCoCo gate, the e2e suite, the licence check, OWASP and the image scan stay in CI.

Both go through `scripts/mvn.sh`, which uses a local JDK 21 or, when there is none, the same command in the `eclipse-temurin:21-jdk` container (`MVN_DOCKER_M2` sets the Maven repository it mounts). Skip a hook once with `--no-verify`; `SKIP_PREPUSH=1 git push` skips the push checks and `SKIP_TRIVY=1 git push` only the Trivy scan. Never leave a hook skipped in a pull request: CI runs the same gates.

## Project layout

```
src/main/java/ae/bcbpsolutions/platform/augmenter/
  api/             ← ExtendController, ErrorBody, management endpoints (HTTP edge: no PDF logic)
  extend/          ← ExtendService, ShapeChecker, SelfCheck, ExtendException (the flow and the decisions)
  dss/             ← EU DSS wiring: DssServiceFactory, DssExtender, EvidenceRecorder, RecordingSources
  pki/             ← AllowlistDataLoader, CrlCache, PkiHttp (the ONLY code that opens connections)
  limits/          ← ConcurrencyGate, BodyReader, ReadinessGate
  config/          ← Settings, SettingsLoader (fail fast), AugmenterConfiguration (composition root)
  observability/   ← metrics, spans, buckets, log identity fields
src/test/java/...  ← unit, integration, contract, dataprobe, e2e, architecture
src/test/resources/← testdata/ (B-T fixtures, observed EU DSS output), observability/ (pinned registry, log fields)
deploy/helm/       ← the chart (Deployment, Service, ServiceAccount, PDB, HPA, NetworkPolicy, ServiceMonitor, PrometheusRule, Istio) and `monitoring/` (alerts, SLO rules, adapter rule, dashboard)
config/            ← checkstyle.xml, spotbugs-exclude.xml, dependency-check-suppressions.xml
scripts/           ← conformance-metrics.sh, conformance-spans.sh, docs-check.sh, chart-check.sh, mvn.sh, install-hooks.sh, compose-up.sh, make-bt.sh
.githooks/         ← pre-commit and pre-push (installed by scripts/install-hooks.sh)
loadtest/          ← the Phase 5 load harness
docs/              ← lld/ (design), delta/ (where code departs), architecture/mermaid/, observability/, loadtest/, legal/, spikes/, manual/, handover/ (open items with owners)
```

**Dependency rule:** `api → extend → dss`, with `limits` used by `api`, `extend`, `pki` and `config`, `pki` the only network code and `observability` fed by all of them. `ArchitectureTest` is the source of truth for who may import whom, and `ARCHITECTURE.md` has the graph. A new import between packages fails the build: change the test, `ARCHITECTURE.md` and `docs/architecture/mermaid/package-dependencies.mmd` together, and argue it in review.

## Data handling: the rules that never bend

The B-T PDFs this service receives are customer tender documents (LLD §11). A change that breaks one of these is a security issue, not a style point:

- **Memory only.** No disk, no temp file, no document cache. `ArchitectureTest` forbids `createTemp*`; `NoTempFilesTest` watches the filesystem while an extension runs.
- **No content in telemetry.** No request or response body, document byte, certificate subject or exception message in a log line, span, metric, error body or label. Log `code`, `reason`, sizes and the request id. `NoContentLoggingTest` and `LogConformanceTest` fail on a leak.
- **No dumps.** Do not touch the heap and core dump flags in the `Dockerfile` (`NoDumpsTest` parses them).
- **Never touch the signed revision.** The output is the input bytes plus exactly one appended update. Do not add, remove or change any object beyond what EU DSS writes at the pinned release.
- **No key, no signing, no timestamping.** The service must not gain a key, a TSA call or an endpoint beyond `POST /v1/extend` and the management endpoints. That is a scope change for the LLD owner, not a feature.
- **Fixtures are synthetic.** Never commit a real document, certificate from the production PKI, key, signature or token. Fixtures come from `platform-sealing`'s `sealtest` or the test PKI.

## Changing the service

### A change to the extension flow, the DSS configuration or the evidence policy

1. Find the LLD section that specifies it (§5 to §8). If there is none, stop and raise it (see the next section).
2. Put the decision in `extend/` (or `dss/` for what EU DSS is told to do) and the network access, if any, in `pki/`. The controller stays thin.
3. Every failure path maps to one of the four `code` values (`bad_input`, `revoked`, `evidence_unavailable`, `unavailable`) and one bounded `reason`. A new `code`, a new HTTP status or a new `reason` is a contract or metric-label change: it needs an LLD change first, and a change to `code` or status is a new path version (`/v2/extend`).
4. Add tests in the same commit, including the failure paths and "fail closed" (AUG-P3): a refusal returns no PDF.
5. Update `ARCHITECTURE.md` (and the `.mmd` source if a flow changed), `README.md` if the API or settings changed, and `CHANGELOG.md`.

### A new setting

1. Name it `AUGMENTER_*` (identity variables are the exception: they follow `platform-gincommon`). Add it to `SettingsLoader` with a default only where the LLD gives one; a bad or missing value must fail startup and name the setting, never its value.
2. Add it to the README table, the Helm chart (`values.yaml`, the template, `ci-values.yaml`) and `SettingsLoaderTest`.
3. A setting that widens the egress or raises a limit is a security-relevant change: say so in the pull request.

### A new metric, span or log field

1. Metrics are `platform_pades_augment_*` (or a shared registry name). Add the entry to `src/test/resources/observability/registry.json` (status `proposed`, owner `platform-pades-augmenter`) and record through `observability/`. No tenant, tender, document or certificate identifier as a label or attribute. Ratification is observability governance's decision, not this repository's.
2. `scripts/conformance-metrics.sh`, `MetricsContractTest`, `LogConformanceTest` and `scripts/conformance-spans.sh` must pass. `docs/observability/metric-registry.md` is a copy of the registry inventory: refresh it when the pinned registry changes.
3. A new `reason` value is a metric label: add it to LLD §12.2 and to `ARCHITECTURE.md`.

### A new dependency

Do not add one. Use only the dependencies of LLD §3.1 and the ones recorded in the delta report (D3, D12); another dependency is stop-and-ask. EU DSS stays unmodified, as separate JARs. A test-scope dependency still needs approval (ArchUnit and `dss-policy-jaxb` were approved this way). After any change, `./mvnw -Plicense-check -DskipTests verify` must pass, and a CVE finding is fixed by an upgrade, not a suppression.

### An EU DSS upgrade (contract-sensitive, LLD §17.3)

1. Upgrade on a branch and run `FrozenEvidenceTest` and `EuDssValidatorInteropTest`.
2. If the appended objects change, diff them, confirm they are still inside `platform-sealing` §7.5.2, and update both LLDs.
3. Release this service, and `platform-sealing` if its allowlist changed, together. Deploy `platform-sealing` first if the allowlist only widens.
4. A security-only upgrade that does not change the output may ship alone after the contract test passes.

### A change to the output or the error contract

The caller is `platform-sealing`, whose LLD wins on any disagreement (the bump rules are in [VERSIONING.md](./VERSIONING.md)). A change to the request, the response, the error codes or their statuses is a **new path version**, served alongside `/v1` until the caller has moved. The behaviour `platform-sealing` depends on (one DSS-only update, the signed revision byte-identical, `revoked` with a `chain`) never changes in `/v1`.

## The LLDs win until code lands; then code and tests win

`docs/lld/platform-pades-augmenter-lld.md` is the source of truth for this service, and `platform-sealing`'s LLD (§1.10, §7.5) for the contract between them. If either is wrong, ambiguous or contradictory, stop and raise it: do not pick an interpretation silently. Once code and tests exist for a point, they win, and the gap goes into `docs/delta/lld-delta-report.md` (numbered D1, D2, …) so the LLD owner can fold it in.

## Dependency policy

EU DSS, PDFBox and BouncyCastle parse and verify untrusted input inside this process, so:

1. Dependencies come from the pinned BOMs (`spring-boot-dependencies`, `dss-bom`); an override is a recorded decision (the delta report), not a convenience.
2. Every bump is a pull request that passes the dependency scan, the licence check, `FrozenEvidenceTest`, `ShapeAndSelfCheckFuzzTest` and the e2e suite, with a note on what changed in the parsers.
3. A new OWASP suppression goes in `config/dependency-check-suppressions.xml` with a reason, an owner and an expiry date, and is reviewed like code.
4. Both base images (`eclipse-temurin:21-jdk`, `gcr.io/distroless/java21-debian13:nonroot`) are pinned by digest and the OpenTelemetry agent by version and SHA-256 in the `Dockerfile`; bump them on purpose (`/dependency-bump`) and rebuild.

Dependabot version updates are not enabled; a bump is made on purpose.

## Testing requirements

| Layer | Location | Notes |
|-------|----------|-------|
| Unit and component | `src/test/java/.../{api,extend,dss,pki,limits,config,observability}` | No Docker. The shape checker, self-check, recorder, service, controller, settings, gate, loader and cache |
| Integration | `.../extend/TlsIntegrationTest`, `testsupport/` | The real DSS stack against a TLS-served test PKI (`PkiServer`, `TestPki`, `BtFactory`) |
| Contract | `.../contract/` | `FrozenEvidenceTest` against observed EU DSS output; `EuDssValidatorInteropTest` |
| Fuzz | `.../contract/ShapeAndSelfCheckFuzzTest` | Seeded mutation of the shape check and self-check |
| Data handling | `.../dataprobe/` | `NoTempFilesTest`, `NoDumpsTest` in child JVMs |
| Architecture | `.../architecture/ArchitectureTest` | The package graph, network only in `pki/`, no temp files, no console output |
| End to end | `.../e2e/ImageE2ETest` | The built image, non-root, read-only root, `@Tag("e2e")`, profile `e2e` |

Tests live in `src/test`; fixtures are synthetic. Every invariant in `ARCHITECTURE.md` names the test that pins it: keep that table current. The contract and data-handling tests are **canonical**: do not weaken or delete one to make a change pass, and do not "refresh" `FrozenEvidenceTest` without reading the diff of the appended objects.

`./mvnw verify` runs the unit, integration, contract, fuzz, data-handling and architecture tests and fails below **90 %** JaCoCo coverage on `extend`, `dss`, `pki` and `api`. Do not lower the threshold. The e2e tests are excluded from the default build (`excludedGroups=e2e`) and run in the `e2e` profile.

## Static analysis and conformance

```bash
./mvnw verify                          # Checkstyle and SpotBugs are bound to verify and block
./mvnw -Plicense-check -DskipTests verify
bash scripts/docs-check.sh             # diagrams embedded byte for byte in ARCHITECTURE.md
scripts/conformance-metrics.sh         # metricslint on the scrape written by ./mvnw verify
IMAGE=platform-pades-augmenter:dev scripts/conformance-spans.sh
```

- `config/checkstyle.xml` and `config/spotbugs-exclude.xml` are the rules. A new SpotBugs exclusion needs a reason in the file and a reviewer.
- `ArchitectureTest` forbids a second logging framework (`java.util.logging`, commons-logging), console output and HTTP clients outside `pki/`.
- `./mvnw -Pdependency-scan verify` is the OWASP scan: it blocks at CVSS 7 and needs the `NVD_API_KEY` environment variable.

## Pull request checklist

The PR template carries the full list. In short:

- [ ] `./mvnw verify` passes locally (tests, coverage, Checkstyle, SpotBugs), and `./mvnw -Plicense-check -DskipTests verify` if the dependencies changed
- [ ] `./mvnw -Pe2e test` was run if the change touches the image, the Dockerfile, hardening or the management endpoints
- [ ] `scripts/conformance-metrics.sh` and `scripts/conformance-spans.sh` were run if a metric, span or log field changed
- [ ] A real extension was run (`scripts/compose-up.sh`, then `scripts/make-bt.sh`) if the DSS configuration or the output changed
- [ ] New behaviour is covered by tests, failure paths included, in the same commit
- [ ] The signed revision is untouched; no new code path writes a file, logs a body or adds an endpoint
- [ ] No document, key, certificate from the production PKI, signature or token in a log, an error or a fixture
- [ ] No dependency outside LLD §3.1 and the delta report; no new suppression without reason, owner and expiry
- [ ] `CHANGELOG.md` `[Unreleased]` updated (CI requires it for `src/main`, `pom.xml`, the `Dockerfile` and `deploy/`)
- [ ] `docs/delta/lld-delta-report.md` has a new entry if the code departs from the LLD; `ARCHITECTURE.md`, the `.mmd` sources and `ArchitectureTest` updated together if layering or a flow changed
- [ ] README and the Helm chart updated if an endpoint, a setting or a default changed

Do not push or open a pull request without being asked, and never tag a release from a contributor's tooling or publish an image from a laptop.

## Commit conventions: cite LLD section numbers

One concern per commit, tests in the same commit, and the LLD section in the subject or body. Use a short imperative subject (about 72 characters) and name the area:

```
Phase 2: DSS wiring, evidence recorder, extend service (LLD 5, 6, 7, 8)
Tracing: augmenter.extend, augmenter.ocsp and augmenter.crl spans through the OpenTelemetry API (LLD 12.5)
CI: dependency-check with the NVD key, cache, nightly run and a suppression policy (LLD 17.1)
docs: ARCHITECTURE.md in the shape of platform-sealing's, five embedded diagrams and a docs-check gate
```

End a commit message made with Claude's help with the `Co-Authored-By` line the tooling provides. Never log or commit document content, keys or tokens; fixtures are synthetic.

## Cutting a release

See **[VERSIONING.md § Maintainer release process](./VERSIONING.md#maintainer-release-process-lld-17)** for the full rules, what counts as a MAJOR, MINOR or PATCH change, and how an EU DSS upgrade is classified. A maintainer tags; tags are never created by automation or by a contributor's tooling. `release.yml` builds and attaches SBOMs but **does not push an image**: the registry is Platform's decision. Short version:

1. All gates pass on the commit: `./mvnw verify`, the e2e job, `-Plicense-check`, `-Pdependency-scan`, the conformance checks and the image scan. The EU DSS licence answer (AUG-OQ-1) is on file before the first production deployment.
2. Move the `[Unreleased]` items to a new `## [X.Y.Z] - YYYY-MM-DD` section in `CHANGELOG.md` and commit it. Fold the delta report's entries into the LLD where the LLD owner agrees.
3. A maintainer creates and pushes an annotated tag on `main`: `git tag -a vX.Y.Z -m "vX.Y.Z" && git push origin vX.Y.Z`. A pre-release such as `vX.Y.Z-rc.1` may use its base version's CHANGELOG section.
4. `release.yml` verifies that the tag points at HEAD and is reachable from `origin/main` and that the CHANGELOG has a section, that the chart's `appVersion` and the pom match the tag (`verify-versions.sh`), runs the CI gates at the tag, and creates the GitHub Release with the CHANGELOG notes and the SBOMs.
5. Tell Platform what to deploy and what changed: a new setting, a sizing change, or a `platform-sealing` change that must deploy first or together (LLD §17.3). A change to the contract is a new path version, never a patch.
