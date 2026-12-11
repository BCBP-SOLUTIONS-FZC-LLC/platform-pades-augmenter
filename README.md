# platform-pades-augmenter

The platform's **PAdES augmentation service**: it takes a PDF that `platform-sealing` has already signed and timestamped at **PAdES-B-T** and returns it extended to **PAdES-B-LT**: one incremental update that adds a Document Security Store (DSS) with the certificates and the OCSP and CRL evidence a verifier needs offline, so the signature stays verifiable after its certificates expire. It does the PAdES work with **EU DSS 6.5.1**, used unmodified, then **checks its own output** before answering. It holds no key, signs nothing, timestamps nothing and stores nothing.

**Repository:** `github.com/BCBP-SOLUTIONS-FZC-LLC/platform-pades-augmenter`
**Runtime:** Java 21 (Temurin) · Spring Boot 4.2.0 · EU DSS 6.5.1 · distroless image (Debian 13), non-root, read-only root · a **deployed, stateless service**; the only caller today is `platform-sealing` inside the Tender Service
**Design:** [`docs/lld/platform-pades-augmenter-lld.md`](docs/lld/platform-pades-augmenter-lld.md) (rev 0.8, partly applied); where the code differs, [`docs/delta/lld-delta-report.md`](docs/delta/lld-delta-report.md) (D1 to D27) says how, and once code lands, code and tests win. The contract it serves is `platform-sealing` §1.10 and §7.5, and that LLD wins where the two disagree. Layering is `api → extend → dss`, with `pki` fed by the data loader and the only package that opens network connections; `extend` and `pki` also share the small `limits` package (`RequestBudget`, the time left to a request) ([`ARCHITECTURE.md`](ARCHITECTURE.md), pinned by `ArchitectureTest`).

