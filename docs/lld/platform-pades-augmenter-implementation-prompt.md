# Implementation prompt: `platform-pades-augmenter` v1.0.0

> Paste everything below the line into a coding agent (for example Claude Code) opened at the root of the `platform-pades-augmenter` repository. The paths in **Inputs** assume the sibling repositories sit next to this one under `XPertSharedLib/go/`; adjust them if not.

---

## Role and goal

You are implementing **`platform-pades-augmenter`**, a stateless Java 21 / Spring Boot 3 service for the Tender Management SaaS platform. It receives a PDF that the Go library `platform-sealing` has already signed and timestamped at PAdES-B-T, extends it to **PAdES-B-LT** with the EU DSS library (OCSP and CRL evidence from the Platform PKI, embedded in DSS and VRI), checks its own output, and returns it. It holds no key, signs nothing, stores nothing.

The design is **signed off**. Build it exactly as specified; do not redesign it.

## Inputs

| Input | Location |
|---|---|
| The design (single source of truth) | `docs/lld/platform-pades-augmenter-lld.md`, **rev 0.6 (signed off)** |
| The contract this service must meet | `../platform-sealing/docs/lld/platform-sealing-lld.md`, rev 1.9: §1.9 (SL-D-6), §1.10 (SL-D-7), §1.11 (SL-D-8), §7.5.1, §7.5.2, §7.5.4, §16.4 (SL-R-1) |
| B-T test fixtures and the test CA | `../platform-sealing/pkg/sealtest` and `../platform-sealing/test/contract/testdata/` (produced by the `platform-sealing` implementation) |
| Observability reference | `../platform-gincommon` (identity variables, log field names, HTTP server metric names, `metricslint`), and the Observability Standard `docs/observability/README.md` there |
| Maven coordinates | `ae.bcbpsolutions.platform:platform-pades-augmenter`, base package `ae.bcbpsolutions.platform.augmenter` |
| EU DSS | **6.5.1**, via `dss-bom` (`eu.europa.ec.joinup.sd-dss`) |

Read the whole augmenter LLD and the `platform-sealing` sections listed above before writing code. Re-read the relevant section before each phase. Cite LLD sections (for example `§6.2`, or `sealing §7.5.4`) in commit messages, non-obvious code comments and test names.

## Rules that apply to every phase

1. **The LLDs win over your judgment.** If either LLD looks wrong, ambiguous or self-contradictory, **stop and report** with the sections involved and a proposed fix. Do not pick an interpretation. Where the two LLDs disagree, `platform-sealing` is the contract owner and wins; report the gap.
2. **Stay in scope.** No signing, no keys, no TSP source, no new timestamps, no B-LTA (AUG-OQ-7), no persistence, no document cache, no second endpoint beyond `POST /v1/extend` and the management endpoints of §4.3.
3. **Never touch the signed revision (AUG-P2).** Output = input bytes followed by exactly one appended update. Never add, remove or change any PDF object beyond what EU DSS 6.5.1 writes with the §6.1 settings.
4. **Tender documents (§11).** Memory only: no disk writes, no temp files (any library temp directory is an in-memory, size-limited `emptyDir`), no request or response bodies in logs, traces, metrics or exception messages, heap and core dumps disabled. The marker-string test (§15.1) must cover every path.
5. **EU DSS licence (AUG-OQ-1).** Use EU DSS **unmodified as separate JARs**: no shading, relocation or repackaging of DSS classes. Add its licence text and notices to `THIRD-PARTY-NOTICES.md`.
6. **Dependencies.** Only what §3.1 lists (Spring Boot 3 web and actuator, EU DSS 6.5.1 modules from `dss-bom` with the PDFBox backend and **without** `dss-pades-openpdf`, Micrometer Prometheus, `logstash-logback-encoder`, the OpenTelemetry Java agent; BouncyCastle and Testcontainers for tests). Anything else is a stop-and-ask.
7. **Configuration fails fast (§13).** Every required variable and file is validated at startup; a bad configuration stops the pod before readiness. No hard-coded URLs, CAs or OIDs.
8. **Commits.** Small, one concern each, tests in the same commit as the behaviour. Do not push or open pull requests unless asked.

