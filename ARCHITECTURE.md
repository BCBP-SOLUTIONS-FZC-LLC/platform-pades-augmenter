# Architecture

This document describes the internal structure, dependency rules and runtime flows of `platform-pades-augmenter`.

`platform-pades-augmenter` is a **stateless Java 21 service** (Spring Boot 4.2.0, EU DSS 6.5.1, distroless image, 1.0.0, prepared for tagging as v1.0.0) that takes a PDF which `platform-sealing` has already signed and timestamped at **PAdES-B-T** and returns it extended to **PAdES-B-LT**: one incremental update that adds a Document Security Store (DSS) with the certificates and the OCSP and CRL evidence a verifier needs offline. It exposes one business endpoint, `POST /v1/extend`, plus health, readiness and metrics on a separate management port. It is a deployed service (unlike `platform-sealing`, which is a library): Platform runs it behind an Istio sidecar, and the only caller today is `platform-sealing` inside the Tender Service.

The design is `docs/lld/platform-pades-augmenter-lld.md` (rev 0.8, partly applied). The contract it serves is `platform-sealing` §1.10 and §7.5 (the sealing LLD wins where the two disagree). Where code and LLD differ, the difference is listed in `docs/delta/lld-delta-report.md` (D1 to D27); once code lands, code and tests win. Diagrams come from `docs/architecture/mermaid/*.mmd` and are embedded byte for byte; `scripts/docs-check.sh` (run in the quality gate) fails on drift.

**Does not own:** any key material or signing (`platform-sealing` signs; this service holds no private key and cannot sign, AUG-P1); timestamps (no TSA egress; a request that would need one fails as a defect); acceptance of the output (`platform-sealing` re-checks every byte, SL-INV-13: this service is not a trust anchor); tenants, tenders or any business data; persistence of any kind (no database, object store, document cache or temp file); the PKI itself (OpenBao PKI, run by Platform); the OCSP and CRL endpoints; B-LTA, re-extension of an already extended PDF, and any endpoint beyond `POST /v1/extend` and the management endpoints (out of scope by design); caller authentication (Istio mTLS and `AuthorizationPolicy`, §10.4 of the LLD); the metric and log standards themselves (`platform-gincommon` and Observability governance).

---

## Status of this version

| Area | State |
|---|---|
| `POST /v1/extend`: admit, bounded read, shape check, DSS extension, evidence verdict, self-check | Implemented |
| EU DSS wiring: `PAdESService`, certificate verifier, allowlisted data loader, CRL cache, request-scoped evidence recorder | Implemented |
| Error mapping by `code` (`revoked`, `evidence_unavailable`, `bad_input`, `unavailable`) | Implemented |
| Limits: concurrency gate, byte caps, request deadline, readiness gate and drain | Implemented |
| Observability: Standard bucket presets, `platform_*` metrics, JSON logs with the Standard's field names, spans `augmenter.extend`, `augmenter.ocsp`, `augmenter.crl` | Implemented. The `platform_pades_augment_*` metrics are **proposed** until governance ratifies them |
| Image (distroless, non-root, read-only root, no dumps) and Helm chart with Istio objects, NetworkPolicy, HPA, PDB, ServiceAccount, ServiceMonitor, PrometheusRule and `deploy/monitoring/` (alerts, SLO rules, adapter rule, dashboard); `scripts/chart-check.sh` asserts the rendered rules | Implemented. Only part of the chart has been schema-validated; nothing is deployed yet |
| Contract tests against `platform-sealing`'s fixtures, frozen evidence, DSS validator interop, fuzz, load baseline, e2e on the built image | Implemented. The load baseline is local only; the DEV run waits for deployment |
| CI: tests, coverage, static analysis, licence, OWASP, Trivy, SBOM, conformance, e2e, release | Written (mirrors `platform-sealing`); **has not run on GitHub yet**. OWASP needs the `NVD_API_KEY` secret |
| EU DSS licence position (LGPL-2.1, used unmodified as separate JARs) | **Closed (AUG-OQ-1): approved by Legal, no further obligations** (2026-12-11); `THIRD-PARTY-NOTICES.md` carries the LGPL-2.1 text |
| Production sizing | **Proposal only** (`docs/loadtest/baseline.md`): Platform applies it; Tender's peak rate and PDF size distribution are still unknown |

---

## Layer model

The service is organised so that the code that touches the network is one package, the code that touches EU DSS is one package, and the HTTP edge knows nothing about PDFs. Requests flow inward from `api/` to `extend/` to `dss/`; EU DSS then calls out through `pki/`, the only place that opens a connection.

> Source: [`docs/architecture/mermaid/layer-model.mmd`](docs/architecture/mermaid/layer-model.mmd)

```mermaid
graph TD
    subgraph edge["Edge  -  api/  and  limits/"]
        controller["api<br/>ExtendController · ErrorBody · ManagementEndpoints · ScrapeEndpoint"]
        limits["limits<br/>ConcurrencyGate · BodyReader (hard byte cap, read deadline) · ReadinessGate · RequestBudget"]
    end

    subgraph flow["Extension flow  -  extend/"]
        service["extend<br/>ExtendService (one deadline, bounded worker pool) · ShapeChecker (shape, PKIX chain) · Shape · SelfCheck · ExtendException"]
    end

    subgraph dss["EU DSS wiring  -  dss/"]
        extender["dss<br/>DssExtender · Extender · DssServiceFactory · RecordingSources<br/>EvidenceRecorder (decides revoked and stale; leaf needs OCSP) · CertKey · CapturingAlert · RequestContext"]
        eudss[["EU DSS 6.5.1 (unmodified JARs)<br/>PAdESService · CommonCertificateVerifier"]]
    end

    subgraph pki["Evidence I/O  -  pki/  (the only code that opens a connection)"]
        loader["pki<br/>AllowlistDataLoader (URL prefixes, TLS pinned to AUGMENTER_PKI_CA_FILE)<br/>CrlCache (bounded, until nextUpdate) · PkiHttp · PkiReason"]
    end

    subgraph obs["Signals  -  observability/"]
        signals["observability<br/>AugmentMetrics · PkiMetrics · Spans · Buckets<br/>HttpMetricsFilter · IdentityLogFields"]
    end

    subgraph cfg["Composition root  -  config/"]
        settings["config<br/>Settings · SettingsLoader (fail fast) · PemFiles · AugmenterConfiguration"]
    end

    controller --> limits
    controller --> service
    controller --> signals
    service --> extender
    service --> signals
    service --> limits
    extender --> eudss
    eudss --> loader
    loader --> signals
    loader --> limits
    signals --> limits
    settings --> controller
    settings --> service
    settings --> extender
    settings --> loader
    settings --> limits
```

