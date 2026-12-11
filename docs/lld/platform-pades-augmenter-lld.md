# platform-pades-augmenter — Low-Level Design

## Tender Management SaaS Platform — Platform Services

| Field | Value |
|---|---|
| Document type | Low-Level Design (LLD) |
| Component | `platform-pades-augmenter`: a stateless Java service that extends PAdES-B-T PDFs to PAdES-B-LT with EU DSS, fetching OCSP and CRL evidence from the Platform PKI and embedding it in DSS and VRI structures |
| Repository | `github.com/BCBP-SOLUTIONS-FZC-LLC/platform-pades-augmenter` |
| Maven coordinates | `ae.bcbpsolutions.platform:platform-pades-augmenter`; base package `ae.bcbpsolutions.platform.augmenter` (company domain `bcbpsolutions.ae`, reversed) |
| Status | **Signed off, rev 0.7 (2026-12-11). Approved for implementation.** Not implemented yet. Implementation follows `docs/lld/platform-pades-augmenter-implementation-prompt.md` |
| Origin | `platform-sealing` LLD rev 1.5: decision SL-D-6 (production PDF signatures are PAdES-B-LT) and SL-D-7 (B-LT augmentation by an EU DSS service), open item SL-OQ-22 (agreed 2026-12-10: Platform owns this service, writes this LLD, and exposes a thin `POST /v1/extend` API) |
| Contract owner | **`platform-sealing` LLD §1.10, §7.5.1, §7.5.2 and §7.5.4 define what this service must accept and return.** This LLD implements that contract and never redefines it. Where the two disagree, the `platform-sealing` LLD wins and the gap is recorded in §16 |
| Owner | Platform |
| Governing standard | Enterprise Platform Observability Standard (`docs/observability/README.md` in the platform repositories) |
| Deployment | AWS EKS, one Deployment per environment (DEV, UAT, PROD) |

### Revision history

| Rev | Date | Change |
|---|---|---|
| 0.8 | 2026-12-11 | **AUG-R-1 closed on the augmenter side** by the implementation spike (`docs/spikes/aug-r-1-spike-report.md`). Every ◻ name in §6 verified against 6.5.1 (§6.2); `dss-cms-object` added and `commons-lang3` 3.21.0 / BouncyCastle 1.86 pinned (§3.1); `PdfBoxDefaultObjectFactory` and `PdfBoxNativeObjectFactory` write identical objects; `PAdESService` thread-safe (128/128); no temp files; SHA-1 OCSP rejected by default. **Both freshness alerts are silent.** EU DSS does not flag a revoked or unknown TSA leaf nor OCSP `producedAt < T`, and reports a revoked intermediate only as missing evidence, so a request-scoped recorder over the OCSP and CRL sources decides `revoked` and `stale_evidence` (§8.2). AUG-OQ-4 and AUG-OQ-8 closed. `AllowlistDataLoader` uses the JDK `HttpClient` (§6.3) |
| 0.7 | 2026-12-11 | Post-sign-off revision from the SL-R-1 spike (`platform-sealing` `docs/spikes/sl-r-1-eudss-output.md`) and implementation delta #23, #26, #31: extra DSS modules; `PdfBoxNativeObjectFactory`; a deliberately failing `TSPSource` (mandatory in 6.5.1); "no revocation after best signature time" logged, not thrown, with the augmenter's own OCSP freshness check `producedAt ≥ T − 60 s` after extension; observed output shape in §7.2; AUG-R-1 narrowed. Aligned with `platform-sealing` rev 1.10 |
| 0.6 | 2026-12-11 | **Signed off** for implementation (§16 sign-off table). Open at sign-off, each owned: AUG-OQ-1 (licence, before first production deployment), AUG-OQ-5 (sizing, from the load test), AUG-OQ-7 (deferred), AUG-R-1 (spike) |
| 0.5 | 2026-12-11 | Sign-off preparation. **PKI over OpenBao TLS:** the OCSP and CRL endpoints are OpenBao PKI endpoints outside the mesh (`platform-sealing` SL-D-8), so the data loader trusts `AUGMENTER_PKI_CA_FILE` and Istio egress uses a `ServiceEntry` with TLS passed through (§6.3, §10, §13, §14). **Accepted risk AUG-R-1** recorded for the remaining spike items of AUG-OQ-4 and AUG-OQ-8. **AUG-OQ-6 resolved** |
| 0.4 | 2026-12-11 | **AUG-OQ-3 resolved** (governance accepted 2026-12-11): base package `ae.bcbpsolutions.platform.augmenter`; conformance to the Observability Standard judged on outputs, with identity from the same variables as `platform-gincommon` and three blocking CI checks (§12.6, §17.1). `AUGMENTER_ENVIRONMENT` removed |
| 0.3 | 2026-12-11 | **AUG-OQ-2 resolved: Istio service mesh.** mTLS by the Istio sidecars (`PeerAuthentication` STRICT), caller authorization by an Istio `AuthorizationPolicy` naming the adopter ServiceAccounts; the app serves plain HTTP inside the pod. §3, §4, §9, §10, §13, §14 updated; `AUGMENTER_ALLOWED_CALLERS` removed |
| 0.2 | 2026-12-10 | EU DSS API surface for §6 verified against the EU DSS 6.5.1 Javadoc (packages, `PAdESService.extendDocument`, `PAdESSignatureParameters`, `CommonCertificateVerifier` sources, `IPdfObjFactory`). EU DSS pinned to **6.5.1**. `setIncludeVRIDictionary(true)` required (default `false`). AUG-OQ-4 narrowed to what is still unverified |
| 0.1 | 2026-12-10 | **First draft.** Scope, API contract, EU DSS configuration, evidence policy, output rules, security and data handling, observability, configuration, deployment, tests, open questions. Written from the `platform-sealing` LLD rev 1.5, not from running code |

> **Scope note.** Until the service exists this document is a specification. Once code lands, code and tests win over this document. The EU DSS entry points in §6.1 and the source setters in §6.2 are **verified** against the EU DSS 6.5.1 Javadoc (2026-12-10). The alert setters, the alert classes and the PDFBox factory class name in §6 are **not yet verified** and are confirmed in the first spike (AUG-OQ-4).

### Table of Contents