> **Status:** Phases 0 to 5 are implemented and tested (96 tests; the 11-case e2e suite runs on the built image). CI is green on GitHub (PR #1 merged) and the EU DSS licence question (**AUG-OQ-1**) is closed: Legal approved it with no further obligations. **Not yet:** the DEV load run and production sizing (the open items, with owners and recommendations, are in [`docs/handover/open-items.md`](docs/handover/open-items.md)). `v1.0.0` is prepared and awaits the maintainer's tag. Nothing is deployed. [ARCHITECTURE.md](ARCHITECTURE.md) has the status table.

---

## Mental model

| This service owns | It does NOT own |
|---|---|
| **`POST /v1/extend`**: B-T PDF in, B-LT PDF out, or a structured error | Signing, keys and timestamps: `platform-sealing` signs; this service holds **no private key** and has no TSA egress |
| The **evidence policy**: OCSP for the signer and TSA leaves (no cache, `producedAt ≥ T − 60 s`), the Root CRL for the intermediates, only Platform's URL prefixes | The PKI itself: OpenBao PKI (OCSP responders, Root CRL) is run by Platform |
| The **decision** on `revoked` (by chain, `signer` or `tsa`) and on stale or missing evidence, from a request-scoped recorder | Acceptance of the output: `platform-sealing` re-checks every byte (SL-INV-13); this service is not a trust anchor |
| The **self-check**: the output starts with the exact input bytes, then exactly one appended update | Re-extension (a PDF that already has a DSS is refused), B-LTA, any endpoint beyond `/v1/extend` and the management endpoints |
| Memory-only handling of tender documents, no content in telemetry, no dumps | Tenants, tenders or any business data; persistence of any kind |
| Limits (byte caps, a concurrency gate, a request deadline), startup validation, `platform_*` metrics, spans, JSON logs | Caller authentication: Istio mTLS and an `AuthorizationPolicy`; the metric and log standards (`platform-gincommon`, governance) |

**Guarantee:** a `200` is a complete B-LT PDF whose signed revision is byte-identical to the input, or the answer is an error and **nothing** is returned. An unreachable PKI is never reported as `revoked`, and a revoked certificate is never reported as an outage.

---

## Why this service exists

`platform-sealing` is a Go library and EU DSS is a Java library: no Go library writes PAdES-LT (`pdfsign` marks B-LT "not yet supported"), and writing it ourselves would mean signature-format code where a mistake produces PDFs that look valid and fail later. A small, separate service keeps three things apart:

- **One place for the JVM.** The Go library never depends on Java or on EU DSS's own REST shapes; the contract is `POST /v1/extend` and four error codes.
- **One place for the licence question.** EU DSS is LGPL-2.1; it is used unmodified, as separate JARs, and Legal approved that use (AUG-OQ-1, [`docs/legal/aug-oq-1-eu-dss-licence-brief.md`](docs/legal/aug-oq-1-eu-dss-licence-brief.md)).
- **One place for PKI egress.** Only this service reaches OCSP and CRL, only on allowlisted prefixes, over TLS pinned to one CA.

It also fixes what stock EU DSS 6.5.1 gets wrong: a revoked TSA leaf and stale OCSP are not detected, and a revoked intermediate shows only as "missing" for the leaf. The recorder decides these itself ([ARCHITECTURE.md](ARCHITECTURE.md#deciding-revoked-and-stale_evidence-lld-82)).

This is enforced structurally: `ArchitectureTest` fixes who may import whom and who may open connections; `NoTempFilesTest` and `NoDumpsTest` pin the data-handling rules; the image runs non-root on a read-only root with all capabilities dropped (`ImageE2ETest`); CI holds JaCoCo **≥ 90 %** on `extend`, `dss`, `pki` and `api`, with Checkstyle and SpotBugs blocking.

---

## API overview

One business endpoint on the API port (`AUGMENTER_PORT`, default 8080, plain HTTP behind the Istio sidecar), and the management endpoints on their own port (`AUGMENTER_MANAGEMENT_PORT`, default 9090).

### `POST /v1/extend`

| | |
|---|---|
| Request | `Content-Type: application/pdf`; the body is one PAdES-B-T PDF with exactly one signature, a signature timestamp and no DSS |
| Success | `200`, `Content-Type: application/pdf`; the same PDF followed by one incremental update (catalog with `/DSS`, the DSS dictionary, the VRI) |
| Failure | a status below and `Content-Type: application/json`: `{"code": "...", "chain": "signer"\|"tsa" (revoked only), "message": "..."}` |

| `code` | HTTP | When | `platform-sealing` maps it to |
|---|---|---|---|
| `bad_input` | 400, 413 | Not a PDF or the wrong content type; unparseable; not exactly one signature; no signature timestamp; a DSS already present; **a signer or timestamp certificate that does not chain to the Platform Root** (reason `bad_pdf`); a body not received within the request deadline; over `AUGMENTER_MAX_PDF_BYTES` (413) | `ErrSealingUnavailable`, `augment_invalid` |
| `revoked` | 422 | A certificate of the signer chain (`chain: signer`) or the TSA chain (`chain: tsa`) is revoked or `unknown` | `cert_revoked` (`ErrSealingUnavailable` or `ErrTimestampUnavailable`) |
| `evidence_unavailable` | 503 | OCSP or CRL missing, stale (`producedAt < T − 60 s`), **an end-entity certificate evidenced only by a CRL (refused as `stale_evidence`)**, refused by the allowlist, unreachable, a TLS failure, an invalid or unreadable response | `ErrRevocationUnavailable`, `revocation_unavailable` |
| `unavailable` | 503, 500 | No concurrency slot, shutting down, the request deadline passed, a self-check failure or an unexpected error | retried once, then `augmenter_unavailable` |

A 4xx is never retried by the caller; a 5xx is retried once. The `message` is short fixed English text and never contains document content.

```sh
curl -sS -X POST http://localhost:38080/v1/extend \
  -H 'Content-Type: application/pdf' --data-binary @bt.pdf -o lt.pdf -w '%{http_code}\n'
```

### Management endpoints (management port)

| Path | Purpose |
|---|---|
| `GET /healthz` | Liveness: `200 {"status":"UP"}` |
| `GET /readyz` | Readiness: `200` when up; `503 {"status":"DOWN"}` while starting and from the moment shutdown begins |
| `GET /metrics` | Prometheus scrape, `*_max` series removed |

These are never served on the API port, and the API port serves nothing but `/v1/extend`.

---

## Input validation

Every refusal happens **before** EU DSS extends anything, and returns a `4xx` with a bounded `reason` in the log and the metrics. Nothing is half-done.

| Rule | Enforcement |
|---|---|
| The content type is `application/pdf` | `ExtendController`; else `400 bad_input`, `bad_pdf` |
| The body is within the limit, even when the header lies | `AUGMENTER_MAX_PDF_BYTES` checked against `Content-Length`, then `BodyReader` with a hard cap while reading; else `413`, `too_large` |
| A concurrency slot is free within `AUGMENTER_QUEUE_WAIT`, and the worker pool (sized `AUGMENTER_MAX_CONCURRENT`, no queue, so abandoned workers still count) has a thread | `ConcurrencyGate` and a bounded `ThreadPoolExecutor`; else `503 unavailable`, `busy` |
| The PDF parses | `ShapeChecker` (EU DSS); else `400`, `bad_pdf` |
| Exactly one signature | `ShapeChecker`; else `400`, `signature_count` |
| The signature is B-T: it carries a signature timestamp token | `ShapeChecker`; else `400`, `no_timestamp` |
| There is no DSS yet | `ShapeChecker`; else `400`, `dss_present` (re-extension is not part of v1) |
| Only chains to the Platform Root are extended | `ShapeChecker` builds a PKIX path (no revocation, at the timestamp's time) from every end-entity certificate to `AUGMENTER_TRUST_ROOTS_FILE`: an untrusted chain is `400 bad_input`; the trusted source holds only the Root; `setCheckRevocationForUntrustedChains(false)` |
| Evidence is fetched only from allowlisted URLs | `AllowlistDataLoader` checks scheme, host and path prefix against `AUGMENTER_PKI_URL_PREFIXES`; AIA fetching is off; else `evidence_unavailable`, `url_not_allowed` |
| PKI responses are bounded | OCSP 64 KiB, CRL `AUGMENTER_MAX_CRL_BYTES`; redirects are never followed |
| The output is checked, not assumed | `SelfCheck`: the input is a byte prefix of the output and exactly one update follows; else `500 unavailable`, `self_check_failed` |
| Configuration is complete and consistent | `SettingsLoader` stops startup (see [Environment variables](#environment-variables)) |
| Metric labels cannot explode | `outcome`, `code` and one of fifteen reasons: never a tenant, document or certificate identifier |

---

## Architecture

```
platform-sealing  --POST /v1/extend (Istio mTLS)-->  api  -->  extend  -->  dss  -->  EU DSS 6.5.1
 (Tender Service)                                     |  limits              |           |
                                                      |                      +-----------+--> pki  --HTTPS-->  OpenBao PKI
                                                      +--> observability <---------------------+            (OCSP, Root CRL)
```

Full diagrams (layer model, package graph, the extend sequence, the error-mapping flow, deployment) are in [ARCHITECTURE.md](ARCHITECTURE.md).

### Dependency rules

- `api` admits, answers and logs; `extend` decides; `dss` wraps EU DSS; `pki` fetches evidence; `observability` records; `config` builds all of them once at startup from one validated `Settings`.
- **Only `pki/` opens outbound connections**, on the JDK `HttpClient`, and it refuses any URL outside the allowlist. EU DSS's own Apache-based loaders and AIA fetching are not on the path.
- **EU DSS is unmodified**, as separate JARs through the `dss-bom`. The service adds nothing to the PDF that EU DSS does not write; an EU DSS upgrade is a contract-sensitive change (LLD §17.3).
- `ArchitectureTest` (ArchUnit, test scope) fails the build on an import between packages that the graph does not allow, on a network class outside `pki/`, on a `createTemp*` call, on console output and on a second logging framework. Dependencies are limited to what LLD §3.1 lists; anything else needs approval.

### Runtime components

| Component | Role |
|---|---|
| `ExtendController` | Admission (type, size, slot), bounded read, the answer, the log line and metrics |
| `ConcurrencyGate`, `BodyReader`, `ReadinessGate` | At most `AUGMENTER_MAX_CONCURRENT` requests; a hard byte cap; readiness that turns false first on shutdown |
| `ExtendService` | Runs one extension on a bounded worker pool within what is left of `AUGMENTER_REQUEST_DEADLINE` (queue wait, upload and extension share it; the PKI fetches read the same budget through `limits/RequestBudget`); the `augmenter.extend` span |
| `ShapeChecker`, `SelfCheck` | The input shape rules; the output prefix and one-update rule |
| `DssServiceFactory`, `DssExtender` | One `PAdESService` per process (PDFBox, a `TSPSource` that always throws); `PAdES_BASELINE_LT` with the VRI dictionary |
| `EvidenceRecorder`, `RecordingSources`, `CapturingAlert` | Request-scoped record of every OCSP status, `producedAt` and CRL serial; the verdict `revoked` or `stale_evidence` |
| `AllowlistDataLoader`, `CrlCache` | The only network code; a bounded CRL cache held until `nextUpdate` |
| `AugmentMetrics`, `PkiMetrics`, `Spans`, `IdentityLogFields` | `platform_*` metrics, spans, the Standard's log fields |

### Sibling services and libraries

| | Relationship |
|---|---|
| `platform-sealing` | The caller and the contract owner: its LLD §7.5 fixes what this service must produce, and it re-checks every output |
| `platform-gincommon` | Not a code dependency (Java): its `metricslint`, registry and log-field conventions are the reference the conformance checks run against |
| OpenBao PKI | Where evidence comes from: unauthenticated OCSP and CRL endpoints; this service holds no OpenBao token |

---

## Integrating a caller

The caller today is `platform-sealing`; this section is for whoever deploys or tests against the service.

### 1. Prerequisites

- Platform has deployed the chart ([Deployment](#deployment)) with your service account in `callers`, so the Istio `AuthorizationPolicy` allows `POST /v1/extend`.
- Your `AUGMENTER_URL` is `http://platform-pades-augmenter.<namespace>.svc.cluster.local:8080/v1/extend`: plain HTTP at the application, Istio mTLS on the wire (LLD §14.2).
- `SEALING_MAX_PDF_BYTES` is **not above** `AUGMENTER_MAX_PDF_BYTES` (the chart deploys 20 MiB): a PDF the library accepted but this service refuses as too large returns `413 bad_input`, which the library reports as `augment_invalid`, a defect rather than caller input.

### 2. Wiring `platform-sealing`

```sh
AUGMENTER_URL=http://platform-pades-augmenter.platform.svc.cluster.local:8080/v1/extend
AUGMENTER_MESH_MTLS=true          # plain HTTP to the sidecar, which does the mTLS
AUGMENTER_TIMEOUT=3s              # the per-call budget this service's deadline is below
AUGMENTER_RETRIES=1
AUGMENTER_MAX_PDF_BYTES=20971520  # the same as this service's limit
```

### 3. Calling it directly

```sh
curl -sS -X POST "$AUGMENTER_URL" -H 'Content-Type: application/pdf' --data-binary @bt.pdf -o lt.pdf -w '%{http_code}\n'
# 200 -> lt.pdf is B-LT. Anything else -> a JSON error body in lt.pdf: {"code":"revoked","chain":"signer","message":"..."}
```

### 4. Handling errors

| You see | Meaning | Do |
|---|---|---|
| `422 revoked` | A Platform certificate is revoked | Stop. A Platform Security incident; no retry helps |
| `503 evidence_unavailable` | The PKI is unreachable, or the evidence is stale | Retry once (fetches fresh evidence); alert if it persists |
| `503` or `500 unavailable` | Busy, draining or a defect | Retry once, possibly on another pod |
| `400` or `413 bad_input` | The PDF or the request is wrong | Do not retry; for `platform-sealing` it is a defect (it only sends PDFs it verified) |

Never trust the answer: check that the signed revision is byte-identical and that exactly one DSS-only update follows (`platform-sealing` §7.5.4 does).

### 5. Testing your service

Run it locally with the compose stack ([Local stack](#local-stack)) and `scripts/make-bt.sh`, which makes a B-T PDF under the stack's PKI with `platform-sealing`'s `mkbt`, extends it and has `SealPDF` re-verify the result. For unit tests of a caller, `platform-sealing`'s `pkg/sealtest` has a fake augmenter that answers 422 `revoked`, 503 `evidence_unavailable` and 400 `bad_input`.

---

## Development

### Prerequisites

- **Java 21** and the Maven Wrapper (`./mvnw`). With no local JDK, run Maven in Docker (below).
- **Docker** for the image, the end-to-end tests and the compose stack. Linux for `NoTempFilesTest` (it skips elsewhere).
- **Go** on the host and a checkout of `platform-sealing` next to this repository, only for the compose stack's PKI and `scripts/make-bt.sh`.
- Access to the private `platform-gincommon` module for `scripts/conformance-metrics.sh` (`metricslint`).

### Common commands

```sh
./mvnw verify                          # build, unit, integration and contract tests, JaCoCo gate, Checkstyle, SpotBugs, SBOM
./mvnw -Pe2e test                      # end to end on the built image (needs docker build -t platform-pades-augmenter:dev .)
./mvnw -Pdependency-scan verify        # OWASP Dependency-Check (needs NVD_API_KEY; blocks at CVSS 7)
./mvnw -Plicense-check -DskipTests verify   # licence allowlist
bash scripts/docs-check.sh             # diagrams embedded byte for byte in ARCHITECTURE.md
scripts/conformance-metrics.sh         # metricslint on the scrape written by ./mvnw verify (LLD 12.6, check 1)
IMAGE=platform-pades-augmenter:dev scripts/conformance-spans.sh   # spans on the built image (check 3)
docker build -t platform-pades-augmenter:dev .
```

Without a local JDK, `scripts/mvn.sh` runs the same Maven command in the `eclipse-temurin:21-jdk` container: `scripts/mvn.sh -B -ntp verify`.

`scripts/install-hooks.sh` installs the git hooks (`.githooks/`): pre-commit (content guard, workflow and shell checks, `docs-check`, and Checkstyle and SpotBugs when Java is staged) and pre-push (the tests and a Trivy scan of the dependency manifests). Skip once with `--no-verify`.

The e2e tests need the Docker socket: add `--group-add 0 -v /var/run/docker.sock:/var/run/docker.sock -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal -e DOCKER_HOST=unix:///var/run/docker.sock` and `-Pe2e`.

### Running a single test

```sh
./mvnw -Dtest=FrozenEvidenceTest test
./mvnw -Dtest=ArchitectureTest -Djacoco.skip=true test
```

### Developer tools

| Tool | Command | Purpose |
|---|---|---|
| Local stack | `scripts/compose-up.sh` | The image next to a test PKI, run like a pod; waits for `/readyz` |
| `scripts/make-bt.sh` | `scripts/make-bt.sh` | A B-T PDF under the stack's PKI (`platform-sealing`'s `mkbt`), extended through the stack into `.run/out/lt.pdf` |
| Load test | `loadtest/run.sh` | The Phase 5 harness (`mkpdf.py`, `load.py`); results in [`docs/loadtest/baseline.md`](docs/loadtest/baseline.md) |
| Acrobat check | [`docs/manual/acrobat-ltv-check.md`](docs/manual/acrobat-ltv-check.md) | Manual LTV check of an output in a PDF reader |

### Local stack

`scripts/compose-up.sh` starts the image built from this repository next to a test PKI (`pkisrv`, built from the sibling `platform-sealing` repository). The augmenter runs like a pod: read-only root, `/tmp` in memory, no capabilities, 3 GiB. Host ports: API 38080, management 39090, PKI 38081 (`API_PORT`, `MGMT_PORT`, `PKI_PORT` override them). Stop with `docker compose down -v`. Run `scripts/make-bt.sh` after each start: the PKI is new every time. This is not the full `platform-sealing` stack (that has OpenBao and a timestamp authority and lives in `platform-sealing/docker-compose.yaml`).

---

## Testing

### Canonical tests (do not break)

- **`ArchitectureTest`**: the package graph, outbound connections only in `pki/`, no temp files, no console output.
- **`FrozenEvidenceTest`** (contract): the output against observed EU DSS evidence, ignoring only the second `/ID` element and the `/Certs` order. A diff here is a contract change (LLD §17.3).
- **`EuDssValidatorInteropTest`**: the output is read by the EU DSS validator as PAdES-B-LT.
- **`SelfCheckTest`, `ShapeAndSelfCheckFuzzTest`**: the byte-prefix and one-update rules; malformed and truncated input end in a clean refusal.
- **`ExtendServiceTest`, `ExtendControllerTest`**: the verdict mapping, the deadline, admission and the statuses.
- **`AllowlistDataLoaderTest`, `CrlCacheTest`, `TlsIntegrationTest`**: URL refusal, bounds, retries, the pinned CA, the bounded cache.
- **`NoTempFilesTest`, `NoDumpsTest`, `NoContentLoggingTest`**: the data-handling rules, in child JVMs where needed.
- **`MetricsContractTest`, `LogConformanceTest`**: the scrape and the log fields against the Standard.
- **`SettingsLoaderTest`, `LimitsTest`**: every fail-fast rule; the gate and the byte cap.
- **`ImageE2ETest`** (`@Tag("e2e")`): the built image, non-root on a read-only root: success, revoked signer, revoked TSA, OCSP down, stale OCSP, bad input and 413, already extended, management endpoints, hardening, no content in logs, busy.

### Coverage

`./mvnw verify` fails below **90 %** JaCoCo coverage on `extend`, `dss`, `pki` and `api`. The e2e tests are excluded from the default build (`excludedGroups=e2e`) and run in the `e2e` profile and the `e2e` CI job. Do not lower the threshold in `pom.xml`.

---

## Environment variables

Read once at startup by `SettingsLoader`. A missing or unparseable value stops the process before the ports open and the pod never becomes ready. Errors name the setting, never its value.

| Variable | Default | Purpose |
|---|---|---|
| `OBSERVABILITY_DOMAIN` | **required** | Identity: the Observability Standard's domain vocabulary |
| `APP_ENV` or `ENVIRONMENT` | **required** | Identity: `environment` (same precedence as `platform-gincommon`) |
| `OTEL_SERVICE_NAME` or `APP_NAME` | **required** | Identity: `service` |
| `AUGMENTER_PORT` | `8080` | API port, plain HTTP behind the Istio sidecar |
| `AUGMENTER_MANAGEMENT_PORT` | `9090` | `/healthz`, `/readyz`, `/metrics` |
| `AUGMENTER_TRUST_ROOTS_FILE` | **required** | Platform Root CA PEM: only self-signed CA certificates |
| `AUGMENTER_TRUST_INTERMEDIATES_FILE` | **required** | Sealing and TSA Intermediate PEMs: no self-signed certificate |
| `AUGMENTER_PKI_ALLOW_PLAIN_HTTP` | `false` | Local stacks and tests only (`docker-compose.yaml` sets it for its test PKI): accepts `http://` PKI prefixes. Never set in the chart |
| `AUGMENTER_PKI_URL_PREFIXES` | **required** | Comma-separated allowed OCSP and CRL URL prefixes, absolute `https` (plain `http` is refused unless `AUGMENTER_PKI_ALLOW_PLAIN_HTTP=true`) |
| `AUGMENTER_PKI_CA_FILE` | **required** | OpenBao's server CA (PEM), the same file `platform-sealing` reads as `OPENBAO_CA_FILE`; the only trust for PKI TLS |
| `AUGMENTER_PKI_TIMEOUT` | `800ms` | Read timeout per PKI call (connect 500 ms; one retry on a connection error or 5xx) |
| `AUGMENTER_MAX_PDF_BYTES` | `20971520` (20 MiB) | Request limit, at most 1 GiB. Keep `SEALING_MAX_PDF_BYTES` equal. Startup fails unless `max PDF x 5 x AUGMENTER_MAX_CONCURRENT + AUGMENTER_MAX_CRL_BYTES x AUGMENTER_CRL_CACHE_ENTRIES` fits the heap: the defaults need about 720 MiB |
| `AUGMENTER_MAX_CRL_BYTES` | `10485760` | CRL response limit |
| `AUGMENTER_CRL_CACHE_ENTRIES` | `32` | CRL cache bound |
| `AUGMENTER_MAX_CONCURRENT` | `4` | Slots per pod, the load-test proposal (see [Observability and sizing](#observability)) |
| `AUGMENTER_QUEUE_WAIT` | `200ms` | Wait for a slot before `503 unavailable` |
| `AUGMENTER_REQUEST_DEADLINE` | `2500ms` | Server-side cap per request; must be positive and below the caller's 3 s |
| `AUGMENTER_HTTP_PROXY` | empty | Egress proxy for PKI calls |

Durations use `1500ms` / `2s` syntax. The image sets the JVM flags (`-Xmx2g`, `-XX:+UseG1GC`, `-XX:+ExitOnOutOfMemoryError`, no heap or core dumps, `-XX:+DisableAttachMechanism`, `-XX:-UsePerfData`, no `hs_err` file, `-Djava.io.tmpdir=/tmp`), the OpenTelemetry agent variables (header capture and the logback appender pinned off) and Tomcat's `connection-timeout` of 5 s; do not override them in the Deployment.

---

## Security

| Topic | Guidance |
|---|---|
| **Keys** | None. The service holds no private key and cannot sign; it only adds public evidence (AUG-P1) |
| **Tender documents** | Customer content, held in memory for one request. No disk, no temp files, no cache; no body in a log, trace, metric or error body; heap and core dumps disabled (`NoTempFilesTest`, `NoDumpsTest`, `NoContentLoggingTest`) |
| **The output is not a trust anchor** | The caller re-checks it. The service still checks the signed revision is untouched before answering (AUG-P2) |
| **Network egress** | Only `pki/`, only allowlisted URL prefixes, TLS verified against `AUGMENTER_PKI_CA_FILE` (the system trust store is never used), redirects refused, AIA fetching off, no OpenBao token. NetworkPolicy and Istio `Sidecar` `REGISTRY_ONLY` back it up |
| **Callers** | Istio STRICT mTLS and an `AuthorizationPolicy` for the adopters' service accounts only; the application does not check caller identity itself. If Istio is ever removed, in-app TLS with a SPIFFE or SAN check becomes mandatory first |
| **Untrusted input** | Byte caps before parsing, one signature only, a concurrency gate, a request deadline, `-XX:+ExitOnOutOfMemoryError`, fuzzing of the shape and self-check |
| **Fail closed** | No evidence, no B-LT; no fallback from OCSP to CRL for leaves; a revoked certificate is a refusal, not a warning |
| **Container** | Distroless, non-root, read-only root filesystem, all capabilities dropped, in-memory `/tmp`; both base images are pinned by digest and the OpenTelemetry agent by version and SHA-256 |
| **Dependencies** | Only the LLD §3.1 modules; OWASP Dependency-Check (blocking at CVSS 7), the licence allowlist, Trivy on the image (HIGH and CRITICAL block), CycloneDX SBOMs; actions pinned to commit SHAs; the image is rebuilt weekly |
| **Reporting** | Vulnerability reporting and the trust model: [SECURITY.md](SECURITY.md) |

---

## Observability

### Metrics

On the management port at `/metrics`. Names are chosen so the exported Prometheus names match the Observability Standard.

| Metric | Labels | Meaning |
|---|---|---|
| `platform_pades_augment_requests_total` | `outcome` (`success`, `failure`, `error`), `code`, `reason` | One per request; `code` and `reason` are `none` on success |
| `platform_pades_augment_duration_seconds` | `outcome` | Request wall time, the Standard's buckets |
| `platform_pades_augment_inflight` | none | Requests holding a slot |
| `platform_pades_augment_crl_cache_entries` | none | Cached CRLs |
| `platform_dependency_request_seconds` | `dependency` (`ocsp`, `crl`), `operation`, `outcome` | PKI call latency |
| `platform_http_*` | the Standard's labels | HTTP server metrics, as `platform-gincommon` emits them |

The `platform_pades_augment_*` entries are **proposed** until governance ratifies them; the generated inventory is [`docs/observability/metric-registry.md`](docs/observability/metric-registry.md).

Suggested alerts (LLD §12.4): `evidence_unavailable` above 20 % over 5 minutes; any `code="revoked"` (a Platform certificate is revoked: a security incident); any `reason="self_check_failed"` (a defect or an EU DSS behaviour change); `inflight` at `AUGMENTER_MAX_CONCURRENT` for 5 minutes. Proposed SLO: 99.9 % availability and p95 ≤ 1 s.

**Sizing (partly applied).** Applied: 4 slots and a 20 MiB limit are the defaults and the chart's values, and startup fails if the worst case does not fit the heap. Not applied (waiting for the DEV load run): the proposed 2 CPU / 2 GiB requests (the chart asks 500m / 2560Mi, limit 3 GiB, no CPU limit). The local baseline ([`docs/loadtest/baseline.md`](docs/loadtest/baseline.md)) supports `AUGMENTER_MAX_CONCURRENT=4`, requests 2 CPU and 2 GiB, a 3 GiB limit, `-Xmx2g` and HPA on CPU: about 4 requests per second per pod for 5 MB PDFs, and at 8 to 16 workers on 20 MB PDFs the heap reaches its cap. It is a single-machine measurement with a near-zero PKI latency; Platform applies the sizing after the DEV load run.

### Tracing and logs

The OpenTelemetry Java agent exports spans only. The agent owns the server span (`POST /*`); the service adds `augmenter.extend` as its child, with `augmenter.ocsp` and `augmenter.crl` under it. Attributes are `outcome`, `code`, `reason` and sizes: never document content or certificate subjects. Logs are one JSON object per line with `ts`, `level`, `msg`, `domain`, `service`, `environment`, `trace_id`, `span_id`, and for each request the request id, outcome, `code`, `reason`, sizes and duration (and, for `revoked`, the certificate's serial and issuer). No request or response body is ever logged.

Three conformance checks block CI: `scripts/conformance-metrics.sh` (`metricslint` on the scrape), `LogConformanceTest` (log fields) and `scripts/conformance-spans.sh` (spans on the built image).

---

## Deployment

The Helm chart is `deploy/helm/platform-pades-augmenter`: Deployment, Service, ServiceAccount, PodDisruptionBudget, HPA, NetworkPolicy, ServiceMonitor, PrometheusRule and the Istio resources (`PeerAuthentication`, `AuthorizationPolicy`, `Sidecar`, `DestinationRule`, `ServiceEntry`). Every environment-specific value is in `values.yaml` or `values-<env>.yaml` (`dev`, `staging`, `prod`); required values fail the render. `deploy/monitoring/` holds the alert, SLO and adapter rules and the dashboard; `scripts/chart-check.sh` asserts the rendered mesh, network and pod rules. `deploy/monitoring/` holds the flat alert rules, the SLO recording and burn-rate rules, the prometheus-adapter rule for the HPA's in-flight metric and a Grafana dashboard.

| Value | Purpose |
|---|---|
| `image.repository`, `image.tag` | **Required**; set by the release pipeline |
| `identity.domain`, `identity.environment` | **Required**; the Standard's identity |
| `config.trustRootsConfigMap`, `config.trustIntermediatesConfigMap`, `config.pkiCaConfigMap` | **Required**; the Platform-managed ConfigMaps shared with `platform-sealing` (keys `roots.pem`, `intermediates.pem`, `ca.pem`) |
| `config.pkiUrlPrefixes` | **Required**; the OpenBao OCSP and CRL prefixes |
| `config.maxPdfBytes`, `config.maxConcurrent`, `config.requestDeadline` | Limits; the chart deploys 20 MiB |
| `callers` | Namespaces and service accounts allowed to `POST /v1/extend` |
| `resources`, `autoscaling`, `replicas` | Sizing: at least 2 replicas in UAT and PROD (1 in DEV); no CPU limit by default (LLD §14.1) |

`helm lint` and `kubeconform` run in CI. Istio and ServiceMonitor CRD schemas are not validated (none are bundled). Runbooks: LLD §14.3 (`evidence_unavailable` spike, `revoked`, trust root rotation, EU DSS upgrade).

---

## Releases

### What is deployed

This is a service: a release is a **git tag** that produces a container image, and Platform deploys it.

| Artefact | Where | Purpose |
|---|---|---|
| Container image `platform-pades-augmenter` | built from the `Dockerfile` and scanned in CI | What Platform deploys |
| CycloneDX SBOMs (Maven and image) | attached to the GitHub Release | Compliance and audit |
| GitHub Release | created by `release.yml` from the CHANGELOG section | Release notes |

`release.yml` pushes the image after the gates pass (`publish-image.yml`): `ghcr.io/bcbp-solutions-fzc-llc/platform-pades-augmenter:vX.Y.Z` and `:X.Y.Z` (never overwritten) and `:latest` (moved only by a stable release that is the highest version). Deploy a version, not `latest`. AWS ECR replaces GHCR later by changing the registry setting and login step in that workflow. Deploying is Platform's step.

### Versioning

SemVer for the image and the API ([VERSIONING.md](VERSIONING.md)); history in [CHANGELOG.md](CHANGELOG.md). `/v1/extend` is stable from `v1.0.0`. A change to the request, response or error codes is a **new path version** (`/v2/extend`) served alongside `/v1` until `platform-sealing` has moved. An EU DSS upgrade is a contract-sensitive change: the frozen-evidence tests run first, a change in the appended objects is diffed against `platform-sealing` §7.5.2, both LLDs are updated, and the two sides release together.

| Version | Status |
|---|---|
| `v1.0.0` | Prepared 2026-12-12, awaiting the maintainer's tag |

### Cutting a release

1. Make sure `main` is green (`./mvnw verify`, the e2e job and the conformance checks).
2. Add a `## [X.Y.Z]` section to `CHANGELOG.md` (move the Unreleased entries) and commit it.
3. Tag the commit on `main`: `git tag vX.Y.Z && git push origin vX.Y.Z`. A pre-release tag such as `vX.Y.Z-rc.1` may use its base version's CHANGELOG section.
4. `release.yml` verifies that the tag points at HEAD and is reachable from `origin/main`, that the CHANGELOG has a section, then runs the same gates as CI at the tag and creates the GitHub Release with the SBOMs.

---

## CI

Seven workflow files, shaped like `platform-sealing`'s; shell logic lives in `.github/scripts/`; every action is pinned to a full commit SHA.

- **`ci.yml`**: orchestrator (push and PR to `main`, skipping Markdown- and `docs/`-only commits): `validate-test` ∥ `validate-quality` ∥ `validate-dependencies`; then `validate-image`; then a PR summary comment. A weekly run (Monday 03:00) rebuilds on the patched base image; a nightly run (02:30) runs the dependency scan alone.
- **`validate-test.yml`** (reusable): `./mvnw verify` with the JaCoCo gate and the SBOM, the metrics conformance check, and the `e2e` job on the built image.
- **`validate-quality.yml`** (reusable): the HTML-escape guard, Checkstyle and SpotBugs, `docs-check`, the licence allowlist, and Helm lint, `kubeconform` and `scripts/chart-check.sh` (assertions on the rendered Sidecar, NetworkPolicy, OTLP and pod hardening).
- **`validate-dependencies.yml`** (reusable): OWASP Dependency-Check, blocking at CVSS 7, with the NVD data cached.
- **`validate-image.yml`** (reusable): builds the image (`--pull`), Trivy (HIGH and CRITICAL block, SARIF, CycloneDX SBOM) and the span conformance check.
- **`changelog-check.yml`**: PRs touching `src/main`, `pom.xml`, the `Dockerfile` or `deploy/` must update `CHANGELOG.md`.
- **`release.yml`** (`v*` tags or manual): `verify` → the CI gates at the tag → `GitHub Release`.

**Repository secrets.** `GO_PRIVATE_TOKEN` (reads `platform-gincommon` for `metricslint`) and `CI_REPO_READ_TOKEN` (optional; checkouts fall back to `github.token`) are the **same secrets, with the same names, that `platform-sealing` uses**: if they are organisation secrets, this repository only needs access to them. The one extra is `NVD_API_KEY` (the dependency scan fails fast without it); `platform-sealing` has no equivalent because it is a Go library. CI has **not run on GitHub yet**.

---

## Platform dependencies

### 1. Callers (services → this service)

| Service | Use | State |
|---|---|---|
| Tender Service, through `platform-sealing` | Every PDF seal is extended here before it is returned | Not adopted yet: `platform-sealing` is not tagged and Tender has not adopted it |

### 2. Sibling libraries and services

| | Relationship |
|---|---|
| `platform-sealing` | Contract owner and caller; its e2e suite runs against this image |
| `platform-gincommon` | The reference for metric, log and span conformance (`metricslint`, the registry) |

### 3. Infrastructure dependencies

| Dependency | Used for | If it is unavailable |
|---|---|---|
| OpenBao PKI OCSP | Fresh evidence for the signer and TSA leaves | One retry, then `503 evidence_unavailable`; no PDF seal at the caller |
| OpenBao PKI Root CRL | Evidence for the intermediates | Served from the cache until `nextUpdate`; then `evidence_unavailable` |
| Istio (sidecar, mTLS, `AuthorizationPolicy`) | Caller authentication and encryption | The service must not be exposed without it |
| ConfigMaps (trust roots, intermediates, OpenBao CA) | Trust material | Startup fails; a stale CA gives `pki_tls` |
| OpenTelemetry collector, Prometheus | Spans and metrics | None for requests |

The degradation matrix is in [ARCHITECTURE.md](ARCHITECTURE.md#failure-domains).

---

## Out of scope

| Concern | Where it lives |
|---|---|
| Signing, keys, key rotation, timestamps | `platform-sealing`, OpenBao, the TSA |
| Issuing and revoking certificates, running OCSP and the Root CRL | Platform PKI (OpenBao) |
| Verifying that a signature is valid | `platform-sealing` (`VerifyPDF`); this service checks shape and evidence only |
| B-LTA (archive timestamps), re-extending an extended PDF | Not in v1 |
| Tenants, tenders, storage, events | The adopter |
| Caller authentication and encryption in transit | Istio |
| The metric and log standards | `platform-gincommon` and Observability governance |

Keeping scope to **extension** keeps the service small enough to audit and safe to upgrade without business-logic risk.

---

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) for setup, where code belongs, how to change the service and how a release is cut. The rules: small one-concern commits with their tests in the same commit; the LLDs win until code lands, and where the code must differ, the difference goes in [`docs/delta/lld-delta-report.md`](docs/delta/lld-delta-report.md); no new dependency without approval (LLD §3.1); tender documents are never logged, written to disk or put in a heap dump; never touch the signed revision. The PR template carries the checklist.

| Document | Description |
|---|---|
| [ARCHITECTURE.md](ARCHITECTURE.md) | Layer model, flow diagrams, invariants, failure domains, testing |
| [`docs/lld/platform-pades-augmenter-lld.md`](docs/lld/platform-pades-augmenter-lld.md) | Low-level design |
| [`docs/delta/lld-delta-report.md`](docs/delta/lld-delta-report.md) | Where the code departs from the LLD, sizing, and the `platform-sealing` edits |
| [`docs/lld/platform-pades-augmenter-implementation-prompt.md`](docs/lld/platform-pades-augmenter-implementation-prompt.md) | The build plan and its rules |
| [`docs/loadtest/baseline.md`](docs/loadtest/baseline.md) | Phase 5 load results and the sizing proposal |
| [`docs/observability/metric-registry.md`](docs/observability/metric-registry.md) | Generated metric inventory |
| [`docs/legal/aug-oq-1-eu-dss-licence-brief.md`](docs/legal/aug-oq-1-eu-dss-licence-brief.md) | The EU DSS licence question for Legal |
| [`docs/spikes/`](docs/spikes) | The AUG-R-1 spike: what EU DSS writes |
| [`docs/manual/acrobat-ltv-check.md`](docs/manual/acrobat-ltv-check.md) | Manual check of an output in a PDF reader |
| [VERSIONING.md](VERSIONING.md) | SemVer rules, what counts as the contract, the EU DSS rule, the compatibility matrix, the release process |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Setup, layout, data-handling rules, how to change the service, checklist, release |
| [CHANGELOG.md](CHANGELOG.md) | Per-version changes |
| [SECURITY.md](SECURITY.md) | Vulnerability reporting and the trust model |
| [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) | Third-party licences, with the LGPL-2.1 text for EU DSS |

---

## License / ownership

BCBP Solutions FZC LLC: internal platform service. Not for external distribution.