## Build order

Work through the phases in order. **At each "Stop", report and wait for approval.**

### Phase 0: Repository skeleton

- **Replace the Go `.gitignore`** with a Java/Maven one (`target/`, IDE files, `.env`, `*.log`, no committed keys or PEMs except test fixtures).
- `pom.xml` (Java 21, Spring Boot 3 parent or BOM, `dss-bom` 6.5.1), Maven Wrapper, the package layout of §3.3 under `ae/bcbpsolutions/platform/augmenter/`, `application.yaml`, `logback.xml` (JSON, no body appender).
- `Dockerfile`: distroless Java 21, non-root, read-only root filesystem, JVM flags of §14.1 (`-XX:+ExitOnOutOfMemoryError -XX:-HeapDumpOnOutOfMemoryError`).
- CI workflow with every §17.1 gate (the §12.6 conformance checks may be marked pending until Phase 4).
- `README.md`, `CHANGELOG.md`, `SECURITY.md`, `THIRD-PARTY-NOTICES.md` stubs.
- **Done when** `./mvnw verify` passes on the skeleton and the image builds.

### Phase 1: AUG-R-1 spike, shared with `platform-sealing` SL-R-1 (§16, sealing §16.4)

Build a small Java harness (in `spike/`, not in the service) on EU DSS 6.5.1 with exactly the §6.1 and §6.2 settings: `new PAdESService(verifier)`, `setPdfObjFactory(<PDFBox factory>)`, `PAdES_BASELINE_LT`, `setIncludeVRIDictionary(true)`, the `CommonCertificateVerifier` with only the test Root trusted, `OnlineOCSPSource` and `OnlineCRLSource` against a BouncyCastle test OCSP responder and CRL server. Then:

1. **Compile every ◻ name** in §6 (alert setters and classes, adjunct and AIA sources, the PDFBox factory class). Record the real names.
2. **Exercise each alert** with the §15.2 fault cases: revoked signer, revoked TSA, `unknown`, missing evidence, OCSP `producedAt < T`, SHA-1-signed response, expired CRL. Record what is thrown, and whether the alert exposes the affected certificate (AUG-OQ-8).
3. **Thread safety:** run concurrent `extendDocument` calls on one `PAdESService`; record whether results stay correct.
4. **Temp files:** run with a watched, empty temp directory; record any file created.
5. **Capture the output** of a B-T PDF from `platform-sealing`'s `sealtest` (or, if not yet available, from the Tender Service), object by object: catalog changes, DSS, VRI, `/Extensions`, `/Info`, xref form, object streams. Commit it as the SL-R-1 fixture (`eudss-augmented.pdf` plus a text listing) and share it with `platform-sealing`.

- **Stop:** report all five findings and the exact edits they require to augmenter LLD §6, §7.2, §8.2 and to `platform-sealing` §7.5.2. Do not write the service's §6 wiring or §8.2 classification until approved (AUG-R-1 gating).

### Phase 2: The service core

- `config`: typed configuration for every §13 variable, identity from `platform-gincommon`'s variables (§12.1), startup validation of §13.
- `pki`: `AllowlistDataLoader` (§6.3: prefix allowlist, `https` verified against `AUGMENTER_PKI_CA_FILE` only, no redirects, timeouts, one retry, size caps) and the CRL cache (§6.4: until `nextUpdate` minus 60 s, bounded, single-flight). No OCSP cache.
- `dss`: EU DSS wiring per §6.1 and §6.2, using the names confirmed in Phase 1.
- `extend`: `ExtendService`, steps 1 to 9 of §5, including the self-check (step 8) and abandonment on client disconnect or deadline.
- `limits`: `ConcurrencyGate` (§9.1).
- `api`: `ExtendController` for `POST /v1/extend` (§4.1) and the error body and mapping of §4.2 and §8 (including the `signer` or `tsa` classification of §8.2 by the mechanism Phase 1 selected); management endpoints on the management port (§4.3); readiness that never calls the PKI.
- **Done when** the §15.1 unit tests pass for these packages, including the marker-string no-content test.
- **Stop:** report.

