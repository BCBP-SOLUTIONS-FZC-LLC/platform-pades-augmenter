# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What This Repo Is

`platform-pades-augmenter` is a **stateless Java 21 service** (Spring Boot 4.2.0, EU DSS 6.5.1, `v1.0.0` prepared, awaiting the maintainer's tag). It takes a PDF that `platform-sealing` has already signed and timestamped at **PAdES-B-T** and returns it extended to **PAdES-B-LT**: one incremental update with a Document Security Store (certificates, OCSP responses, CRLs). It then checks its own output. One business endpoint, `POST /v1/extend`; health, readiness and metrics on a separate management port.

It is a **deployed service** (distroless image, Helm chart, Istio), called by `platform-sealing` inside the Tender Service. It holds **no key**, signs nothing, timestamps nothing and stores nothing. The input PDFs are **tender documents** (customer content).

The design is [`docs/lld/platform-pades-augmenter-lld.md`](../docs/lld/platform-pades-augmenter-lld.md) (rev 0.8, partly applied) and the build rules are [`docs/lld/platform-pades-augmenter-implementation-prompt.md`](../docs/lld/platform-pades-augmenter-implementation-prompt.md). The contract owner is `../platform-sealing` (its LLD §1.10 and §7.5 win on any disagreement). Where the code differs from the LLD, `docs/delta/lld-delta-report.md` (D1 to D27) says how. See [`ARCHITECTURE.md`](../ARCHITECTURE.md) for diagrams and invariant tables.

## Standing Rules

- **The LLDs win over your judgment.** If either is wrong, ambiguous or contradictory, stop and raise it. **Once code and tests exist for a point, they win**, and the gap goes into `docs/delta/lld-delta-report.md` (numbered entries). The `docs/lld/` directory is **untracked on purpose**: never stage it, never edit it (the LLD owner does).
- **Stay in scope:** no signing, no keys, no TSA call, no B-LTA, no re-extension, no endpoint beyond `POST /v1/extend` and the management endpoints.
- **Never touch the signed revision.** The output is the input bytes plus exactly one appended update. Do not add, remove or change any object beyond what EU DSS writes at the pinned release.
- **Tender documents are memory-only.** No disk, no temp file (`createTemp*` is forbidden by `ArchitectureTest`), no document cache. **No body, document byte, certificate subject or exception message** in a log, trace, metric, error body or label. Heap and core dumps stay disabled. Fixtures are synthetic.
- **EU DSS is used unmodified, as separate JARs.** Dependencies are limited to LLD §3.1 and the delta report (D3, D12); another dependency, even test scope, means stop and ask.
- **Only `pki/` opens outbound connections**, and only to `AUGMENTER_PKI_URL_PREFIXES`, over TLS pinned to `AUGMENTER_PKI_CA_FILE`. Enforced by `ArchitectureTest`.
- **Fail closed, fail fast.** Either a complete B-LT or an error, never a partial output. Misconfiguration stops startup and names the setting, never its value.
- **The contract with `platform-sealing` is versioned by path.** A change to the request, response, error `code` values or statuses is a new path version, never a change inside `/v1`.
- **Small, one-concern commits with their tests in the same commit.** Cite the LLD section. End commit messages with the attribution line the session provides (`Co-Authored-By: ...`).
- **Do not push, open pull requests, tag a release, publish an image or deploy** unless the user asks, in those words, for that step. Tags are created by a maintainer, never by automation or by Claude.
- **Never `git add -A` or `git add .`:** add explicit paths. `docs/lld/` (untracked on purpose) and `.run/`, `target/` must never be staged.
- **Stop only processes you started.** The user has other containers on ports 8080, 18080 and 18081; the local stack uses 38080, 39090 and 38081.
- **Keep the user's email private** and use they/them for people.

## Common Commands

There is **no local Maven**. `scripts/mvn.sh` runs `./mvnw` on a local JDK 21 or, when there is none, in the `eclipse-temurin:21-jdk` container (this machine has none).

```bash
scripts/install-hooks.sh                 # install .githooks/pre-commit and pre-push (see below)
scripts/mvn.sh -B -ntp verify            # build, tests, JaCoCo gate (>= 90 % on extend, dss, pki, api), Checkstyle, SpotBugs, SBOM
scripts/mvn.sh -B -ntp -q -Dcheckstyle.skip -Dspotbugs.skip -Djacoco.skip=true test   # the fast loop: tests only
scripts/mvn.sh -B -ntp -Dtest=FrozenEvidenceTest -Djacoco.skip=true test              # one test
scripts/mvn.sh -B -ntp -Plicense-check -DskipTests verify                             # licence allowlist
NVD_API_KEY=... scripts/mvn.sh -B -ntp -Pdependency-scan -DskipTests verify           # OWASP, blocks at CVSS 7 (never run locally yet)
docker build -t platform-pades-augmenter:dev .                                       # the image
bash scripts/docs-check.sh               # diagrams embedded byte for byte in ARCHITECTURE.md
bash scripts/chart-check.sh              # assertions on the rendered chart (helm, or the alpine/helm image)
scripts/conformance-metrics.sh           # metricslint on target/conformance/scrape.txt (needs go and platform-gincommon access)
IMAGE=platform-pades-augmenter:dev scripts/conformance-spans.sh
scripts/compose-up.sh && scripts/make-bt.sh   # local stack and a real extension (needs ../platform-sealing and Go)
```

- **Use `clean`** after a dependency change. `timeout` is not installed on macOS; BSD `sed` needs `sed -i ''`; use `python3` to edit files with awkward quoting.
- **e2e** (`-Pe2e`) needs Docker. Through the Maven container, add `--group-add 0 -v /var/run/docker.sock:/var/run/docker.sock -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal -e DOCKER_HOST=unix:///var/run/docker.sock` and run the plain `docker run ... ./mvnw` form from the README, not `mvn.sh`.
- **The shell output wrapper (RTK) sometimes garbles `curl`:** re-run as `rtk bypass curl ...` when output is unusable.
- **Hooks:** pre-commit (content guard, workflow and shell checks, docs-check, Checkstyle and SpotBugs when Java is staged) and pre-push (the tests, `trivy fs`). A Java pre-commit takes about two minutes through Docker. Skip once with `--no-verify` or `SKIP_PREPUSH=1`, only when the user asks.
- **IDE diagnostics are often stale**; the Maven build is the source of truth. When reading gate logs, grep for `ERROR|FAIL|violation|BUILD`.

## Architecture

```
src/main/java/ae/bcbpsolutions/platform/augmenter/
  api/             ExtendController, ErrorBody, ManagementEndpoints, ScrapeEndpoint   (HTTP edge)
  extend/          ExtendService (one deadline, bounded worker pool, span), ShapeChecker (shape + PKIX chain), Shape, SelfCheck, ExtendException
  dss/             DssServiceFactory, DssExtender, Extender, EvidenceRecorder, CertKey, RecordingSources, CapturingAlert, RequestContext
  pki/             AllowlistDataLoader, CrlCache, PkiHttp, PkiReason      (the ONLY network code)
  limits/          ConcurrencyGate, BodyReader, ReadinessGate, RequestBudget
  config/          Settings, SettingsLoader (fail fast), AugmenterConfiguration (composition root)
  observability/   AugmentMetrics, PkiMetrics, Spans, Buckets, HttpMetricsFilter, IdentityLogFields
```

`ArchitectureTest` is the source of truth for who may import whom (the allowed edges are the ones the code has today; there are known cycles); `ARCHITECTURE.md` and `docs/architecture/mermaid/package-dependencies.mmd` show the graph. A new edge changes all three together (`extend → limits` and `pki → limits` were added for `RequestBudget`).

### The request path

`POST /v1/extend` → content type and `Content-Length` check → `ConcurrencyGate.tryAcquire` (wait `AUGMENTER_QUEUE_WAIT`) → bounded read → `ExtendService` (bounded worker pool, one deadline `AUGMENTER_REQUEST_DEADLINE` for queue wait, upload and extension, span `augmenter.extend`) → `ShapeChecker` (parses, exactly one signature, B-T, no DSS, PKIX chain to the trust roots) → `PAdESService.extendDocument(PAdES_BASELINE_LT)` with VRI on → DSS fetches OCSP and CRL through `AllowlistDataLoader` → `EvidenceRecorder` verdict (`revoked` per chain, `stale_evidence`: end-entity `producedAt < T − 60 s`) → `SelfCheck` (input is a byte prefix, one update) → every end-entity has an OCSP token (else `stale_evidence`) → `200`. Any failure returns no PDF.

### API contract

| `code` | HTTP | When |
|---|---|---|
| `bad_input` | 400, 413 | wrong type, unparseable, not one signature, no timestamp, DSS present, chain not to the Platform Root, body too slow, too large |
| `revoked` | 422 | signer or TSA chain certificate revoked or `unknown`; body has `chain` |
| `evidence_unavailable` | 503 | evidence missing, stale, refused, PKI unreachable, TLS failure, invalid response |
| `unavailable` | 503, 500 | busy, shutting down, deadline, self-check failure, unexpected |

`platform-sealing` maps by `code`: `revoked` → `cert_revoked`; `evidence_unavailable` → `ErrRevocationUnavailable`; `bad_input` → `augment_invalid`; anything else 5xx → retried once, then `augmenter_unavailable`. The management endpoints are `/healthz`, `/readyz`, `/metrics` on `AUGMENTER_MANAGEMENT_PORT` only.

### Metrics, spans and logs

`platform_pades_augment_requests_total{outcome, code, reason}` (`outcome` is `success`, `failure` or `error`; `code` and `reason` are `none` on success), `_duration_seconds{outcome}`, `_inflight`, `_crl_cache_entries`; `platform_dependency_request_seconds{dependency="ocsp"|"crl", operation, outcome}`; `platform_http_*` server metrics; `jvm_*` and `process_*` stay. Status `proposed` until governance ratifies them. Spans: `augmenter.extend` (child of the agent's server span) with `augmenter.ocsp` and `augmenter.crl`. Logs: one JSON object per line with the Standard's field names. `reason` is a bounded set of fifteen values (LLD §12.2): a new one is a metric-label change.

### Key Configuration Defaults

| Setting | Default |
|---|---|
| `AUGMENTER_MAX_PDF_BYTES` | 20 MiB (ceiling 1 GiB; keep `SEALING_MAX_PDF_BYTES` equal; startup fails if max PDF x 5 x concurrent + the CRL cache exceeds the heap) |
| `AUGMENTER_MAX_CONCURRENT` | 4 (the load-test proposal) |
| `AUGMENTER_QUEUE_WAIT` / `AUGMENTER_REQUEST_DEADLINE` | 200ms / 2500ms (must be below the caller's 3 s) |
| `AUGMENTER_PKI_TIMEOUT` | 800ms read, 500ms connect, one retry |
| `AUGMENTER_MAX_CRL_BYTES` / `AUGMENTER_CRL_CACHE_ENTRIES` | 10 MiB / 32 |
| `AUGMENTER_PORT` / `AUGMENTER_MANAGEMENT_PORT` | 8080 / 9090 |
| JVM flags (Dockerfile) | `-Xmx2g -XX:+UseG1GC -XX:+ExitOnOutOfMemoryError -XX:-HeapDumpOnOutOfMemoryError -XX:-CreateCoredumpOnCrash -XX:+DisableAttachMechanism -XX:-UsePerfData -XX:ErrorFile=/dev/null` (and Tomcat `connection-timeout` 5s in `application.yaml`) |

## Key Environment Variables

Read once by `SettingsLoader`: `OBSERVABILITY_DOMAIN`, `APP_ENV` or `ENVIRONMENT`, `OTEL_SERVICE_NAME` or `APP_NAME` (identity); `AUGMENTER_PORT`, `AUGMENTER_MANAGEMENT_PORT`, `AUGMENTER_TRUST_ROOTS_FILE`, `AUGMENTER_TRUST_INTERMEDIATES_FILE`, `AUGMENTER_PKI_URL_PREFIXES` (https only), `AUGMENTER_PKI_ALLOW_PLAIN_HTTP` (local and tests), `AUGMENTER_PKI_CA_FILE`, `AUGMENTER_PKI_TIMEOUT`, `AUGMENTER_MAX_PDF_BYTES`, `AUGMENTER_MAX_CRL_BYTES`, `AUGMENTER_CRL_CACHE_ENTRIES`, `AUGMENTER_MAX_CONCURRENT`, `AUGMENTER_QUEUE_WAIT`, `AUGMENTER_REQUEST_DEADLINE`, `AUGMENTER_HTTP_PROXY`. A missing or bad value stops startup.

## Test Layout

| Where (`src/test/java/.../`) | What |
|---|---|
| `api`, `extend`, `dss`, `pki`, `limits`, `config`, `observability` | Unit and component: controller, service, shape checker, self-check, recorder, loader, cache, gate, settings, metrics and log conformance, no content in logs |
| `extend/TlsIntegrationTest`, `testsupport/` | The real DSS stack against a TLS-served test PKI (`PkiServer`, `TestPki`, `BtFactory`) |
| `contract/` | `FrozenEvidenceTest` (observed EU DSS output; ignores the second `/ID` and the `/Certs` order), `EuDssValidatorInteropTest`, `ShapeAndSelfCheckFuzzTest` |
| `dataprobe/` | `NoTempFilesTest` (child JVM, Linux inotify), `NoDumpsTest` (child JVM, forced OOM) |
| `architecture/` | `ArchitectureTest` (ArchUnit) |
| `e2e/ImageE2ETest` | The built image, non-root, read-only root, `@Tag("e2e")`, profile `e2e` |

`src/test/resources/testdata` holds the frozen evidence (a B-T input, the observed output, its PKI): **never hand-edit or "refresh" it to make a test pass**. Gate: JaCoCo **≥ 90 %** on `extend`, `dss`, `pki`, `api`; do not lower it. 96 tests at the last full run (11 of them the e2e suite).

## Current Status (2026-12-11)

- `v1.0.0` is prepared (release commit `chore(release): v1.0.0`, 2026-12-12) and **not tagged**; the user has not asked to tag it, and a maintainer creates the tag. Phases 0 to 5 and the Definition of Done work are done. Checkstyle, SpotBugs and the coverage gate are green; Trivy finds nothing on the image.
- CI has run on GitHub and is green (PR #1 merged; the OWASP scan uses the `NVD_API_KEY` secret with the Sonatype OSS Index analyzer off, the conformance job `GO_PRIVATE_TOKEN`). AUG-OQ-1 (EU DSS licence) is closed: Legal approved it with no further obligations.
- Not yet: production sizing (DEV load run, Tender's peak rate and size distribution, the CPU-limit decision); moving the image from GHCR to AWS ECR (Platform creates the repository and the OIDC role); ratification of the `platform_pades_augment_*` metrics and the `domain` vocabulary value (fixtures use `documents`); LLD rev 0.8 only partly applied.
- Versions: `pom.xml` is `1.0.0` and the chart's `appVersion` is `1.0.0`; `release.yml` runs `.github/scripts/verify-versions.sh` (chart `appVersion` equals the tag's base version, pom is that version or its `-SNAPSHOT`).

The open items, each with an owner and a recommendation, are in [`docs/handover/open-items.md`](../docs/handover/open-items.md).

## Key Design Decisions

1. **Java with EU DSS, not Go.** EU DSS is the reference ETSI implementation and no Go library writes PAdES-LT; the split keeps `platform-sealing` pure Go. EU DSS is LGPL-2.1, used unmodified (AUG-OQ-1).
2. **The recorder decides `revoked` and `stale_evidence`** (delta D5), because stock EU DSS 6.5.1 misses a revoked TSA leaf and stale OCSP. The two DSS freshness alerts are silent: the Root CRL's `thisUpdate` always precedes the signature.
3. **`TSPSource` always throws.** DSS 6.5.1 requires one even for extension; a request that would need a timestamp fails as a defect instead of reaching a TSA.
4. **The VRI dictionary is on** (`setIncludeVRIDictionary(true)`; DSS defaults to false), as `platform-sealing` §7.5.2 requires.
5. **The allowlisted loader is on the JDK `HttpClient`** (delta D4), no OpenBao token, no redirects, AIA fetching off, no OCSP cache.
6. **Output is not byte-reproducible** (second `/ID`, `/Certs` order): never compare output hashes; the caller's checker accepts both.
7. **The deadline abandons, it does not cancel** (delta D7, D8, D19, D26): one deadline covers queue wait, upload and extension, and the PKI fetches read what is left; the worker is interrupted best effort and the slot is released with the answer, but the worker keeps its thread in a bounded pool (no queue), so zombies still count and a full pool is `busy`.
8. **The self-check is a guard, not the acceptance test:** `platform-sealing` re-checks every output (SL-INV-13).
9. **Spring Boot 4.2.0 and Debian 13** (delta D1, D2) close CVEs the earlier line carried.
10. **`augmenter.extend` is a child span** because the agent owns the server span name; `OTEL_INSTRUMENTATION_OPENTELEMETRY_API_ENABLED=true` bridges the API.
11. **Evidence form depends on the CA:** intermediates that advertise OCSP are evidenced by OCSP, otherwise by the Root CRL; both satisfy `platform-sealing` §7.5.3.

## CI/CD

| Workflow | Trigger | What it does |
|---|---|---|
| `ci.yml` | push/PR to `main` (skips Markdown and `docs/` only), weekly (Mon 03:00), nightly (02:30, dependency scan only) | `validate-test` ∥ `validate-quality` ∥ `validate-dependencies`; then `validate-image`; then `pr-summary` |
| `validate-test.yml` | reusable | `./mvnw verify` (JaCoCo), metrics conformance, SBOM, `e2e` on the built image |
| `validate-quality.yml` | reusable | HTML-escape guard, Checkstyle and SpotBugs, docs-check, licence allowlist, Helm lint, `chart-check.sh` and kubeconform |
| `validate-dependencies.yml` | reusable | OWASP Dependency-Check (blocks at CVSS 7; needs `NVD_API_KEY`) |
| `validate-image.yml` | reusable | build `--pull`, Trivy (HIGH and CRITICAL), SBOM, span conformance |
| `changelog-check.yml` | PR touching `src/main`, `pom.xml`, `Dockerfile`, `deploy/` | `CHANGELOG.md` must change |
| `release.yml` | `v*` tags or manual | verify tag and CHANGELOG → gates at the tag → GitHub Release with SBOMs, and the image through `publish-image.yml`. **It does not create the tag** |
| `publish-image.yml` | reusable (from `release.yml`) or manual | build from the tag, push `vX.Y.Z` and `X.Y.Z` to GHCR (ECR later), never overwrite a version tag; `latest` follows only the highest stable release (not `-rc`). Run by hand for an earlier tag, or with `latest_only` to move `latest` without a build |

Actions are pinned to commit SHAs. CI ran green on GitHub for PR #1 (first run fixed: SBOM path, `metricslint` checkout, OSS Index analyzer off, span-conformance certificate permissions).

## Extending the Service

- **The flow, the DSS configuration or the evidence policy:** find its LLD section (§5 to §8); decisions in `extend/` or `dss/`, network in `pki/`; every failure maps to one `code` and one bounded `reason`; tests (failure paths and fail closed) in the same commit; update `ARCHITECTURE.md`, README and `CHANGELOG.md`.
- **A new reason or code:** a `reason` is a metric label (LLD §12.2); a new `code` or status is a new path version. Use `/new-reason`.
- **A new setting:** `SettingsLoader` (fail fast), README table, Helm chart (`values.yaml`, template, `ci-values.yaml`), `SettingsLoaderTest`.
- **A new metric, span or log field:** `registry.json` entry (`proposed`), record through `observability/`, run the conformance checks.
- **An EU DSS or PDFBox upgrade:** contract-sensitive (LLD §17.3): use `/dependency-bump`.
- **A new dependency or Maven module:** do not; stop and ask.
- **A release:** use `/release`; Claude prepares, a maintainer tags.

## Project Commands, Agents and Skills

- Commands: `/test`, `/lint`, `/new-reason`.
- Skills: `/release` (prepare the release commit; never tags unless asked), `/dependency-bump` (bump a dependency, the EU DSS version, the base image or the OTel agent under the pinning policy).
- Reviewers (read-only subagents): `evidence-trust-reviewer` (signed revision, evidence policy, allowlist, fail-closed), `data-handling-reviewer` (memory only, no content in telemetry, no dumps, bounds), `contract-compat-reviewer` (the `/v1` contract, the output rules, SemVer, CHANGELOG), `docs-consistency-reviewer` (docs against code), `e2e-triager` (names the failing component of a failed or skipped e2e run; never cleans the stack).
- Hooks (`settings.json`): `pre-edit.sh` refuses edits to `target/`, `.run/`, `docs/lld/` (the LLD owner's) and the frozen evidence fixtures; `post-edit.sh` runs `docs-check` after an edit to `ARCHITECTURE.md` or a `.mmd` source, `bash -n` on a shell script, and `actionlint` on a workflow.
