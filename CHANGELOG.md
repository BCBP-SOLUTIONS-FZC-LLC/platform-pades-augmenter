# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html) (LLD §17.2: SemVer for the image and the API; `/v1/extend` is stable from `v1.0.0`).

## [Unreleased]

### Added

- **The release image is pushed to the registry:** `publish-image.yml` (called by `release.yml` after every gate, or run by hand for an earlier tag) builds the image from the tag and pushes `ghcr.io/bcbp-solutions-fzc-llc/platform-pades-augmenter:vX.Y.Z` and `:X.Y.Z`. It never overwrites a version tag, moves `:latest` only for a stable release that is the highest version (never for an `-rc`, never back to an older release), and labels the image with its source, version and revision. AWS ECR replaces GHCR later by changing the registry setting and login step.

### Not yet

- **Production sizing:** the DEV load run after deployment, Tender's peak rate and PDF size distribution, and the CPU-limit decision (LLD §14.1 says none; the proposal lists 2 CPU) (delta report, section B).
- **Moving the image to AWS ECR:** the image is published to GitHub Container Registry for now; Platform creates the ECR repository and the OIDC role, and the registry setting and login step in `publish-image.yml` change.
- **Governance ratification** of the `platform_pades_augment_*` metrics (status `proposed`), the domain vocabulary value (the fixtures use `documents`), and the log-field contract (`ts` ISO-8601 versus epoch) (delta D11, D13).
- **LLD rev 0.8** is only partly applied (§6.1, §6.3, §7.1, §7.2 detail), and the `platform-sealing` §7.5.2 edits are applied in that repository (delta D18, section C).
- **A real production PKI:** the evidence form (OCSP or the Root CRL for the intermediates) depends on the certificates OpenBao issues; both satisfy `platform-sealing` §7.5.3.

## [1.0.0] - 2026-12-12

> **Versioning:** `/v1/extend` is stable from `v1.0.0`. A change to the request, the response or the error codes is a **new path version** (`/v2/extend`) served alongside `/v1` until `platform-sealing` has moved, not a minor release. `release.yml` refuses a tag without a section here.

### Added