### Phase 3: Integration, contract and robustness tests

- §15.2 integration tests: test CA with AIA and CDP, BouncyCastle OCSP responder and CRL server served over TLS with a test server CA (mirroring OpenBao PKI behind its own TLS), every listed case.
- §15.3 contract tests: B-T fixtures in from `platform-sealing`; this service's B-LT outputs out, committed and handed back so `platform-sealing`'s §7.5.4 acceptance and `VerifyPDF` run on them. The frozen-evidence test (fixed OCSP response and CRL) must reproduce `eudss-augmented.pdf` byte for byte.
- Interoperability: one output validated by the EU DSS validator at B-LT; prepare the Acrobat check as a documented manual step.
- §15.4 fuzzing of the shape check and self-check (Jazzer or equivalent).
- **Stop:** report, including any output the `platform-sealing` side rejected.

### Phase 4: Observability and deployment

- Metrics (§12.2): meters named to export the registry names exactly, the Standard's histogram buckets, Spring's `http.server.requests` replaced by `platform-gincommon`'s HTTP server metric names, `jvm_*` and `process_*` kept; registry entries in `docs/observability/metric-registry.md`.
- Logs and traces (§12.5, §12.6): JSON fields as the Standard and the Go logger define them; OpenTelemetry agent with identity resource attributes, the §12.5 span names, body capture off.
- **Conformance checks (§12.6), blocking in CI:** `metricslint` on scraped `/metrics`; log lines against the Standard's JSON Schema; spans against the identity and naming rules. If `platform-gincommon` has not yet shipped the `metricslint` scrape mode or the log-field JSON Schema, implement the checks against a pinned local copy of the expected names, mark them clearly, and report the dependency. Do not skip them silently.
- Deployment (§14, §10.3, §10.4): Helm chart or Kustomize with the Deployment, Service, PDB, HPA, NetworkPolicy, ServiceMonitor, and the Istio `PeerAuthentication` (STRICT), `AuthorizationPolicy` (adopter principals only, `POST /v1/extend`), `Sidecar` (`REGISTRY_ONLY`), `ServiceEntry` and `DestinationRule` (`tls.mode: DISABLE`) for OpenBao. Principals and hosts are values, not hard-coded.
- Supply chain (§17.1): dependency scan, image scan, CycloneDX SBOM, licence allowlist.
- **Done when** every §17.1 gate passes and coverage is ≥ 90 % on `extend`, `dss`, `pki` and `api`.
- **Stop:** report readiness for a DEV deployment. Do not deploy, tag or publish an image yourself.

### Phase 5 (after DEV deployment, with Platform)

The §15.5 load test and the AUG-OQ-5 sizing recommendation: p95, p99, heap and GC at 2× Tender's planned peak PDF seal rate, with proposed values for §14.1 resources and `AUGMENTER_MAX_CONCURRENT`. Report only; Platform applies them.

## Definition of done for v1.0.0

- `POST /v1/extend` behaves exactly as §4 and §5, with every §8.1 error row covered by a test.
- AUG-R-1 closed: no ◻ marks left in §6, the spike report merged into both LLDs.
- The §15.3 contract passes in both directions with `platform-sealing`.
- The §11 data-handling rules hold and are tested (marker string, no temp files, no dumps).
- All §17.1 gates pass, including the §12.6 conformance checks.
- An **LLD delta report**: every place the code had to differ from rev 0.6, ready to fold into rev 0.7, and the edits `platform-sealing` §7.5.2 needs.

## Reporting format at each stop

1. What was built, with LLD sections.
2. Test results: unit, integration, contract, coverage, conformance, scans.
3. Deviations from either LLD, each with a reason and a proposed LLD change.
4. Open questions that block the next phase.
5. What the next phase will do.