**Rule.** `api` admits and answers, `extend` decides, `dss` wraps EU DSS, `pki` fetches evidence, `observability` records, `config` builds all of them once at startup. Only `pki/` (`AllowlistDataLoader`, over the JDK `HttpClient`) opens outbound connections, and it refuses any URL outside `AUGMENTER_PKI_URL_PREFIXES`; EU DSS's own Apache-based loaders and its AIA fetching are not on the path (delta D4, LLD §6.2, §6.3). `observability/` is the only place a meter, span or log field is created.

**Thin wrapper (AUG-P5).** EU DSS does the PAdES work. The service adds the API, the evidence policy, the checks and the operational surface, and **must not add, remove or change any object beyond what EU DSS writes** at the pinned release (LLD §7.2). EU DSS is consumed unmodified, as separate JARs through the `dss-bom` (AUG-OQ-1).

**Layering is a build rule.** `ArchitectureTest` (ArchUnit, test scope) fails the build if a package imports another module package that the graph below does not allow, if a new package appears without a row in the test, if anything outside `pki/` uses an HTTP client, socket or `URLConnection`, if any code calls a `createTemp*` method or writes to `System.out` or `System.err`, or if java.util.logging or commons-logging is used. The allowed edges are the ones the code has today. The graph has cycles (`observability` with `pki` and `dss`, which come from metrics being fed by the data loader and recorder; `config` with `dss` and `pki`, because `config` is the composition root); they are pinned, not allowed to grow. Unlike `platform-sealing` (`go-arch-lint`) the rule set is smaller: it does not yet forbid the cycles.

---

## Package dependency graph

Arrows are imports between the module's own packages, read from the source. Test code is excluded.

> Source: [`docs/architecture/mermaid/package-dependencies.mmd`](docs/architecture/mermaid/package-dependencies.mmd)

```mermaid
graph LR
    api(["api"])
    config(["config"])
    extend(["extend"])
    dss(["dss"])
    pki(["pki"])
    limits(["limits"])
    observability(["observability"])

    api --> config
    api --> extend
    api --> limits
    api --> observability
    config --> dss
    config --> extend
    config --> limits
    config --> observability
    config --> pki
    extend --> dss
    extend --> limits
    extend --> observability
    dss --> config
    pki --> config
    pki --> limits
    pki --> observability
    observability --> dss
    observability --> limits
    observability --> pki
```

`config` is the composition root: `AugmenterConfiguration` builds the gate, the data loader, the CRL cache, the DSS service, the recorder and the metrics from one validated `Settings`. `limits` imports nothing of the module; `extend` and `pki` use its `RequestBudget`, the time left to a request, which the PKI loader reads on the worker thread so that its retries never run past the request deadline. `dss` imports `config` only for the trust material and settings it is handed.

---

## Invariants (LLD §1.2, §11)

| Id | Invariant | Pinned by |
|---|---|---|
| AUG-P1 | **No key material.** The service holds no private key and cannot sign; it only adds public evidence | no signing parameters are set; the `TSPSource` in `DssServiceFactory` throws on any call |
| AUG-P2 | **Never touch the signed revision.** Output = the input bytes followed by one appended update; checked before answering | `SelfCheckTest`, `ShapeAndSelfCheckFuzzTest`, contract tests |
| AUG-P3 | **Fail closed.** Either a complete B-LT output or an error: no partial evidence, no best-effort DSS | `ExtendServiceTest`, `ImageE2ETest` (outage, stale, revoked) |
| AUG-P4 | **Stateless and memory-only.** No disk, database or cache of documents; a document lives in memory for one request | `NoTempFilesTest` (inotify on `java.io.tmpdir` and the working directory, with a positive control), the read-only root in `ImageE2ETest` |
| AUG-P5 | **Thin wrapper.** EU DSS does the PAdES work | `FrozenEvidenceTest`, `EuDssValidatorInteropTest` |
| AUG-P6 | **The caller does not trust us.** `platform-sealing` re-checks every output; this service must still be correct | `platform-sealing`'s own e2e suite against this image |
| DATA-1 | **No document content in telemetry.** No body, document byte or exception message in a log line, span, metric or error body | `NoContentLoggingTest`, `LogConformanceTest`, `ImageE2ETest` (marker string appears in no log line) |
| DATA-2 | **No dumps.** Heap and core dumps are disabled, because a dump would contain tender documents | `NoDumpsTest` (parses the Dockerfile `ENTRYPOINT`, forces an out-of-memory error in a child JVM) |
| DATA-3 | **Bounded everything.** Byte caps before parsing, bounded concurrency, bounded CRL cache, a request deadline | `LimitsTest`, `CrlCacheTest`, `AllowlistDataLoaderTest` |
| CFG-1 | **Misconfiguration is a startup error.** The pod never becomes ready | `SettingsLoaderTest` |

---

## Key flows (LLD §5)

### Extend (§5)

`ExtendController` owns steps 1 and 2 and the answer; `ExtendService` owns 3 to 8 on a worker with the request deadline.