- **`scripts/chart-check.sh`, run in `validate-quality.yml`:** asserts on the rendered chart what lint and kubeconform cannot see: the Sidecar names the collector's namespace, the NetworkPolicy lets the sidecar reach istiod, OTLP is gRPC on the collector port, the pod is hardened, only `/v1/extend` is allowed, and nothing mesh-related renders with `istio.enabled=false`. It was checked by reintroducing the two original mistakes.
- **Deploy, in the shape of `iam-org-membership`'s:** `values-staging.yaml` and `values-prod.yaml`, a `ServiceAccount` (token never mounted), a `PrometheusRule`, chart metadata and `NOTES.txt`; and `deploy/monitoring/` with the alert rules (`app-alerts.yml`), SLO recording and burn-rate rules (`slo-rules.yml`, availability 99.5 % and latency 95 % within 1 s, provisional until the load run), the prometheus-adapter rule for `platform_pades_augment_inflight` and a dashboard. Not copied, because the service has none of them: database, migration, cron, ingress and IAM policy parts. CI now renders the staging and prod values too.
- **`POST /v1/extend`:** a PAdES-B-T PDF in, PAdES-B-LT out, or a structured error with the codes `revoked` (422, with the chain `signer` or `tsa`), `evidence_unavailable` (503), `bad_input` (400, 413) and `unavailable` (503, 500). The output is the input bytes followed by exactly one incremental update (catalog with `/DSS`, the DSS dictionary, the VRI) (LLD §4, §5, §8).
- **EU DSS wiring:** one `PAdESService` per process on EU DSS 6.5.1, used unmodified as separate JARs, with the PDFBox object factory set explicitly, `PAdES_BASELINE_LT`, the VRI dictionary on, and a `TSPSource` that always throws, so a request that would need a new timestamp fails as a defect instead of reaching a TSA (LLD §6.1; AUG-R-1, rev 0.8).
- **Evidence policy:** OCSP for the signer and TSA leaves with no cache, the Root CRL for the intermediates in a bounded in-memory cache held until `nextUpdate`, trust limited to the Platform Root (LLD §6.2, §6.4, §7.1).
- **A request-scoped evidence recorder** decides `revoked` per chain and `stale_evidence` (`producedAt < T − 60 s`) from the statuses it saw, because stock EU DSS 6.5.1 misses a revoked TSA leaf and stale OCSP (LLD §8.2; delta D5).
- **An allowlisted data loader** on the JDK `HttpClient`: URL prefixes only (`AUGMENTER_PKI_URL_PREFIXES`), TLS verified against `AUGMENTER_PKI_CA_FILE` and nothing else, response size caps, one retry, redirects refused, AIA fetching off (LLD §6.3; delta D4).
- **Self-check:** the output must start with the exact input bytes and carry exactly one appended update; a failure is a defect (`unavailable`, `self_check_failed`, error log with sizes only) (LLD §5 step 8, AUG-P2).
- **Limits and lifecycle:** a concurrency gate (`AUGMENTER_MAX_CONCURRENT`, `AUGMENTER_QUEUE_WAIT`), a hard byte cap while reading even when `Content-Length` lies, a request deadline (`AUGMENTER_REQUEST_DEADLINE`), `/healthz`, `/readyz` (false first on shutdown) and a scrape endpoint on a separate management port (LLD §9, §13).
- **Startup validation:** every setting and PEM file is checked before the ports open; an error names the setting, never its value (LLD §13).
- **Observability to the Standard:** `platform_pades_augment_requests_total`, `_duration_seconds`, `_inflight` and `_crl_cache_entries`; `platform_dependency_request_seconds` for the PKI; `platform_http_*` server metrics with the Standard's bucket presets; `platform_build_info`; JSON logs with the Standard's field names and identity (`domain`, `service`, `environment`); the OpenTelemetry Java agent, pinned by version and SHA-256, exporting spans only (LLD §12; delta D9 to D11).
- **Spans:** `augmenter.extend` as a child of the agent's server span, with `augmenter.ocsp` and `augmenter.crl` under it; attributes are outcome, code, reason and sizes, never content. `opentelemetry-api` is a compile dependency for it (LLD §12.5; delta D12).
- **Conformance checks, blocking in CI:** `metricslint` on the scraped `/metrics` (`scripts/conformance-metrics.sh`), `LogConformanceTest` against the pinned log-field schema, and `scripts/conformance-spans.sh` on the built image (LLD §12.6).
- **Deployment:** a Helm chart (`deploy/helm/platform-pades-augmenter`) with the Deployment, Service, ServiceAccount, PodDisruptionBudget, HPA, NetworkPolicy, ServiceMonitor, PrometheusRule and the Istio resources (`PeerAuthentication`, `AuthorizationPolicy`, `Sidecar`, `DestinationRule`, `ServiceEntry`); required values fail the render. The chart sets `AUGMENTER_MAX_PDF_BYTES` to 20 MiB (delta D14).
- **Image:** distroless Java 21 on Debian 13, non-root, read-only root, `-XX:+ExitOnOutOfMemoryError`, heap and core dumps disabled (LLD §11, §14.1; delta D2).
- **Tests:** unit, integration over a TLS-served test PKI, the frozen-evidence contract test and EU DSS validator interoperability, seeded mutation fuzz of the shape check and self-check, the marker test for document content in logs, `NoTempFilesTest` (child JVM, Linux inotify, with a positive control), `NoDumpsTest` (child JVM with the Dockerfile's flags, forced out-of-memory), and `ImageE2ETest` on the built image (non-root, read-only root, all capabilities dropped; 11 cases) in the `e2e` profile (LLD §15).
- **`ArchitectureTest` (ArchUnit, test scope):** pins the package graph of `ARCHITECTURE.md`, outbound connections only in `pki/`, no `createTemp*`, no console output and a single logging framework.
- **Load-test harness** (`loadtest/`) and the local baseline with the sizing proposal (`docs/loadtest/baseline.md`) (LLD §15.5, AUG-OQ-5).
- **Local stack:** `docker-compose.yaml` runs the image next to the `platform-sealing` test PKI like a pod; `scripts/compose-up.sh` and `scripts/make-bt.sh` make a B-T PDF under that PKI and extend it through the real service, re-verified by `SealPDF`.
- **Build and CI:** Maven build with JaCoCo (≥ 90 % on `extend`, `dss`, `pki`, `api`), Checkstyle, SpotBugs, a CycloneDX SBOM, a licence allowlist and an OWASP Dependency-Check profile with a suppression policy; a pipeline in the layout of `platform-sealing` (reusable `validate-test`, `validate-quality`, `validate-dependencies` and `validate-image`, `release`, `changelog-check`, a PR summary, a weekly rebuild and a nightly dependency scan); every action pinned to a commit SHA (LLD §17).
- **Docs:** `README.md`, `ARCHITECTURE.md` with five embedded diagrams and `scripts/docs-check.sh`, `SECURITY.md`, this file, the LLD delta report (`docs/delta/lld-delta-report.md`, D1 to D27), the AUG-R-1 spike report, the Acrobat manual check, and the Legal brief for AUG-OQ-1.

### Changed

- **Spring Boot 4.2.0** (Spring Framework 7.1.0, Tomcat 11, Jackson 3, Micrometer 1.18, Logback 1.6) replaces 3.5.16, which closes the `spring-webmvc` CVEs; JUnit is pinned to Boot's version ahead of `dss-bom` (delta D1).
- **Base image Debian 13** (`distroless/java21-debian13:nonroot`) replaces Debian 12, whose packages carried HIGH findings; Trivy reports none (delta D2).
- **Dependencies beyond LLD §3.1** (delta D3): `bcpkix-jdk18on`, `commons-lang3` pinned, `logstash-logback-encoder`, `opentelemetry-api`, and in test scope `dss-policy-jaxb`, `archunit` and the Testcontainers modules. DSS's unused Apache HttpClient 5 and PDFBox's `commons-logging` are excluded.
- **Metric `outcome` is `success`, `failure` or `error`** (revoked and bad input are `failure`), and `code` and `reason` are `none` on success; the HTTP route is `unknown` when unmatched (delta D9).
- **Log `ts` is ISO-8601**, where the Go logger emits epoch floats (delta D11).
- **A deadline or an abandoned request is `503 unavailable`, `reason="internal"`;** a client disconnect does not cancel the work, which is bounded only by the deadline (delta D7, D8).
- **The licence gate excludes the EU DSS group** (`eu.europa.ec.joinup.sd-dss`, LGPL, the AUG-OQ-1 exception) and test scope (delta D16).

### Fixed

- **PKI over TLS only (D27):** `AUGMENTER_PKI_URL_PREFIXES` must be `https`. Plain `http` needs `AUGMENTER_PKI_ALLOW_PLAIN_HTTP=true`, for the local stack and tests. A deployment that used an `http` prefix now fails at startup, naming the setting.

- **PKI retry budget (D26):** the PKI fetches share the request's time. A slow PKI can no longer spend the read timeout twice per URL past the deadline: attempts are capped by what is left, and none starts with under 50 ms left. The failure is `evidence_unavailable` / `pki_unreachable` instead of the deadline's `internal`.
- **Version (decided):** `pom.xml` is `1.0.0-SNAPSHOT`, matching the chart's `appVersion` `1.0.0`. `release.yml` now refuses a tag whose base version differs from the chart's `appVersion`, or from the pom's version or its `-SNAPSHOT`.

- **Remaining review items (D25):** CRL entries match by issuer and serial; the self-check growth cap follows `AUGMENTER_MAX_CRL_BYTES`; the request deadline covers queue wait, upload and extension together; an unreadable CRL is `pki_invalid_response`; both base images are pinned by digest (update them with `/dependency-bump`).

- **Chain check and memory check:** a signer or timestamp certificate that does not chain to the Platform Root is now `bad_input` (400, reason `bad_pdf`), not a retried `evidence_unavailable` (D22). Startup fails, naming the settings, when the worst case (`AUGMENTER_MAX_PDF_BYTES` x 5 x `AUGMENTER_MAX_CONCURRENT`, plus the CRL cache) does not fit the heap (D23). The built-in defaults are lowered to 20 MiB and 4 slots (D24), so they fit the image's 2 GiB heap; the chart deploys 4 slots too (it deployed 8).

- **Review findings:** the extension pool is bounded to `AUGMENTER_MAX_CONCURRENT` with no queue, so an abandoned worker can no longer pile up behind the gate (D19); the body read has a total time limit and Tomcat a 5 s connection timeout, and an honest `Content-Length` gets one exact buffer; a leaf certificate must be evidenced by OCSP, never only by a CRL (D20); `AUGMENTER_MAX_PDF_BYTES` is capped at 1 GiB and a bad `AUGMENTER_PKI_URL_PREFIXES` error no longer echoes the value; the content type is parsed, not prefix-matched; a client abort is a 400, not a 500; `StackOverflowError` in parsing is `bad_pdf`. Chart: the Sidecar egress host for the collector names its namespace, the NetworkPolicy allows the sidecar to reach istiod, OTLP uses gRPC on 4317, `runAsUser` is set. Image: `-XX:+DisableAttachMechanism`, `-XX:-UsePerfData`, no `hs_err` file, and the agent's capture and logback appender settings pinned off. Compose: `no-new-privileges` and a pids limit.

- **The Dockerfile now disables core dumps** (`-XX:-CreateCoredumpOnCrash`); it was missing, and a core dump would contain tender documents. `NoDumpsTest` fails without it.
- **`scripts/compose-up.sh` waits for `/readyz`** before returning: the distroless image has no shell for a compose health check, so the first request could hit a JVM that was still starting.
- **The chart renders `AUGMENTER_MAX_PDF_BYTES` as an integer**; it rendered as `2.097152e+07` before.

### Security

- **No key, no signing, no timestamping:** the service holds no private key, has no TSA egress and cannot alter the signed revision unnoticed (AUG-P1, AUG-P2).
- **Memory only:** no document byte reaches disk, a log, a trace, a metric, an error body, a heap dump or a core dump, each pinned by a test (LLD §11).
- **Egress is allowlisted:** PKI calls only to the configured URL prefixes, over TLS pinned to one CA, no OpenBao token, no redirects; backed by the chart's NetworkPolicy and an Istio `Sidecar` in `REGISTRY_ONLY` mode (LLD §10).
- **Callers:** Istio STRICT mTLS and an `AuthorizationPolicy` for the adopters' service accounts only; the application does not check caller identity itself.
- **Supply chain:** OWASP Dependency-Check (blocking at CVSS 7; the NVD is the source, the Sonatype OSS Index analyzer is off because it answers 401 without an account), the licence allowlist, Trivy on the image (HIGH and CRITICAL block), CycloneDX SBOMs, a weekly rebuild on the patched base image (LLD §17).
- **Accepted limits, recorded in `docs/delta/lld-delta-report.md`:** the output is not byte-reproducible (the second `/ID` element and the `/Certs` order vary per run); an abandoned worker keeps its thread and counts against the concurrency limit until it ends (delta D19); heap and slot sizing is a local-baseline proposal until the DEV load run.
- **EU DSS licence (AUG-OQ-1): approved by Legal, with no further obligations** (confirmed 2026-12-11; closed, delta D16). `THIRD-PARTY-NOTICES.md` carries the LGPL-2.1 text and the use terms and ships in the image.


[Unreleased]: https://github.com/BCBP-SOLUTIONS-FZC-LLC/platform-pades-augmenter/compare/v1.0.0...HEAD
[1.0.0]: https://github.com/BCBP-SOLUTIONS-FZC-LLC/platform-pades-augmenter/releases/tag/v1.0.0