1. [Document Overview](#1-document-overview)
2. [Responsibilities and Boundaries](#2-responsibilities-and-boundaries)
3. [Architecture and Repository Layout](#3-architecture-and-repository-layout)
4. [API Contract](#4-api-contract)
5. [Extension Flow](#5-extension-flow)
6. [EU DSS Configuration](#6-eu-dss-configuration)
7. [Evidence Policy and Output Rules](#7-evidence-policy-and-output-rules)
8. [Error Mapping](#8-error-mapping)
9. [Concurrency, Limits and Failure Handling](#9-concurrency-limits-and-failure-handling)
10. [Security](#10-security)
11. [Data Handling and Privacy](#11-data-handling-and-privacy)
12. [Observability](#12-observability)
13. [Configuration](#13-configuration)
14. [Deployment and Operations](#14-deployment-and-operations)
15. [Testing Strategy](#15-testing-strategy)
16. [Open Questions and Sign-off Register](#16-open-questions-and-sign-off-register)
17. [Build, Release and Supply Chain](#17-build-release-and-supply-chain)

---

## 1. Document Overview

`platform-pades-augmenter` receives a PDF that `platform-sealing` has already signed and timestamped at PAdES-B-T. It returns the same PDF extended to **PAdES-B-LT**: one incremental update that adds a Document Security Store (DSS) holding the certificates and the revocation evidence (OCSP responses and CRLs) a verifier needs, so the signature stays verifiable offline after its certificates expire.

It does one thing. It holds no key, signs nothing, timestamps nothing, stores nothing and knows nothing about tenants or tenders.

### 1.1 Relationship to the `platform-sealing` LLD

| `platform-sealing` section | What it fixes for this service | Where this LLD implements it |
|---|---|---|
| §1.9 SL-D-6 | B-LT for every production PDF; Platform PKI requirements (AIA OCSP on leaves, CDP on intermediates, OCSP responders, Root CRL) | §2, §7 |
| §1.10 SL-D-7 | This component: name, owner, runtime, API shape, error codes, data handling, trust list | §3, §4, §10, §11 |
| §7.5.1 | Evidence policy: OCSP for both leaves with `producedAt ≥ T − 60 s`, Root CRL for intermediates, no OCSP cache, URL prefixes | §7.1 |
| §7.5.2 | Output contract: one incremental update, catalog plus DSS and VRI only, signed revision untouched | §7.2 |
| §7.5.4 | How the library checks this service's output and maps its errors | §4, §8 |
| §16.4 SL-R-1 | Accepted risk: the exact objects EU DSS appends are not yet observed; aligned by a spike | §7.2, AUG-OQ-4 |

### 1.2 Design principles

| ID | Principle |
|---|---|
| AUG-P1 | **No key material.** The service holds no private key and cannot sign. It only adds public evidence |
| AUG-P2 | **Never touch the signed revision.** Output = input bytes followed by one appended update. The service checks this itself before answering (§5 step 8) |
| AUG-P3 | **Fail closed.** Either complete B-LT output or an error. No partial evidence, no best-effort DSS |
| AUG-P4 | **Stateless and memory-only.** No disk, database or cache of documents. A document lives in memory for one request |
| AUG-P5 | **Thin wrapper.** EU DSS does the PAdES work. This service adds the API, the policy, the checks and the operational surface, and nothing else |
| AUG-P6 | **The caller does not trust us.** `platform-sealing` re-checks every output (SL-INV-13). This service must still be correct, but it is not a trust anchor |

---

## 2. Responsibilities and Boundaries

### 2.1 In scope

| Concern | Mechanism |
|---|---|
| Accept a B-T PDF | `POST /v1/extend`, `application/pdf` (§4) |
| Validate the input shape | Exactly one signature, PAdES-B-T, a signature timestamp present, no existing DSS (§5 step 3) |
| Fetch revocation evidence | EU DSS online OCSP and CRL sources, behind a URL-prefix allowlist (§6, §7.1) |
| Enforce the evidence policy | EU DSS certificate verifier alerts set to throw (§6.2) |
| Write DSS and VRI | EU DSS `PAdESService.extendDocument` at `PAdES_BASELINE_LT` (§6.1) |
| Check its own output | Byte-prefix and single-update checks (§5 step 8) |
| Report structured errors | `revoked`, `evidence_unavailable`, `bad_input`, `unavailable` (§8) |
| Metrics, logs, traces | Observability Standard, Tier 1 `platform_*` (§12) |

### 2.2 Out of scope

| Concern | Owner |
|---|---|
| Signing, timestamping, sealing-key and certificate checks, final acceptance of the output | `platform-sealing` (§1.10, §7.5.4) |
| Operating OpenBao PKI, the OCSP responders and the Root CRL; issuing certificates with AIA and CDP | Platform, Platform Security (`platform-sealing` §1.9) |
| Archive timestamps (B-LTA) | Not in v0 (`platform-sealing` SL-OQ-20). EU DSS supports it, so a later `/v1/extend?level=LTA` is possible without a new service (AUG-OQ-7) |
| Deciding which tenant or document to seal, authorization of the seal | The adopting service, through `platform-sealing` |
| Storing the B-LT PDF | The adopting service |

### 2.3 Callers

Only `platform-sealing`, running inside an adopting service's pod (today: the Tender Service). No human or browser client. No caller outside the cluster.

---

## 3. Architecture and Repository Layout

### 3.1 Runtime

| Item | Choice | Reason |
|---|---|---|
| Language and runtime | Java 21 (LTS), Eclipse Temurin | Current LTS, supported by EU DSS 6.x |
| Framework | Spring Boot 3.x (web MVC, Actuator) | Mature HTTP, health and Micrometer support. One controller; no Spring features beyond web, actuator and configuration |
| EU DSS | `eu.europa.ec.joinup.sd-dss` modules through the `dss-bom` at **6.5.1** (pinned; the 6.x API surface used here is stable from 6.1 to 6.5.1): `dss-pades`, `dss-pades-pdfbox`, `dss-service`, `dss-utils-apache-commons`, `dss-crl-parser-x509crl`, `dss-cms-object`, `dss-validation`. Without `dss-cms-object` and `dss-crl-parser-x509crl` the build fails at first use ("No implementation found for ICMSUtils / ICRLUtils", SL-R-1 finding A) | The reference ETSI implementation (SL-D-7). The PDFBox backend is used for PDF object handling; `dss-pades-openpdf` is **excluded** so the backend is never chosen by classpath order |
| Metrics | Micrometer with the Prometheus registry, meters named so the exported names match the registry exactly | Exposes `platform_*` names under the Observability Standard (§12) |
| Logging | Logback with `logstash-logback-encoder` (Apache-2.0): one JSON object per line, the Standard's field names | Same log shape as the Go services (§12.6) |
| Tracing | OpenTelemetry Java agent, body capture disabled | Same collector as the Go services |
| Mesh | Istio sidecar injection on the namespace | mTLS and caller authorization (AUG-OQ-2, §10.4). The application itself serves plain HTTP on the pod network |
| Build | Maven, with the Maven Wrapper | EU DSS documents Maven builds; the BOM pins every DSS module together |
| Image | Distroless Java 21 base, non-root, read-only root filesystem | Smallest attack surface (§17) |

### 3.2 Request path

```mermaid
sequenceDiagram
    participant L as platform-sealing (in adopter pod)
    participant A as platform-pades-augmenter
    participant D as EU DSS (in-process)
    participant O as Platform PKI OCSP
    participant C as Platform PKI CRL
    L->>A: POST /v1/extend (B-T PDF; Istio mTLS sidecar to sidecar)
    A->>A: size, content type, concurrency slot
    A->>D: validate shape: one signature, B-T, timestamp, no DSS
    A->>D: extendDocument(PAdES_BASELINE_LT)
    D->>O: OCSP for signer leaf and TSA leaf (allowlisted URLs)
    O-->>D: signed responses
    D->>C: Root CRL (allowlisted URL, cached until nextUpdate)
    C-->>D: signed CRL
    D->>D: alerts: revoked, missing, not after best signature time
    D-->>A: B-LT PDF
    A->>A: self-check: input is a byte prefix, one appended update
    A-->>L: 200 application/pdf (B-LT)
```

### 3.3 Repository layout

```
platform-pades-augmenter/
├── docs/
│   ├── lld/platform-pades-augmenter-lld.md
│   ├── architecture/mermaid/*.mmd
│   └── observability/{metric-registry.md, runbooks.md}
├── src/main/java/ae/bcbpsolutions/platform/augmenter/
│   ├── api/            # ExtendController, ErrorBody, exception handlers
│   ├── extend/         # ExtendService: shape check, DSS call, self-check
│   ├── dss/            # EU DSS wiring: verifier, sources, alerts, PAdES service
│   ├── pki/            # AllowlistDataLoader, CRL cache
│   ├── limits/         # ConcurrencyGate, size limits
│   ├── config/         # typed configuration, startup validation
│   └── observability/  # metrics, log redaction
├── src/main/resources/ # application.yaml, logback.xml (no body logging)
├── src/test/java/...   # unit, integration, contract (§15)
├── src/test/resources/testdata/  # B-T fixtures from platform-sealing sealtest, golden outputs
├── deploy/             # Helm chart or Kustomize: Deployment, Service, NetworkPolicy, PDB, HPA, ServiceMonitor
├── Dockerfile
├── mvnw, pom.xml
├── .gitignore          # Java/Maven (replaces the Go template currently in the repo)
└── README.md, CHANGELOG.md, SECURITY.md, THIRD-PARTY-NOTICES.md
```

The base package `ae.bcbpsolutions.platform.augmenter` is the company domain `bcbpsolutions.ae` reversed, and is the convention for every future Java platform service (AUG-OQ-3).

---

## 4. API Contract

This is the contract of `platform-sealing` §1.10. The library's `pkg/augment` client is the only caller.

### 4.1 `POST /v1/extend`

| Item | Value |
|---|---|
| Transport | Plain HTTP from the caller's application to its own Istio sidecar; **mTLS between the sidecars** (STRICT); plain HTTP from this pod's sidecar to the application on `AUGMENTER_PORT`. The application never terminates TLS |
| Request body | The B-T PDF, `Content-Type: application/pdf` |
| Request size | ≤ `AUGMENTER_MAX_PDF_BYTES` (default 64 MiB, equal to `platform-sealing` `WithMaxPDFSize`) |
| Success | `200 OK`, `Content-Type: application/pdf`, body = the B-LT PDF. Body length ≤ input + 1 MiB (`platform-sealing` `WithMaxDSSSize`) |
| Headers | `traceparent` is honoured. No custom headers are required |
| Idempotency | Not idempotent in bytes: each call fetches fresh OCSP responses, so two calls give two different DSS updates over the same signed revision. Both are valid. The caller retries the whole call on a 5xx |
| Timeout | The caller's budget is 3 s per call with one retry (`platform-sealing` `AUGMENTER_TIMEOUT`). The service aims to answer within 2 s at p99 (§12.3) and abandons work when the client disconnects |

### 4.2 Error body

Every non-200 response has `Content-Type: application/json`:

```json
{
  "code": "revoked",
  "chain": "signer",
  "message": "certificate in the signer chain is revoked"
}
```

| Field | Values | Notes |
|---|---|---|
| `code` | `revoked`, `evidence_unavailable`, `bad_input`, `unavailable` | Stable, part of the contract (§8) |
| `chain` | `signer`, `tsa` | Present only with `revoked` |
| `message` | Short English text | For operators. Never contains document content, certificate subject details beyond serial and issuer, or evidence bytes. Never parsed by the caller |

`unavailable` is a generic 503 (overload, shutdown, internal fault). `platform-sealing` treats any 5xx it does not recognise as `augmenter_unavailable`, so this code needs no change on the library side.

### 4.3 Operational endpoints

| Endpoint | Purpose | Exposure |
|---|---|---|
| `GET /healthz` | Liveness: the JVM answers | Kubelet only |
| `GET /readyz` | Readiness: configuration valid, trust roots loaded, DSS service built, not shutting down. **Does not** call the PKI (a PKI outage must not take every pod out of service and hide the cause) | Kubelet only |
| `GET /metrics` | Prometheus scrape | Monitoring namespace only |

All three run on a separate management port (`AUGMENTER_MANAGEMENT_PORT`), not on the API port.

---

## 5. Extension Flow

For each `POST /v1/extend`:

1. **Admit.** Check `Content-Type` and `Content-Length` (≤ `AUGMENTER_MAX_PDF_BYTES`, else `bad_input` / 413). Take a concurrency slot (§9.1); none free within `AUGMENTER_QUEUE_WAIT` → `unavailable` / 503.
2. **Read** the body into memory with a hard byte cap, even when `Content-Length` lies.
3. **Check the shape** with EU DSS (`PDFDocumentValidator` or the equivalent in the pinned release):
   - the document parses (else `bad_input`);
   - it contains **exactly one** signature (else `bad_input`);
   - that signature is PAdES-B-T: it has a signature timestamp token (else `bad_input`);
   - the document has **no** DSS yet (else `bad_input`: re-extension is not part of v0).
4. **Note T.** The signature timestamp's `genTime` is the best signature time EU DSS uses for the freshness rule (§7.1).
5. **Extend.** `PAdESService.extendDocument(document, parameters)` with `SignatureLevel.PAdES_BASELINE_LT` and the certificate verifier of §6.2. EU DSS fetches the evidence through the allowlisted sources (§6.3) and appends the DSS and VRI.
6. **Map alerts.** A revoked or `unknown` certificate → `revoked` with the chain (§8.2). Missing or stale evidence, or a PKI fetch failure → `evidence_unavailable`.
7. **Serialize** the extended document to bytes.
7a. **Leaf OCSP freshness.** Read the two OCSP responses from the new DSS and require, for the signer leaf and the TSA leaf, `producedAt ≥ T − 60 s` (§7.1). A failure is `evidence_unavailable`, `reason="stale_evidence"`: the caller retries once, which fetches fresh responses. This check exists because the EU DSS alert in §6.2 cannot be made to throw for leaves only.
8. **Self-check (AUG-P2).** The output starts with the exact input bytes, and after them there is exactly one incremental update (one new `startxref` / `%%EOF`). A failure here is a defect: `unavailable` / 500, logged at error level with sizes only, and counted (`reason="self_check_failed"`). The full allowlist and LT verification are `platform-sealing`'s job (§7.5.4) and are not duplicated here.
9. **Answer** `200` with the B-LT PDF. Release the slot and drop every reference to the input and output.

On client disconnect or deadline at any step, abandon the work and release the slot. In-flight OCSP and CRL calls are cancelled where the HTTP client allows it.

---

## 6. EU DSS Configuration

All names are verified against EU DSS 6.5.1 (Javadoc, then compiled and run in the AUG-R-1 spike, rev 0.8).

### 6.1 PAdES service and parameters

```java
CommonCertificateVerifier verifier = ...;                      // §6.2
PAdESService service = new PAdESService(verifier);             // ✓ eu.europa.esig.dss.pades.signature.PAdESService
service.setPdfObjFactory(new PdfBoxNativeObjectFactory());     // ✓ setPdfObjFactory(IPdfObjFactory); ✓ PDFBox 3.0.8 native factory (SL-R-1 spike)
service.setTspSource(new RefusingTSPSource());                 // ✓ mandatory in 6.5.1 even for B-LT (SL-R-1 finding B); always throws

PAdESSignatureParameters params = new PAdESSignatureParameters(); // ✓ eu.europa.esig.dss.pades.PAdESSignatureParameters
params.setSignatureLevel(SignatureLevel.PAdES_BASELINE_LT);       // ✓ eu.europa.esig.dss.enumerations.SignatureLevel
params.setIncludeVRIDictionary(true);                             // ✓ default is false: REQUIRED, see below

DSSDocument out = service.extendDocument(in, params);             // ✓ DSSDocument extendDocument(DSSDocument, PAdESSignatureParameters)
```

- One `PAdESService` per process, built at startup. Confirm thread safety for 6.5.1 in AUG-OQ-4, or build one per request.
- **The PDF backend is set explicitly** with `setPdfObjFactory`, not left to `ServiceLoaderPdfObjFactory`, so the written objects cannot change because of what is on the classpath (§7.2, SL-R-1).
- **`setIncludeVRIDictionary(true)` is required.** EU DSS 6.x defaults it to `false` and would write a DSS without a VRI. `platform-sealing` §7.5.2 specifies a VRI entry per signature. The library's verifier does not depend on VRI, but the output contract and the SL-R-1 fixture include it.
- No signing parameters (no key, no signing certificate) are set, because this is extension only.
- **A `TSPSource` is configured but always refuses.** EU DSS 6.5.1 requires one even for B-LT extension (the `PAdESLevelBaselineT` constructor), although extension does not call it (SL-R-1 finding B). `RefusingTSPSource` throws on any call, so a request that would need a new timestamp fails as a defect (`unavailable`, `reason="internal"`) instead of reaching any TSA. This service still has no TSA egress.

### 6.2 Certificate verifier and alerts

`CommonCertificateVerifier` (✓ `eu.europa.esig.dss.spi.validation.CommonCertificateVerifier`) configured so that every policy breach **throws** instead of logging:

| Setting | Value | Enforces |
|---|---|---|
| Trusted certificate source | ✓ `setTrustedCertSources(...)` with a `CommonTrustedCertificateSource` (✓ `eu.europa.esig.dss.spi.x509`) holding **only** the Platform Root CA from `AUGMENTER_TRUST_ROOTS_FILE` | Same anchor as `platform-sealing`'s signing and timestamp bundles (§1.10 Trust) |
| Adjunct certificate source | ✓ `setAdjunctCertSources(...)` with the Sealing Intermediate and TSA Intermediate from `AUGMENTER_TRUST_INTERMEDIATES_FILE` | Path building when a chain is incomplete |
| OCSP source | ✓ `setOcspSource(...)` with an `OnlineOCSPSource` (✓ `eu.europa.esig.dss.service.ocsp`) over the allowlisted data loader (§6.3), **no cache** | `platform-sealing` §7.5.1 rule 1 (a fresh response per seal) |
| CRL source | ✓ `setCrlSource(...)` with an `OnlineCRLSource` (✓ `eu.europa.esig.dss.service.crl`) over the allowlisted data loader, wrapped in the in-memory CRL cache (§6.4) | §7.5.1 rule 2 |
| AIA source | ✓ `setAIASource(null)`: disabled (intermediates come from the adjunct source) | No certificate fetches from arbitrary URLs |
| Alert on revoked certificate | ✓ `ExceptionOnStatusAlert` subclass that records the DSS ids it names (§8.2). Fires only for the signature's own chain | §7.5.1 rule 3 |
| Alert on missing revocation data ✓ | `ExceptionOnStatusAlert` | §7.5.1 rule 4 |
| Alert on no revocation after best signature time ✓ (and alert on uncovered POE) | **`SilentOnStatusAlert`** (rev 0.8; log-only is replaced by silent, the recorder logs) | The alert also fires for the Root CRL, whose `thisUpdate` always precedes the signature (SL-R-1 finding D), so throwing would fail every extension. Leaf freshness is enforced by the post-extension check in §5 step 7a instead |
| Alert on invalid timestamp ✓ | `ExceptionOnStatusAlert` | Input shape (§5 step 3) |
| Check revocation for untrusted chains ✓ `setCheckRevocationForUntrustedChains` | `false` | Only chains to the Platform Root are extended; others fail |

### 6.3 Allowlisted data loader

All network access by EU DSS goes through one `AllowlistDataLoader`. It wraps the EU DSS `CommonsDataLoader` and `OCSPDataLoader`:

- Refuses any URL whose scheme, host and path prefix is not in `AUGMENTER_PKI_URL_PREFIXES`. The refusal surfaces as missing evidence (`evidence_unavailable`) and is counted as `reason="url_not_allowed"`. This implements `platform-sealing` §7.5.1 rule 5 together with the egress NetworkPolicy (§10.3).
- **The PKI is OpenBao PKI, reached over OpenBao's own TLS** (`platform-sealing` SL-D-8: OpenBao terminates TLS itself and runs outside the mesh). The AIA and CDP URLs in Platform certificates are therefore `https://` OpenBao URLs (`/v1/<pki-mount>/ocsp`, `/v1/<pki-mount>/crl`), and the data loader verifies OpenBao's server certificate against `AUGMENTER_PKI_CA_FILE`, the same CA as `platform-sealing`'s `OPENBAO_CA_FILE`. No system trust store is used for these calls.
- OpenBao's PKI OCSP and CRL endpoints are unauthenticated, so the service holds **no OpenBao token** and needs no OpenBao role.
- `http` URLs are accepted only if they are under an allowed prefix; OCSP responses and CRLs are signed, so integrity does not depend on the transport. With OpenBao as the PKI, all prefixes are `https`.
- Timeouts: connect 500 ms, read `AUGMENTER_PKI_TIMEOUT` (default 800 ms). One retry on a connection error or 5xx. Redirects refused.
- Response size caps: OCSP 64 KiB, CRL `AUGMENTER_MAX_CRL_BYTES` (default 10 MiB).
- No proxy unless `AUGMENTER_HTTP_PROXY` is set.

### 6.4 CRL cache

- In memory, keyed by URL, holding the parsed CRL until its `nextUpdate`, with a 60 s safety margin.
- Bounded (`AUGMENTER_CRL_CACHE_ENTRIES`, default 32). The Platform needs one Root CRL, so the bound is a guard, not a tuning knob.
- Concurrent misses for the same URL collapse into one fetch.
- OCSP responses are **never** cached (§6.2).

---

## 7. Evidence Policy and Output Rules

### 7.1 Evidence policy (implements `platform-sealing` §7.5.1)

| Certificate | Evidence | Acceptance |
|---|---|---|
| Sealing leaf (signer) | OCSP from its AIA URL | Signed by the Sealing Intermediate or a delegated responder it issued (`id-kp-OCSPSigning`); not SHA-1; status `good`; **`producedAt ≥ T − 60 s`** (checked in §5 step 7a). The 60 s tolerance covers OCSP responders that truncate `producedAt` to the minute, as Go's `ocsp.CreateResponse` does (`platform-sealing` delta #23); OpenBao's real granularity is checked in the dev end-to-end run |
| TSA leaf | OCSP from its AIA URL | Same, against the TSA Intermediate |
| Sealing Intermediate, TSA Intermediate | Root CRL from their CDP URL | Signed by the Root; current at fetch (`thisUpdate ≤ now < nextUpdate`); serial not listed |
| Platform Root | None | Trust anchor |
| Delegated OCSP responder with `id-pkix-ocsp-nocheck` | None | Per RFC 6960 |

There is no fallback from OCSP to CRL for the leaves (§7.5.1 rule 4 of `platform-sealing`).

**SHA-1.** EU DSS's validation policy must reject SHA-1-based signatures on OCSP responses and CRLs. Confirm in AUG-OQ-4 that the default cryptographic constraints do so for the pinned release; if not, supply a custom constraints file.

### 7.2 Output rules (implements `platform-sealing` §7.5.2)

- Exactly **one** incremental update is appended. The signed revision is never rewritten (self-check, §5 step 8).
- The update holds the new catalog revision with `/DSS`, the DSS dictionary (`/Certs`, `/OCSPs`, `/CRLs`), the VRI dictionary for the signature, and their streams.
- **Observed (SL-R-1, classic-xref input).** One update with a classic xref table and `/Prev`; the catalog rewritten under the same number with exactly one added key, `/DSS`; no `/Extensions` (ESIC); a DSS without `/Type`, holding `/Certs` (5), `/CRLs` (1), `/OCSPs` (2) and `/VRI`; one VRI entry keyed by the upper-case hex SHA-1 of the whole `/Contents` value including its zero padding, with `/Cert`, `/CRL`, `/OCSP` and no `/TU`; streams with `/Length` only; `/ID` added to the trailer when the input had none; the Info object not rewritten. **Pending:** the run on an input whose signed revision uses xref streams and object streams (`platform-sealing` fixture `tender-sample-objstm.pdf`).
- **Original provisional note (SL-R-1).** The exact objects stock EU DSS writes (for example `/Extensions`, an `/Info` update, an xref stream, object streams) are not yet observed. The `platform-sealing` spike captures them against the release pinned here, and both LLDs are aligned to that output. **This service must not add, remove or change any object beyond what EU DSS writes at that pinned release.** Any EU DSS upgrade that changes the written objects is a contract change: re-run the spike, update both LLDs, and release both sides together (§17.3).

---

## 8. Error Mapping

### 8.1 Codes

| Condition | HTTP | `code` | `platform-sealing` maps to (§7.5.4) |
|---|---|---|---|
| Not a PDF, unparseable, wrong content type, too large, zero or several signatures, no signature timestamp, DSS already present | 400 (413 for size) | `bad_input` | `ErrSealingUnavailable`, `augment_invalid` (a defect: the library only sends PDFs it has just verified) |
| A certificate in the signer chain is revoked or `unknown` | 422 | `revoked`, `chain: signer` | `ErrSealingUnavailable`, `cert_revoked` |
| A certificate in the TSA chain is revoked or `unknown` | 422 | `revoked`, `chain: tsa` | `ErrTimestampUnavailable`, `cert_revoked` |
| Evidence missing, stale (`producedAt < T − 60 s`), refused by the allowlist, PKI unreachable or erroring after the retry, response invalid | 503 | `evidence_unavailable` | `ErrRevocationUnavailable`, `revocation_unavailable` |
| No concurrency slot, shutting down, self-check failure, unexpected exception | 503 (500 for self-check and unexpected) | `unavailable` | `ErrRevocationUnavailable`, `augmenter_unavailable` |

A 4xx is never retried by the caller. A 5xx is retried once.

### 8.2 Classifying `revoked` by chain

**Mechanism (rev 0.8, AUG-OQ-8 closed): a request-scoped recorder, no second validator run.** The OCSP and CRL sources are wrapped by decorators that record, per request, each certificate's OCSP status and `producedAt` and every serial listed in a CRL. The shape check (§5 step 3) records the two chains (`signer`: CMS certificates; `tsa`: timestamp-token certificates not already in it) with DSS id and serial. After the DSS call, on success and on failure: (1) any OCSP status other than good, or a CRL entry for a chain certificate, is `revoked` for that chain; (2) an end-entity OCSP `producedAt < T − 60 s` is `evidence_unavailable` (`stale_evidence`); (3) only otherwise the DSS alert is mapped: revoked alert to `revoked` (DSS ids equal `CertificateToken.getDSSIdAsString()`), missing alert to `evidence_unavailable`, invalid timestamp to `bad_input`. This is needed because EU DSS 6.5.1 misses a revoked or unknown TSA leaf and stale OCSP, and reports a revoked intermediate only as missing for the leaf.

---

## 9. Concurrency, Limits and Failure Handling

### 9.1 Concurrency and memory

- A `ConcurrencyGate` (a semaphore) admits at most `AUGMENTER_MAX_CONCURRENT` requests per pod (default 8). Waiting is bounded by `AUGMENTER_QUEUE_WAIT` (default 200 ms), then `unavailable`.
- Memory per request is bounded by about 5× the PDF size (input, parsed document, extended document, output buffer, response). With 64 MiB PDFs and 8 slots, the worst case is about 2.5 GiB. The heap is sized for the realistic case, because Tender's rendered PDFs are far smaller (AUG-OQ-5 benchmark): start at `-Xmx2g`, container limit 3 GiB, and lower `AUGMENTER_MAX_CONCURRENT` if the benchmark shows pressure.
- `-XX:+ExitOnOutOfMemoryError`; **heap dumps disabled** (`-XX:-HeapDumpOnOutOfMemoryError`), because a heap dump would contain tender documents (§11).

### 9.2 Failure scenarios

| Scenario | Behaviour | Caller sees |
|---|---|---|
| OCSP responder down (OpenBao PKI unavailable or sealed) | Retry once, then `evidence_unavailable` | `ErrRevocationUnavailable`; no PDF seal |
| OpenBao server certificate not verifiable with `AUGMENTER_PKI_CA_FILE` (CA rotated, file stale) | `evidence_unavailable`, `reason="pki_tls"` | `ErrRevocationUnavailable`; update the ConfigMap and roll the Deployment |
| Root CRL endpoint down, cached CRL still current | Served from cache | Success |
| Root CRL endpoint down, cache expired | `evidence_unavailable` | `ErrRevocationUnavailable` |
| OCSP `producedAt` more than 60 s before T (responder clock or cache upstream) | `evidence_unavailable`, `reason="stale_evidence"` | `ErrRevocationUnavailable` |
| Certificate revoked | `revoked` with chain | `cert_revoked`, no retry |
| Pod overloaded | `unavailable` | One retry, possibly on another pod |
| Pod terminating | Readiness turns false first; in-flight requests finish within the grace period (30 s); new ones get `unavailable` | One retry on another pod |
| EU DSS throws something unexpected | `unavailable` / 500, error log without content | One retry |

### 9.3 Degradation

The service is **fail-closed by design**: without evidence there is no B-LT, and `platform-sealing` returns no PDF. Record seals and anchors in `platform-sealing` do not depend on this service.

---

## 10. Security

### 10.1 Trust boundaries

| Boundary | Control |
|---|---|
| Caller → service | Istio mTLS, STRICT (no plaintext accepted by the sidecar). Caller authorization by an Istio `AuthorizationPolicy` that allows only the adopting services' ServiceAccount principals to `POST /v1/extend` (§10.4). NetworkPolicy ingress only from adopter namespaces on the API port, as defence in depth |
| Service → Platform PKI (OpenBao PKI) | TLS terminated by OpenBao, server certificate verified against `AUGMENTER_PKI_CA_FILE`; no OpenBao token (unauthenticated OCSP and CRL endpoints). Istio passes the TLS connection through (§10.4). Egress NetworkPolicy to the OpenBao service only on its API port, plus the URL-prefix allowlist (§6.3). No other egress (no internet) |
| Monitoring → service | Management port only, from the monitoring namespace |
| Output | Not trusted by the caller (`platform-sealing` SL-INV-13). The service cannot forge signatures (it holds no key) and cannot alter the signed revision unnoticed |

### 10.2 Threats

| Threat | Control |
|---|---|
| Certificate-driven request to arbitrary hosts (SSRF) | URL-prefix allowlist and egress NetworkPolicy; AIA fetching disabled |
| Malicious or malformed PDF exhausting memory or CPU | Byte caps before parsing, one signature only, concurrency gate, request deadline, `ExitOnOutOfMemoryError`, fuzzing of the shape check (§15.4) |
| Unauthorized caller using the service to probe the PKI or process documents | Istio `AuthorizationPolicy` on the caller's mTLS principal, STRICT `PeerAuthentication`, NetworkPolicy |
| Document leakage through logs, traces, metrics, heap dumps or temp files | §11 |
| Tampering with the signed revision | Self-check (§5 step 8) and the caller's own check |
| Stale "good" evidence | No OCSP cache; leaf `producedAt ≥ T − 60 s` checked after extension (§5 step 7a) |
| Vulnerable dependency (PDFBox, BouncyCastle, Spring) | Pinned BOMs, dependency and image scanning as blocking gates (§17) |

### 10.3 Network policy summary

- **Ingress:** API port from namespaces labelled as sealing adopters; management port from the monitoring namespace.
- **Egress:** DNS; the OpenBao service on its API port (PKI OCSP and CRL only, enforced by the URL-prefix allowlist); the OpenTelemetry collector. Nothing else.

### 10.4 Istio configuration (AUG-OQ-2)

| Resource | Setting |
|---|---|
| Sidecar injection | Enabled on this service's namespace; `holdApplicationUntilProxyStarts: true` so the app never starts before its proxy |
| `PeerAuthentication` | `mtls.mode: STRICT` for the workload. The management port is set `PERMISSIVE` (or excluded from interception) only if the kubelet probes and Prometheus scraping need it; Istio's probe rewrite is used for `/healthz` and `/readyz` |
| `AuthorizationPolicy` (ALLOW) | `principals`: `cluster.local/ns/<adopter-namespace>/sa/<adopter-serviceaccount>` for each adopting service (today the Tender Service); `to.operation`: `methods: ["POST"]`, `paths: ["/v1/extend"]`, `ports: [AUGMENTER_PORT]`. Everything else on the API port is denied, because an ALLOW policy denies all unmatched requests |
| `AuthorizationPolicy` (management) | Allow the monitoring namespace's Prometheus principal to `GET /metrics` on the management port |
| `Sidecar` (egress) | `outboundTrafficPolicy: REGISTRY_ONLY`; `egress.hosts` limited to the OpenBao service and the OpenTelemetry collector |
| `ServiceEntry` (OpenBao) | OpenBao runs outside the mesh (`platform-sealing` SL-D-8): a `ServiceEntry` for the OpenBao host and API port with `protocol: TLS` (or `HTTPS`), `resolution: DNS`, `location: MESH_INTERNAL` if it is an in-cluster Service. A `DestinationRule` for that host with `tls.mode: DISABLE`, so the sidecar does **not** wrap OpenBao's TLS in Istio mTLS; the application's TLS connection to OpenBao passes through unchanged |
| `DestinationRule` (from callers) | `trafficPolicy.tls.mode: ISTIO_MUTUAL` toward this service; connection-pool limits aligned with `AUGMENTER_MAX_CONCURRENT` × replicas |
| Draining | Istio `terminationDrainDuration` at least the in-flight drain time (§14.1) |

The application does **not** check caller identity itself. If Istio is ever removed from this path, in-app TLS with a SPIFFE or SAN check becomes mandatory before the change ships.

---

## 11. Data Handling and Privacy

The B-T PDFs this service receives are tender documents. SL-D-7 accepts that one service briefly holds them, on these conditions:

1. **Memory only.** No document byte is written to disk: read-only root filesystem, no temp files (EU DSS and PDFBox configured for in-memory handling; any library temp directory is an `emptyDir` with `medium: Memory`, size-limited and checked empty in tests).
2. **No persistence.** No database, no object store, no document cache.
3. **No bodies in telemetry.** Request and response bodies are never logged, traced or attached to metrics. The OpenTelemetry agent's HTTP body capture is off. The Logback configuration has no appender that can print request content. EU DSS's own logging is limited to `WARN` and checked by a test that seals a document with a recognisable marker string and asserts the marker appears in no log line (§15.1).
4. **No heap dumps** (§9.1), and core dumps disabled in the container.
5. **Log fields** are limited to: request id, trace id, outcome, `code`, `reason`, input and output sizes, duration, and for `revoked` the affected certificate's serial and issuer.
6. **Retention.** Nothing is retained after the response.

---

## 12. Observability

### 12.1 Identity

`domain`, `service` and `environment` are read from **the same environment variables `platform-gincommon` reads**, with the same precedence and value rules, so the platform has one identity mechanism. They are applied as Micrometer common tags on every metric, as OpenTelemetry resource attributes, and as fields on every log line. This service sets no identity of its own beyond those variables (AUG-OQ-3).

### 12.2 Metrics (proposed; need governance ratification)

Meters are named so Micrometer's Prometheus export matches the registry exactly (for example `platform.pades.augment.requests` exports as `platform_pades_augment_requests_total`). Histogram buckets are the Standard's, not Micrometer's defaults. Spring's default `http.server.requests` metric is turned off; the service emits instead the HTTP server metric `platform-gincommon`'s middleware emits, under the same names and labels, so platform dashboards work unchanged. Micrometer's `jvm_*` and `process_*` binders stay on as runtime metrics that governance permits outside the `platform_*` rule (AUG-OQ-3). Registry entries for this service live in `docs/observability/metric-registry.md`.


| Metric | Type | Labels | Meaning |
|---|---|---|---|
| `platform_pades_augment_requests_total` | Counter | `outcome` (`ok`, `error`), `code` (`revoked`, `evidence_unavailable`, `bad_input`, `unavailable`, or empty), `reason` | One per request |
| `platform_pades_augment_duration_seconds` | Histogram | `outcome` | Request wall time |
| `platform_pades_augment_inflight` | Gauge | — | Requests holding a slot |
| `platform_dependency_request_seconds` | Histogram (shared) | `dependency` (`ocsp`, `crl`), `operation`, `outcome` | PKI call latency |
| `platform_pades_augment_crl_cache_entries` | Gauge | — | Cached CRLs |

`reason` values (bounded): `url_not_allowed`, `pki_tls`, `stale_evidence`, `pki_unreachable`, `pki_invalid_response`, `revoked_signer`, `revoked_tsa`, `bad_pdf`, `too_large`, `signature_count`, `no_timestamp`, `dss_present`, `busy`, `self_check_failed`, `internal`. No tenant, document or certificate identifier is ever a label.

### 12.3 SLO (proposed)

| SLI | Target |
|---|---|
| Availability (non-5xx share, excluding declared PKI outages) | 99.9 % / 30 d, equal to the TSA's target (`platform-sealing` §1.10) |
| Latency | p95 ≤ 1 s, p99 ≤ 2 s (inside the caller's 3 s per-call budget) |

### 12.4 Alerts (proposed)

| Alert | Condition | Runbook |
|---|---|---|
| `PadesAugmenterEvidenceFailing` | `code="evidence_unavailable"` rate > 20 % over 5 min | Check the PKI OCSP responders and the Root CRL `nextUpdate`, egress policy, and `AUGMENTER_PKI_URL_PREFIXES` |
| `PadesAugmenterRevoked` | any `code="revoked"` | A Platform certificate is revoked: Platform Security incident |
| `PadesAugmenterSelfCheckFailed` | any `reason="self_check_failed"` | Defect or EU DSS behaviour change: page the owning team, check the recent release |
| `PadesAugmenterSaturated` | `inflight` at `AUGMENTER_MAX_CONCURRENT` for 5 min | Scale out, or investigate slow PKI calls |

### 12.5 Tracing

One server span per request (`augmenter.extend`), with child spans for each OCSP and CRL call (`augmenter.ocsp`, `augmenter.crl`). Attributes: `outcome`, `code`, `reason`, sizes. No document content, no certificate subjects.

### 12.6 Conformance with the Observability Standard

Accepted by Observability governance on 2026-12-11 (AUG-OQ-3). **Conformance is judged on outputs** (metric names and labels, identity values, log fields, trace attributes), not on which library produces them. The Standard gains a short "Services not written in Go" section saying so; this service is its first case.

| Signal | How it is produced | CI check (blocking) |
|---|---|---|
| Metrics | Micrometer, §12.2 | Start the service in an integration test, scrape `/metrics`, and run `metricslint` against the registry on the scraped output. `metricslint` gains a mode that reads Prometheus scrape output (a `platform-gincommon` task) |
| Logs | Logback + `logstash-logback-encoder`: the Standard's field names, the Go logger's output as the reference; trace and span ids from the OpenTelemetry context; never request content (§11) | Capture log lines from the test flows and validate each against the JSON Schema of the Standard's log fields, published from `platform-gincommon` |
| Traces | OpenTelemetry Java agent: identity resource attributes, the §12.5 span names, no body capture | Export spans to an in-memory exporter and assert identity attributes, span names, and that no forbidden attribute appears |

---

## 13. Configuration

| Variable | Meaning | Default |
|---|---|---|
| *(identity)* | `domain`, `service`, `environment` from the same variables `platform-gincommon` reads (§12.1) | Required |
| `AUGMENTER_PORT` | API port, plain HTTP behind the Istio sidecar | `8080` |
| `AUGMENTER_MANAGEMENT_PORT` | Health and metrics | `9090` |
| `AUGMENTER_TRUST_ROOTS_FILE` | Platform Root CA PEM | Required |
| `AUGMENTER_TRUST_INTERMEDIATES_FILE` | Sealing and TSA Intermediate PEMs | Required |
| `AUGMENTER_PKI_URL_PREFIXES` | Comma-separated allowed OCSP and CRL URL prefixes, for example `https://openbao.<ns>.svc:8200/v1/<sealing-int-pki>/,https://openbao.<ns>.svc:8200/v1/<tsa-int-pki>/,https://openbao.<ns>.svc:8200/v1/<root-pki>/` | Required |
| `AUGMENTER_PKI_CA_FILE` | OpenBao's server CA (PEM), the same file `platform-sealing` reads as `OPENBAO_CA_FILE` | Required |
| `AUGMENTER_PKI_TIMEOUT` | Read timeout per PKI call | `800ms` |
| `AUGMENTER_MAX_PDF_BYTES` | Request limit | `67108864` (64 MiB) |
| `AUGMENTER_MAX_CRL_BYTES` | CRL response limit | `10485760` |
| `AUGMENTER_CRL_CACHE_ENTRIES` | CRL cache bound | `32` |
| `AUGMENTER_MAX_CONCURRENT` | Slots per pod | `8` |
| `AUGMENTER_QUEUE_WAIT` | Wait for a slot | `200ms` |
| `AUGMENTER_REQUEST_DEADLINE` | Server-side cap per request | `2500ms` |
| `AUGMENTER_HTTP_PROXY` | Egress proxy for PKI calls | Empty |

**Startup validation (fail fast):** required variables present; trust files and `AUGMENTER_PKI_CA_FILE` parse and contain at least one certificate each; every `https` prefix host is verifiable with `AUGMENTER_PKI_CA_FILE` (no connection is made at startup; this is a configuration check only); the roots file holds only self-signed CA certificates and the intermediates file none; every URL prefix is absolute; `AUGMENTER_REQUEST_DEADLINE` is below the caller's 3 s. Any failure stops the pod before readiness.

---

## 14. Deployment and Operations

### 14.1 Kubernetes objects

| Object | Setting |
|---|---|
| Deployment | ≥ 2 replicas in PROD and UAT (1 in DEV), spread across zones; non-root, read-only root filesystem, no privilege escalation, all capabilities dropped |
| Resources | Requests: 500m CPU, 2.5 GiB memory. Limits: 3 GiB memory (no CPU limit, to avoid JVM throttling). Revisited after the benchmark (AUG-OQ-5) |
| JVM flags | `-Xmx2g -XX:+ExitOnOutOfMemoryError -XX:-HeapDumpOnOutOfMemoryError -XX:+UseG1GC` |
| PodDisruptionBudget | `minAvailable: 1` |
| HPA | On CPU 70 % and `inflight`, 2 to 6 replicas |
| Probes | Liveness `/healthz`, readiness `/readyz`, startup probe allowing JVM warm-up (60 s) |
| Termination | `terminationGracePeriodSeconds: 30`; readiness false on SIGTERM, then drain |
| Config | Trust PEMs and OpenBao's server CA (`AUGMENTER_PKI_CA_FILE`) from the same Platform-managed ConfigMaps as `platform-sealing`'s bundles and `OPENBAO_CA_FILE` |
| NetworkPolicy | §10.3 |
| Istio | `PeerAuthentication`, `AuthorizationPolicy`, `Sidecar`, `DestinationRule` as §10.4 |
| ServiceMonitor | Management port `/metrics` |

### 14.2 Endpoints per environment

| Environment | URL given to `platform-sealing` as `AUGMENTER_URL` |
|---|---|
| DEV | `http://platform-pades-augmenter.<platform-namespace>.svc.cluster.local:8080/v1/extend`: plain HTTP at the application, Istio mTLS on the wire (§4.1). Platform confirms the namespace |
| UAT | Platform supplied |
| PROD | Platform supplied |

### 14.3 Runbooks

| Situation | Action |
|---|---|
| `evidence_unavailable` spike | Call the OCSP URL from a debug pod in the same namespace; check the Root CRL's `nextUpdate`; check the egress policy and URL prefixes |
| `revoked` | Stop: a Platform certificate is revoked. Platform Security rotates the affected key (sealing) or TSA certificate. No retry helps |
| Trust root or intermediate rotation | Update the ConfigMap shared with `platform-sealing`, roll this Deployment, keep old roots for the retention period |
| EU DSS upgrade | §17.3 |

---

## 15. Testing Strategy

### 15.1 Unit tests

- Shape check: non-PDF, zero, two signatures, B-B without timestamp, existing DSS, oversized, lying `Content-Length`.
- Allowlist data loader: allowed and refused URLs, redirects refused, size caps, retry rules.
- CRL cache: expiry with margin, bound, single-flight.
- Error mapping (§8.1) for every row, including chain classification (§8.2).
- Self-check: input not a prefix, two appended updates.
- **No-content logging:** a document containing a marker string through every path, success and failure; the marker appears in no log line and no span attribute.

### 15.2 Integration tests (Testcontainers or in-JVM)

A test CA (Root, Sealing Intermediate, TSA Intermediate, leaves with AIA and CDP), an in-test OCSP responder and CRL server (BouncyCastle), and B-T PDFs produced by `platform-sealing`'s `sealtest` against the same CA (§15.3). Cases: success; responder down; responder returns `producedAt < T`; revoked signer; revoked TSA; `unknown`; SHA-1-signed OCSP response; CRL expired; CRL endpoint down with a cached CRL; URL outside the prefixes; concurrent requests at the gate limit; client disconnect mid-request.

### 15.3 Contract tests with `platform-sealing` (the key gate)

- **Fixtures in:** B-T PDFs and the test CA exported from `platform-sealing` (`sealtest.NewCA`, `sealtest.NewPDF` sealed through `sealtest.NewTransit` and `sealtest.NewTSA`), committed under `src/test/resources/testdata/`.
- **Fixtures out:** this service's B-LT output for each, committed and fed back into `platform-sealing`'s contract tests, where `§7.5.4` acceptance and `VerifyPDF` must pass on them.
- The SL-R-1 fixture `eudss-augmented.pdf` must be byte-reproducible from this service's code path for a fixed OCSP response and CRL (frozen evidence in the test harness), so any EU DSS change shows up as a diff.
- Interoperability: one output opens as an LTV-enabled valid signature in Adobe Acrobat with the test root trusted, and passes the EU DSS validator at B-LT level (`platform-sealing` §14.3 item 4).

### 15.4 Fuzz and robustness

Jazzer (or an equivalent) fuzzing of the shape check and the self-check with mutated PDFs from the fixture corpus: no crash beyond a mapped error, no hang past the deadline, no memory beyond the cap.

### 15.5 Load test

Before PROD: a sustained rate equal to 2× Tender's planned peak PDF seal rate with realistic PDF sizes, measuring p95, p99, heap and GC. The result sets §14.1 resources and `AUGMENTER_MAX_CONCURRENT` (AUG-OQ-5).

---

## 16. Open Questions and Sign-off Register

| ID | Question | Owner | Recommended answer | Closes when |
|---|---|---|---|---|
| AUG-OQ-1 | EU DSS licence and notices (`platform-sealing` SL-OQ-21: Apache-2.0 per the proposal, LGPL-2.1 per the `esig/dss` distribution as understood) | Legal, Platform | Confirm from the pinned release's LICENSE. If LGPL-2.1: use EU DSS unmodified as separate JARs (no shading or repackaging of DSS classes), include the licence text and a source offer in the image and in `THIRD-PARTY-NOTICES.md` | Legal records the licence and the notice text |
| AUG-OQ-2 | How mTLS and caller authorization are done | Platform | **Resolved 2026-12-11: Istio service mesh.** STRICT mTLS between sidecars; an `AuthorizationPolicy` allows only the adopter ServiceAccount principals to `POST /v1/extend`; the application serves plain HTTP and does no TLS or identity check of its own (§4.1, §10.4) | Closed. Remaining action: Platform lists the adopter principals per environment |
| AUG-OQ-3 | Java conventions and Observability Standard conformance | Platform, Observability governance | **Resolved 2026-12-11 (governance accepted).** Coordinates `ae.bcbpsolutions.platform:platform-pades-augmenter`, base package `ae.bcbpsolutions.platform.augmenter`; conformance judged on outputs with identity from `platform-gincommon`'s variables and three blocking CI checks (§12.1, §12.2, §12.6, §17.1) | Closed. **Tasks:** governance adds the "Services not written in Go" section to the Standard; `platform-gincommon` adds the `metricslint` scrape mode and publishes the log-field JSON Schema; this service implements the §12.6 checks |
| AUG-OQ-4 | **Partly resolved 2026-12-10:** release pinned to 6.5.1; `PAdESService`, `extendDocument`, `PAdESSignatureParameters`, `SignatureLevel`, `setIncludeVRIDictionary` (default `false`), `CommonCertificateVerifier` with `setTrustedCertSources`, `setOcspSource`, `setCrlSource`, `OnlineOCSPSource`, `OnlineCRLSource`, `CommonTrustedCertificateSource` and `setPdfObjFactory` verified. **Remaining:** the ◻ names in §6 (alert setters and classes, adjunct and AIA sources, PDFBox factory class), alert behaviour, `PAdESService` thread safety, SHA-1 rejection, in-memory handling (no temp files), and the exact objects written (SL-R-1) | Platform | **Pinned and API verified (6.5.1). The remaining items are carried by accepted risk AUG-R-1** (below), closed by the shared spike | AUG-R-1 closes |
| AUG-OQ-5 | Sizing: heap, slots per pod, replicas, HPA thresholds | Platform | Start with §14.1 values; finalise from the §15.5 load test | Load test report |
| AUG-OQ-6 | Availability target and on-call ownership | Platform | **Resolved 2026-12-11.** Availability 99.9 % / 30 d, the same target as the TSA (§12.3). On-call: Platform's rota that covers the TSA and OpenBao, because this service is a hard dependency of every PDF seal; `PadesAugmenterEvidenceFailing` and `PadesAugmenterSelfCheckFailed` page that rota | Closed |
| AUG-OQ-7 | B-LTA later (`platform-sealing` SL-OQ-20): new endpoint or parameter, TSP source configuration | Platform | Deferred. Add `POST /v1/extend?level=LTA` when SL-OQ-20 reopens; it needs a `TSPSource` pointing at the Platform TSA | Deferred until SL-OQ-20 reopens |
| AUG-OQ-8 | Classifying `revoked` as `signer` or `tsa`: from the EU DSS alert's certificate, or from a separate validation run | Platform | **Carried by accepted risk AUG-R-1.** Use the alert's certificate if 6.5.1 exposes it (one set of PKI calls); else one validator run sharing responses through a request-scoped source | AUG-R-1 closes |

**Accepted risks.**

| ID | Risk | Accepted | Mitigation and closure criterion | Owner |
|---|---|---|---|---|
| AUG-R-1 | The parts of §6 not yet verified against EU DSS 6.5.1 (the ◻ names: alert setters and classes, adjunct and AIA sources, the PDFBox factory class), and the behaviour behind them (`PAdESService` thread safety, SHA-1 rejection by the default cryptographic constraints, in-memory handling with no temp files, the alert's access to the affected certificate for AUG-OQ-8, and the exact objects written, `platform-sealing` SL-R-1), may differ from this LLD. If so, §6, §7.2 and §8.2 change | 2026-12-11, at sign-off preparation | One compile-and-run spike shared with `platform-sealing`'s SL-R-1 spike (`platform-sealing` §19.1 step 3), using 6.5.1, the PDFBox factory set explicitly, `setIncludeVRIDictionary(true)` and the §6.2 verifier. It compiles every ◻ name, exercises each alert against the §15.2 fault cases, runs concurrent extensions on one `PAdESService`, checks for temp files, and captures the written objects. Closes when the spike report is merged into this LLD (§6, §7.2, §8.2 updated, ◻ marks removed) and into `platform-sealing` §7.5.2 **Status 2026-12-11:** partly closed by the SL-R-1 spike: PDFBox factory, mandatory `TSPSource`, required DSS modules, fail-closed on missing revocation (`AlertException`), the freshness alert's behaviour, and the output shape for a classic-xref input are confirmed. **Remaining:** the other ◻ names, `PAdESService` thread safety, SHA-1 rejection, temp files, the alert's access to the affected certificate (AUG-OQ-8), and the object-stream input run | Platform |

**Gating.** No open item blocks implementation. AUG-R-1 must close before the §6 wiring and the §8.2 classification are coded beyond the spike. AUG-OQ-1 (licence) must close before the first production deployment.

**Sign-off.** Approved for implementation on 2026-12-11, rev 0.6, on the owner's instruction. Named approvers complete the table.

| Role | Name | Decision | Date |
|---|---|---|---|
| Platform (owner) | _to be completed_ | Approved | 2026-12-11 |
| Platform Security | _to be completed_ | Approved | 2026-12-11 |
| `platform-sealing` maintainers (contract owner) | _to be completed_ | Approved | 2026-12-11 |

**Open at sign-off (owned, not blocking implementation):** AUG-OQ-1 (licence; must close before the first production deployment), AUG-OQ-5 (sizing; from the §15.5 load test), AUG-OQ-7 (B-LTA; deferred), AUG-R-1 (shared EU DSS spike; must close before the §6 wiring and §8.2 classification go beyond the spike). Any change to this LLD after sign-off is a new revision with its own row in the revision history.

---

## 17. Build, Release and Supply Chain

### 17.1 CI gates

| Gate | Detail |
|---|---|
| Build and unit tests | `./mvnw verify`, with JaCoCo coverage ≥ 90 % on `extend`, `dss`, `pki` and `api` |
| Integration and contract | §15.2 and §15.3 on every pull request |
| Static analysis | SpotBugs and Checkstyle (or the organisation's standard), blocking |
| Observability conformance | The three checks of §12.6: `metricslint` on scraped `/metrics`, log lines against the Standard's JSON Schema, spans against the identity and naming rules |
| Dependency scanning | OWASP Dependency-Check or the organisation's scanner, blocking on high and critical |
| Image scanning | Trivy (or the organisation's scanner) on the built image, blocking on high and critical |
| SBOM | CycloneDX SBOM published with each image |
| Licence check | All dependency licences in an allowlist; EU DSS per AUG-OQ-1 |

### 17.2 Versioning

SemVer for the image and the API. `/v1/extend` is stable from `v1.0.0`. A change to the request, response or error codes is a new path version (`/v2/extend`) served alongside `/v1` until `platform-sealing` has moved.

### 17.3 EU DSS upgrades

An EU DSS upgrade is a **contract-sensitive change** (SL-R-1, §7.2):

1. Upgrade on a branch and run the §15.3 frozen-evidence contract test.
2. If the output bytes change, diff the appended objects, confirm they are still within `platform-sealing` §7.5.2, and update both LLDs.
3. Release this service and, if the allowlist changed, `platform-sealing` together. Deploy `platform-sealing` first if the allowlist only widens.
4. Security-only upgrades that do not change output may ship alone after the contract test passes.

### 17.4 Base image patching

Rebuild weekly on the latest patched base image and on any critical CVE in the JVM, PDFBox, BouncyCastle or Spring. The rebuild runs the full gate set.