> Source: [`docs/architecture/mermaid/extend-request.mmd`](docs/architecture/mermaid/extend-request.mmd)

```mermaid
sequenceDiagram
    participant L as platform-sealing (adopter pod)
    participant C as ExtendController
    participant G as ConcurrencyGate
    participant S as ExtendService
    participant D as EU DSS (in process)
    participant R as EvidenceRecorder
    participant O as Platform PKI (OpenBao OCSP)
    participant K as Platform PKI (Root CRL)
    L->>C: POST /v1/extend (B-T PDF, Istio mTLS)
    C->>C: Content-Type, Content-Length at most AUGMENTER_MAX_PDF_BYTES
    alt wrong type or too large
        C-->>L: 400 or 413 bad_input
    end
    C->>G: tryAcquire (AUGMENTER_QUEUE_WAIT)
    alt no slot
        C-->>L: 503 unavailable (busy)
    end
    C->>C: read body with a hard cap, in memory
    C->>S: extend(pdf, what is left of the deadline)
    S->>S: start span augmenter.extend, run on a bounded worker pool (no free thread: 503 busy)
    S->>D: shape check: parses, one signature, B-T, no DSS, every leaf chains to the Platform Root (PKIX)
    alt shape refused
        S-->>L: 400 bad_input (reason)
    end
    S->>D: extendDocument(PAdES_BASELINE_LT, VRI on)
    D->>O: OCSP for signer leaf and TSA leaf (allowlisted URL, no cache)
    O-->>D: signed responses
    D->>K: Root CRL (allowlisted URL, cached until nextUpdate)
    K-->>D: signed CRL
    D->>R: every OCSP status, producedAt and CRL serial is recorded
    D-->>S: B-LT PDF, or an alert
    S->>R: verdict: revoked by chain, or stale (producedAt before T minus 60 s)
    alt revoked
        S-->>L: 422 revoked (chain signer or tsa)
    else stale, missing or PKI failure
        S-->>L: 503 evidence_unavailable
    end
    S->>S: self-check: input is a byte prefix, exactly one appended update
    alt self-check fails
        S-->>L: 500 unavailable (defect, error log, sizes only)
    end
    S->>R: every leaf has an OCSP token (a CRL-only leaf is stale_evidence)
    alt leaf without OCSP
        S-->>L: 503 evidence_unavailable
    end
    S-->>C: output bytes
    C-->>L: 200 application/pdf (B-LT)
    C->>G: release slot, drop references
```

Notes that the diagram cannot carry:

- **The deadline abandons, it does not cancel.** `AUGMENTER_REQUEST_DEADLINE` (default 2.5 s, validated below the caller's 3 s budget) ends the wait and answers `503 unavailable`, `reason="internal"` (delta D7). On the deadline the worker is interrupted (`Future.cancel(true)`), which EU DSS and PDFBox may not honour at once, and the slot is released when the answer is sent. The worker pool is a `ThreadPoolExecutor(n, n)` on a `SynchronousQueue` with `n = AUGMENTER_MAX_CONCURRENT` (delta D19): an abandoned worker keeps its thread and so still counts against the limit, and a request that finds no free thread is `503 busy`. The deadline is one budget for the queue wait, the upload and the extension (the worker gets what is left, `ExtendService.extend(pdf, budget)`), and the PKI fetches read the same budget (`limits/RequestBudget`, delta D26): no PKI attempt starts with under 50 ms left and none runs past it. A client disconnect does not cancel the work at all (delta D8); it is bounded only by the same deadline.
- **`T` is the signature timestamp's `genTime`.** It is the reference for the leaf OCSP freshness rule `producedAt ≥ T − 60 s` (the 60 s covers responders that truncate to the minute).
- **The signature is never re-validated by this service.** It only checks shape (§5 step 3) and evidence. Whether the signature is good is the caller's check.
- **Re-extension is refused.** A PDF that already has a DSS is `bad_input` / `dss_present`.

### Deciding `revoked` and `stale_evidence` (LLD §8.2)

Stock EU DSS 6.5.1 misses a revoked or `unknown` TSA leaf and stale OCSP, and reports a revoked intermediate only as "missing" for the leaf. So the service does not rely on DSS's alerts for those decisions (delta D5). **A request-scoped `EvidenceRecorder`** wraps the OCSP and CRL sources and records each certificate's OCSP status and `producedAt` and every issuer-and-serial (`CertKey`) a CRL lists. The shape check records the two chains (`signer`: the CMS certificates; `tsa`: the timestamp-token certificates not already there). After the DSS call, on success and on failure, the verdict is taken in this order: (1) any OCSP status other than `good`, or a CRL entry, for a certificate of a chain is `revoked` for that chain; (2) an end-entity `producedAt < T − 60 s` is `evidence_unavailable` / `stale_evidence`; (3) only then the DSS alert is mapped. On success, after the self-check, every end-entity certificate must also have an OCSP token: a leaf covered only by a CRL is refused as `stale_evidence` (delta D20). The two DSS freshness alerts are silent, because the Root CRL's `thisUpdate` always precedes the signature and throwing would fail every extension (SL-R-1 finding D).

> Source: [`docs/architecture/mermaid/error-mapping.mmd`](docs/architecture/mermaid/error-mapping.mmd)

```mermaid
flowchart TD
    start([request]) --> admit{type, size,<br/>slot free?}
    admit -- "wrong type" --> bad400["400 bad_input"]
    admit -- "over limit" --> bad413["413 bad_input<br/>reason too_large"]
    admit -- "no slot" --> busy["503 unavailable<br/>reason busy"]
    admit -- ok --> shape{shape check}
    shape -- "unparseable, not exactly one signature,<br/>no timestamp, DSS present,<br/>chain not to the Platform Root" --> bad400
    shape -- ok --> ext[extendDocument]
    ext --> verdict{evidence recorder}
    verdict -- "OCSP not good, or serial on a CRL,<br/>for a chain certificate" --> revoked["422 revoked<br/>chain signer or tsa"]
    verdict -- "leaf producedAt before T minus 60 s,<br/>or a leaf with no OCSP token" --> stale["503 evidence_unavailable<br/>reason stale_evidence"]
    verdict -- "DSS alert: missing evidence, URL refused,<br/>PKI unreachable, TLS, invalid response" --> evid["503 evidence_unavailable"]
    verdict -- "invalid timestamp alert" --> bad400
    verdict -- "deadline, unexpected exception,<br/>a TSP call" --> internal["500 or 503 unavailable<br/>reason internal"]
    verdict -- clean --> self{self-check}
    self -- "not a byte prefix, or not one update" --> defect["500 unavailable<br/>reason self_check_failed"]
    self -- ok --> ok200["200 application/pdf"]
```

### Startup, readiness and shutdown

1. `SettingsLoader` reads the environment and the PEM files and validates everything (see **Error handling** below). Any failure stops the process before the ports open: no pod ever reports ready with a bad configuration (CFG-1).
2. `AugmenterConfiguration` builds one `PAdESService` per process (`DssServiceFactory`) with the PDFBox object factory set explicitly (`PdfBoxDefaultObjectFactory`, so the written objects cannot change with the classpath) and a `TSPSource` that always throws. `DssExtender` sets `setIncludeVRIDictionary(true)` on every extension.
3. `ReadinessGate` flips `/readyz` to true when the context is up. The startup probe allows 60 s for JVM warm-up.
4. On SIGTERM, readiness turns **false first**, in-flight requests finish within the 30 s grace period and new ones get `503 unavailable`. Istio's `terminationDrainDuration` is at least that long.

---

## Decisions (LLD §3.1)

| Decision | Why | Source |
|---|---|---|
| Java 21 with EU DSS, not Go | EU DSS is the reference ETSI implementation and no Go library writes PAdES-LT; `pdfsign` marks B-LT "not yet supported". The split keeps `platform-sealing` pure Go | SL-D-7, SL-OQ-22 |
| A separate service, not a library in the Tender Service | One place for the JVM, the EU DSS licence question and the PKI egress; the sealing library never depends on DSS's own REST shapes | `platform-sealing` §1.10 |
| EU DSS unmodified, as separate JARs | Keeps the LGPL position simple (AUG-OQ-1, Legal brief) | `docs/legal/aug-oq-1-eu-dss-licence-brief.md` |
| Spring Boot 4.2.0 / Framework 7.1.0 | The user asked for 7.1.0; it closes the spring-webmvc CVEs the 3.5 line carried | delta D1 |
| Distroless Java 21 on Debian 13, non-root, read-only root | Smallest attack surface; the Debian 12 base carried HIGH findings | delta D2 |
| The JDK `HttpClient` for PKI calls, not DSS's Apache loaders | The allowlist and the TLS pinning live in our code; removes `httpclient5` | delta D4 |
| One `PAdESService` per process, a `TSPSource` that always throws | Built once; DSS 6.5.1 requires a TSP source even for extension, and a refusal turns "would need a new timestamp" into a defect instead of an egress | LLD §6.1 |
| A request-scoped evidence recorder decides `revoked` and `stale_evidence` | Stock DSS misses a revoked TSA leaf and stale OCSP | delta D5 |
| No OCSP cache | `platform-sealing` §7.5.1 rule 1 requires a fresh response per seal | LLD §6.2 |
| Output is not byte-reproducible | The second `/ID` element is clock-derived and the `/Certs` order varies per run; tests and the Go checker ignore both | delta D6 |
| Micrometer metrics named to match the Observability Standard; OpenTelemetry Java agent for traces | Conformance is judged on outputs, not libraries (AUG-OQ-3) | LLD §12.6 |
| `augmenter.extend` is a child span of the agent's server span | The agent owns the server span name and overwrites any rename | delta D12 |

---

## Contract with `platform-sealing`

This service is the other half of `platform-sealing` §7.5. The two sides check each other through fixtures, not through shared code.

| What | This service | `platform-sealing` |
|---|---|---|
| Request | `POST /v1/extend`, `Content-Type: application/pdf`, one B-T PDF | `pkg/augment` posts the PDF it has just verified |
| Success | `200`, `application/pdf`, B-LT | Accepts it only after its own checks: signed revision byte-identical, exactly one DSS-only update, complete long-term evidence (§7.5.4) |
| `revoked` (422) with `chain` `signer` or `tsa` | Recorder verdict | `ErrSealingUnavailable` or `ErrTimestampUnavailable`, `cert_revoked`; no retry |
| `evidence_unavailable` (503) | Missing, stale, refused or failing evidence | `ErrRevocationUnavailable`, `revocation_unavailable`; retried once like any 5xx |
| `bad_input` (400, 413) | Admission or shape refusal | `ErrSealingUnavailable`, `augment_invalid` (a defect: the library only sends PDFs it verified); a 4xx is not retried by the client |
| `unavailable` (503, 500) | Busy, draining, self-check failure, internal | An unrecognised 5xx: retried once, then `augmenter_unavailable` |
| Size limit | `AUGMENTER_MAX_PDF_BYTES` (default and chart 20 MiB) | Its own limit must **not exceed** ours: an over-size PDF it accepted would come back as 413 `bad_input`, which it reports as `augment_invalid`. Deployments set `SEALING_MAX_PDF_BYTES` to the same value |
| Output form | `/Certs` order and the second `/ID` element vary per run | The checker accepts `/Certs` in any order (`TestPDF_EUDSSCertsOrder`) |
| Evidence form | Intermediates are evidenced by OCSP when they advertise an OCSP address, by the Root CRL otherwise | Both satisfy §7.5.3; production's form depends on the OpenBao PKI (to confirm with Platform) |

An EU DSS upgrade is a **contract-sensitive change** (LLD §17.3): the frozen-evidence tests run on a branch, a change in the appended objects is diffed against `platform-sealing` §7.5.2, both LLDs are updated, and the two sides release together (`platform-sealing` first if the allowlist only widens).

---

## Error handling

Every failure is a stable `code` in a small JSON body (`code`, optional `chain`, a short English `message` that never contains content), with a bounded `reason` that goes to the log and the metrics but not into the contract.

| `code` | HTTP | Meaning | Reasons |
|---|---|---|---|
| `bad_input` | 400, 413 | The request cannot be extended; the caller's PDF or request is wrong | `bad_pdf`, `too_large`, `signature_count`, `no_timestamp`, `dss_present` |
| `revoked` | 422 | A certificate of the signer or TSA chain is revoked or `unknown`; `chain` says which | `revoked_signer`, `revoked_tsa` |
| `evidence_unavailable` | 503 | Evidence could not be had or is not fresh enough | `url_not_allowed`, `pki_tls`, `pki_unreachable`, `pki_invalid_response`, `stale_evidence` |
| `unavailable` | 503, 500 | The service cannot answer now, or it has a defect | `busy`, `self_check_failed`, `internal` |

Rules that hold everywhere:

- **Never a body in an error.** The error body and every log line carry codes, reasons, sizes and request ids; never a document byte, a certificate subject or an exception message (DATA-1). Unexpected exceptions are logged by class name only.
- **A defect is loud.** `self_check_failed` is the only reason logged at error level and has its own alert; it means EU DSS changed behaviour or the service has a bug.
- **A 4xx is never retried by the caller, a 5xx is retried once.** `revoked` is a 4xx on purpose: no retry helps and a Platform certificate is revoked.
- **Out of memory is fatal.** `-XX:+ExitOnOutOfMemoryError`: the pod restarts rather than answering from a damaged JVM. The controller rethrows `OutOfMemoryError` for that reason.
- **Configuration errors name the setting, never its value**, and stop startup (`ConfigException`).

**Startup validation (CFG-1).** Required variables are present; the trust roots, intermediates and `AUGMENTER_PKI_CA_FILE` parse and each holds at least one certificate; the roots file holds only self-signed CA certificates and the intermediates file none; every URL prefix is an absolute `https` prefix (plain `http` only with `AUGMENTER_PKI_ALLOW_PLAIN_HTTP=true`, for local stacks and tests; delta D27); `AUGMENTER_MAX_PDF_BYTES` is at most 1 GiB and `max PDF × 5 × AUGMENTER_MAX_CONCURRENT` plus the CRL cache fits the JVM heap (delta D23); `AUGMENTER_REQUEST_DEADLINE` is positive and below 3 s; identity (`domain`, `service`, `environment`) is present.

---

## Timeouts and back-pressure

`POST /v1/extend` is CPU-bound and memory-hungry, and it calls the PKI. Every wait is bounded.

| Bound | Where | Effect when reached |
|---|---|---|
| `AUGMENTER_MAX_PDF_BYTES` (default and chart 20 MiB) | `Content-Length` check, then `BodyReader` with a hard cap even when the header lies | `413 bad_input`, before any parsing |
| `AUGMENTER_MAX_CONCURRENT` (default 4) | `ConcurrencyGate`, a semaphore, and a worker pool of the same size with no queue | no slot within `AUGMENTER_QUEUE_WAIT` (200 ms), or no free worker thread: `503 unavailable`, `busy` |
| `AUGMENTER_REQUEST_DEADLINE` (2.5 s) | queue wait, upload and the worker in `ExtendService` together; the PKI fetches share what is left | `503 unavailable`, `internal` (or `evidence_unavailable` when the PKI budget ran out first); the worker is interrupted and the slot is released with the answer, but its thread stays counted |
| `AUGMENTER_PKI_TIMEOUT` (800 ms read, 500 ms connect) | one PKI call | one retry on a connection error or 5xx, then `evidence_unavailable` |
| `AUGMENTER_MAX_CRL_BYTES` (10 MiB), OCSP 64 KiB | the data loader's response cap | the response is refused: `pki_invalid_response` |
| `AUGMENTER_CRL_CACHE_ENTRIES` (32) | `CrlCache` | the entry that expires first is evicted (expired ones are dropped first); a guard, not a tuning knob |

Redirects are never followed. Memory per request is about five times the PDF size (input, parsed document, extended document, output buffer, response), so the slots multiply into the heap: with `-Xmx2g` and 20 MiB PDFs, 4 slots is the measured safe point (`docs/loadtest/baseline.md`); at 8 to 16 workers on 20 MB the heap reaches its cap and the service stops answering.

---

## Metrics, spans and logs

All signals follow the Enterprise Platform Observability Standard. Conformance is judged on outputs, not on the library.

| Signal | Name | Notes |
|---|---|---|
| Counter | `platform_pades_augment_requests_total{outcome, code, reason}` | `outcome` is `success`, `failure` (revoked, bad_input) or `error`; `code` and `reason` are `none` on success (delta D9) |
| Histogram | `platform_pades_augment_duration_seconds{outcome}` | the Standard's bucket preset, not Micrometer's defaults |
| Gauge | `platform_pades_augment_inflight` | slots in use; alert at `AUGMENTER_MAX_CONCURRENT` for 5 minutes |
| Gauge | `platform_pades_augment_crl_cache_entries` | cached CRLs |
| Histogram | `platform_dependency_request_seconds{dependency="ocsp"\|"crl", operation, outcome}` | the shared registry metric, PKI call latency |
| HTTP server metrics | the names and labels `platform-gincommon`'s middleware emits | `http.server.requests` is turned off (`HttpMetricsFilter`); the route is `unknown` when unmatched |
| Runtime | `jvm_*`, `process_*` | governance permits these outside the `platform_*` rule; several binders are off |
| Spans | `augmenter.extend` (child of the agent's `POST /*` server span), with children `augmenter.ocsp` and `augmenter.crl` | attributes `outcome`, `code`, `reason`, `input.bytes`, `output.bytes`; never document content or certificate subjects. `OTEL_INSTRUMENTATION_OPENTELEMETRY_API_ENABLED=true` bridges them |
| Logs | JSON, one object per line, the Standard's field names | `ts` is ISO-8601 (the Go logger emits epoch floats: open item, delta D11); fields are request id, outcome, code, reason, sizes, duration and, for `revoked`, the certificate's serial and issuer |

`/metrics` is the actuator endpoint `scrape`, on the management port only, with `*_max` series stripped (delta D10). Identity (`domain`, `service`, `environment`) comes from the same variables `platform-gincommon` reads, as common tags, resource attributes and log fields. Tenant, tender, document and certificate identifiers are never labels: cardinality is outcomes × codes × fifteen reasons.

Three conformance checks block CI (LLD §12.6): `metricslint` on the scraped `/metrics` against the pinned registry (`scripts/conformance-metrics.sh`), `LogConformanceTest` against the pinned log-field schema, and `scripts/conformance-spans.sh` on the built image.

---

## Concurrency model

| Shared state | Protection | Hot path cost |
|---|---|---|
| `ConcurrencyGate` | a semaphore of `AUGMENTER_MAX_CONCURRENT` permits, `try`-acquire with a bounded wait | one acquire and release per request |
| `PAdESService`, certificate verifier, trusted and adjunct certificate sources | one instance per process, built at startup, not mutated per request | none; thread safety of the pinned release is AUG-OQ-4 |
| `EvidenceRecorder`, `RequestContext` | **request-scoped**: created per request, never shared, so one request's evidence cannot leak into another | allocation per request |
| `CrlCache` | concurrent map with one lock per URL, so concurrent misses for one URL collapse into one fetch; bounded; entries live until `nextUpdate` minus the safety margin | one lookup per request |
| Worker executor in `ExtendService` | bounded on its own: `n` threads, no queue, so an abandoned worker keeps counting against the limit | one hand-off per request |
| Metrics | Micrometer meters, concurrency-safe | atomic add per observation |
| `ReadinessGate` | a volatile flag | none |

There is no background thread of the service's own: no cache janitor, no token renewer (there is no token), no retry queue. A request is served on a container thread plus one worker, within its deadline. OCSP responses are never cached, by design.

---

## Failure domains

**Consistency invariants (CONS-1..3):**
- **CONS-1** The output rules and the caller's checks are the same rules: `platform-sealing` §7.5.2 and the tests here use the same fixtures (frozen evidence, observed EU DSS output).
- **CONS-2** The output cannot drift unnoticed: `FrozenEvidenceTest` compares everything except the two known non-deterministic parts; an EU DSS upgrade that changes the written objects fails it.
- **CONS-3** Code and the metrics contract cannot drift: `MetricsContractTest` and `metricslint` on the scrape.

**Failure invariants (FAIL-1..5):**
- **FAIL-1** Observability can never fail an extension: a metric or span problem is not a request error.
- **FAIL-2** Misconfiguration fails at startup, never at the first request.
- **FAIL-3** Nothing is returned unless every check passed: no partial DSS, no unchecked output (AUG-P2, AUG-P3).
- **FAIL-4** An unreachable PKI is never reported as `revoked`, and a revoked certificate is never reported as an outage: the recorder decides `revoked` from statuses it saw, and everything else is `evidence_unavailable`.
- **FAIL-5** The PKI is not trusted for its say-so: OCSP and CRL signatures are checked by EU DSS against the Platform Root, and only the allowlisted prefixes are ever contacted.

**Dependency degradation matrix:**

| Dependency | Failure | Effect | Signal |
|---|---|---|---|
| OpenBao PKI OCSP | unreachable, 5xx, refused | one retry, then `503 evidence_unavailable`; no PDF seal at the caller | `reason="pki_unreachable"` |
| OpenBao server certificate | not verifiable with `AUGMENTER_PKI_CA_FILE` (CA rotated, file stale) | `evidence_unavailable`, `pki_tls`; update the ConfigMap and roll the Deployment | `reason="pki_tls"` |
| Root CRL endpoint | down, cached CRL still current | served from the cache: success | none |
| Root CRL endpoint | down, cache expired | `evidence_unavailable` | `pki_unreachable` |
| OCSP responder | answers with a `producedAt` more than 60 s before `T` | `evidence_unavailable`, `stale_evidence`; one caller retry fetches a fresh one | `stale_evidence` |
| A Platform certificate | revoked | `422 revoked` with the chain; no retry helps; Platform Security incident | `PadesAugmenterRevoked` |
| EU DSS | throws something unexpected | `500 unavailable`, error log without content | `internal` |
| EU DSS upgrade | changes the appended objects | `self_check_failed` or a frozen-evidence test failure | `PadesAugmenterSelfCheckFailed` |
| Pod | overloaded or terminating | `503 unavailable`; one retry, possibly on another pod | `busy`, `inflight` |
| Prometheus, tracing backend | not collecting | none | none |
| Istio sidecar | absent | the service would answer plain HTTP: STRICT `PeerAuthentication` and NetworkPolicy are the guard; in-app TLS becomes mandatory if Istio is ever removed | deployment |

The service is **fail-closed by design**: without evidence there is no B-LT, and `platform-sealing` returns no PDF. Record seals and anchors in `platform-sealing` do not depend on this service.

---

## Data handling (LLD §11)

The B-T PDFs this service receives are tender documents. One service briefly holds them, on these conditions, each with a test:

| Condition | How | Test |
|---|---|---|
| Memory only | read-only root filesystem; no temp files (EU DSS and PDFBox in-memory); `/tmp` is a size-limited tmpfs | `NoTempFilesTest`, `ImageE2ETest` |
| No persistence | no database, object store or document cache | none exists to test; `ImageE2ETest` runs with a read-only root |
| No bodies in telemetry | no appender can print request content; EU DSS logging at `WARN`; the agent's body capture is off | `NoContentLoggingTest` (a marker string appears in no log line), `ImageE2ETest` |
| No dumps | `-XX:-HeapDumpOnOutOfMemoryError`, `-XX:-CreateCoredumpOnCrash`, `-XX:+ExitOnOutOfMemoryError` | `NoDumpsTest`; removing the flags fails all three of its tests |
| Bounded log fields | request id, trace id, outcome, `code`, `reason`, sizes, duration; for `revoked` the certificate's serial and issuer | `LogConformanceTest` |
| No retention | nothing is kept after the response; every reference to input and output is dropped | the memory-only tests above |

---

## Key invariants (code level)

| Invariant | Where enforced |
|---|---|
| The signed revision is untouched | `SelfCheck`: output starts with the exact input bytes and one new `startxref` / `%%EOF` follows |
| Only certificate chains to the Platform Root are extended | `ShapeChecker` builds a PKIX path from every end-entity certificate to the roots (an untrusted chain is `400 bad_input`, delta D22); the trusted source holds only the Root; `setCheckRevocationForUntrustedChains(false)` |
| Network access only to allowlisted PKI URLs | `AllowlistDataLoader` checks scheme, host and path prefix; AIA fetching is off; egress NetworkPolicy and Istio `Sidecar` `REGISTRY_ONLY` back it |
| PKI TLS is pinned to one CA | `AUGMENTER_PKI_CA_FILE` only; the system trust store is never used for these calls (`TlsIntegrationTest`) |
| No OCSP cache | no cache is wired to the OCSP source |
| `revoked` comes from recorded statuses, not from DSS alerts | `EvidenceRecorder`, `CapturingAlert` |
| A new timestamp is never requested | the `TSPSource` in `DssServiceFactory` always throws |
| The VRI dictionary is written | `setIncludeVRIDictionary(true)` (DSS defaults to false) |
| One signature, B-T, no DSS | `ShapeChecker` |
| No document in an error body or exception message | `ExtendException` carries codes and short fixed text; the controller logs class names only |
| Management endpoints are on their own port | `AUGMENTER_MANAGEMENT_PORT`; the API port serves only `/v1/extend` |
| No signing, no key, no endpoint beyond `/v1/extend` and management | review rule (PR template); no signing dependency on the classpath |

---

## Release and distribution

### What is deployed

| Artefact | Built by | Consumed by |
|---|---|---|
| Container image `platform-pades-augmenter` | `Dockerfile` (distroless Java 21, Debian 13, both base images pinned by digest, non-root, read-only root, flags for no dumps and no attach mechanism); scanned by Trivy in `validate-image.yml` | Platform's Deployment |
| Helm chart `deploy/helm/platform-pades-augmenter` | in the repository; linted and schema-validated in `validate-quality.yml` | Platform (DEV, UAT, PROD value files) |
| CycloneDX SBOMs (Maven, image) | `validate-test.yml`, `validate-image.yml` | attached to the GitHub Release |
| GitHub Release with the CHANGELOG notes | `release.yml` (`publish`) | humans |

After every gate has passed at the tag, `release.yml` calls `publish-image.yml`, which builds the image from the tag and pushes it to the registry as `vX.Y.Z` and `X.Y.Z` (GitHub Container Registry today, AWS ECR later: the registry is one setting at the top of that workflow). A version tag is never overwritten. `latest` moves to a stable release only if it is the highest stable version (never for a prerelease, never back to an older release); deployments should still name a version. The same workflow can be run by hand to publish the image of an earlier tag, or with `latest_only` to point `latest` at an image already published. Deploying the image is Platform's step. The image is rebuilt weekly on the latest patched base (`--pull`) and on any critical CVE in the JVM, PDFBox, BouncyCastle or Spring, running the full gate set (LLD §17.4).

### Kubernetes shape (LLD §14.1, §10)

> Source: [`docs/architecture/mermaid/deployment.mmd`](docs/architecture/mermaid/deployment.mmd)

```mermaid
graph LR
    subgraph adopter["Adopter namespace"]
        sealing["platform-sealing<br/>(in the adopter service)"]
        sc1["Istio sidecar"]
    end
    subgraph aug["Augmenter namespace  -  Deployment, at least 2 pods"]
        sc2["Istio sidecar<br/>STRICT mTLS · AuthorizationPolicy"]
        pod["platform-pades-augmenter<br/>distroless, non-root, read-only root<br/>API 8080 · management 9090"]
        cm[("ConfigMaps (read-only)<br/>trust roots · intermediates · PKI CA")]
    end
    subgraph pki["OpenBao  -  outside the mesh"]
        ocsp["PKI OCSP and Root CRL<br/>(unauthenticated, TLS by OpenBao)"]
    end
    subgraph mon["Monitoring namespace"]
        prom["Prometheus<br/>(scrapes 9090 /metrics)"]
        otel["OpenTelemetry collector"]
    end
    sealing --> sc1
    sc1 -- "mTLS  POST /v1/extend" --> sc2
    sc2 -- "plain HTTP" --> pod
    cm -.-> pod
    pod -- "HTTPS, allowlisted prefixes only" --> ocsp
    prom -- "GET /metrics" --> pod
    pod -- "spans" --> otel
```

At least two replicas in UAT and PROD (one in DEV), spread across zones; `PodDisruptionBudget` `minAvailable: 1`; HPA on CPU; probes `/healthz`, `/readyz` and a 60 s startup probe; 30 s termination grace. Resource sizing is partly applied: 4 slots and 20 MiB are deployed, with requests 500m / 2560Mi, limit 3 GiB, `-Xmx2g` and no CPU limit; the proposed 2 CPU / 2 GiB requests wait for the DEV load run; LLD §14.1 says no CPU limit, while the proposal lists a 2 CPU limit, and Platform settles which (delta report B).

### Versioning

SemVer for the image and the API. `/v1/extend` is stable from `v1.0.0`; a change to the request, response or error codes is a new path version (`/v2/extend`) served alongside `/v1` until `platform-sealing` has moved (LLD §17.2). A release requires a `## [X.Y.Z]` section in `CHANGELOG.md` and a tag that points at HEAD and is reachable from `origin/main` (`verify-release-tag.sh`). Nothing is tagged yet.

---

## Testing strategy

- **Architecture** (`ArchitectureTest`). The package graph, the network, temp-file and logging rules above.
- **Unit and component** (`src/test/java`, no Docker). The shape checker, self-check, evidence recorder, `ExtendService` (deadline, verdict mapping), `ExtendController` (admission, statuses, logs), `SettingsLoader` (every fail-fast rule), `ConcurrencyGate`, `BodyReader`, `CrlCache`, the allowlisted loader, metrics and log conformance (`MetricsContractTest`, `LogConformanceTest`), and no content in logs (`NoContentLoggingTest`).
- **Integration** (in-JVM). A test PKI (`PkiServer`, `TestPki`) serves OCSP and CRL over TLS to the real DSS stack; `TlsIntegrationTest` covers the pinned CA, `BtFactory` builds B-T inputs.
- **Contract** with `platform-sealing`. `FrozenEvidenceTest` against observed EU DSS output (everything except the second `/ID` and the `/Certs` order), `EuDssValidatorInteropTest` (the output is read by the EU DSS validator as PAdES-B-LT), and `platform-sealing`'s own unit and e2e suites run against this service.
- **Fuzz and robustness.** `ShapeAndSelfCheckFuzzTest`: malformed PDFs, truncated and oversized input must end in `bad_input` or a clean refusal, never a crash.
- **Data handling.** `NoTempFilesTest` (child JVM, Linux inotify, positive control) and `NoDumpsTest` (child JVM with the Dockerfile's flags, forced out-of-memory).
- **End to end** (`ImageE2ETest`, tag `e2e`, `./mvnw -Pe2e test`). The built image through Testcontainers, read-only root with a tmpfs `/tmp`, all capabilities dropped: success, revoked signer, revoked TSA, OCSP down, stale OCSP, bad input and 413, already extended, management endpoints, hardening, no content in logs, busy.
- **Compose.** `docker-compose.yaml` and `scripts/make-bt.sh` run a real extension: a B-T PDF signed by `platform-sealing`'s `mkbt` under the stack's PKI, extended and re-verified by `SealPDF`.
- **Load** (`loadtest/`, `docs/loadtest/baseline.md`). A local baseline on 0.5, 5 and 20 MB PDFs. The DEV run follows deployment.

The coverage gate is **JaCoCo ≥ 90 % on `extend`, `dss`, `pki` and `api`**, bound to `./mvnw verify`, with Checkstyle and SpotBugs blocking. The e2e tests are excluded from the default build (`excludedGroups=e2e`) and run in the `e2e` profile and the `e2e` CI job.

---

## Caller and operator conformance checklist

**For a caller (today `platform-sealing` in the Tender Service)**
- [ ] `AUGMENTER_URL` points at `/v1/extend` on the service, plain HTTP at the application with Istio mTLS on the wire.
- [ ] The caller's service account is in the Istio `AuthorizationPolicy` for `POST /v1/extend`.
- [ ] `SEALING_MAX_PDF_BYTES` is not above `AUGMENTER_MAX_PDF_BYTES` (20 MiB in the chart).
- [ ] The caller maps by `code`, treats a 4xx as final and retries a 5xx once, within its 3 s per-call budget.
- [ ] The caller re-checks every output; it never relies on this service's word.

**For an operator**
- [ ] The trust roots, intermediates and `AUGMENTER_PKI_CA_FILE` come from the same Platform-managed ConfigMaps as `platform-sealing`'s bundles and `OPENBAO_CA_FILE`.
- [ ] `AUGMENTER_PKI_URL_PREFIXES` lists exactly the OpenBao OCSP and CRL prefixes, and the NetworkPolicy and `Sidecar` allow only that egress.
- [ ] The image runs non-root on a read-only root with all capabilities dropped and the Dockerfile's JVM flags unchanged.
- [ ] Alerts exist for `evidence_unavailable` rate, any `revoked`, any `self_check_failed`, and `inflight` at the limit (LLD §12.4).
- [ ] `AUGMENTER_MAX_CONCURRENT`, the heap and the memory limit are sized together from the load run, not from the defaults.
- [ ] A trust-root rotation updates the ConfigMap, rolls the Deployment and keeps old roots for the retention period.

---

## Open items (the ones this document depends on)

| Item | Owner |
|---|---|
| The AWS ECR repository and its OIDC role, when the image moves from GHCR to ECR | Platform |
| Production sizing: Tender's peak rate and PDF size distribution; the DEV load run; CPU limit versus none | Tender, Platform |
| Domain vocabulary value (recommended `documents`); log-field contract (`ts` ISO-8601 versus epoch) | Observability governance, `platform-gincommon` |
| Finish LLD rev 0.8 (§6.1, §6.3, §7.1, §7.2) and fold in the delta report | LLD owner |
| Break the `observability` / `pki` / `dss` cycles (for example a metrics port owned by the consumers), then forbid cycles in `ArchitectureTest` | this repository |
| What evidence form (OCSP or CRL) production's intermediates produce | Platform |
