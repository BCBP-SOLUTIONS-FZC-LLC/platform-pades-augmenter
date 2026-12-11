# Security policy

`platform-pades-augmenter` briefly holds **tender documents** in memory while it extends them (LLD §11). Treat any suspected leak of document content, or any way to make the service write outside the appended update, as a security issue.

## Supported versions

| Version | Supported |
|---------|-----------|
| `v1.0.x` (in development, **not tagged**) | Yes: security fixes are released as patch versions |
| `< v1.0.0` | No |

Only the latest release is supported, and `/v1/extend` is stable from `v1.0.0`. A fix never changes the request, the response or the error codes; if a fix needs that, it ships as a new path version (`/v2/extend`) served alongside `/v1` until `platform-sealing` has moved (LLD §17.2, [VERSIONING.md](./VERSIONING.md)). The base image and the dependencies are rebuilt weekly and on any critical CVE in the JVM, PDFBox, BouncyCastle or Spring (LLD §17.4), so a deployment older than the latest image is out of date even without a vulnerability report.

## Reporting a vulnerability

**Do not open a public GitHub issue or pull request for security vulnerabilities.**

Report it privately to Platform Security through the organisation's internal security channel, with the subject line `[platform-pades-augmenter] Security vulnerability`.

Include:

- A description of the vulnerability and its potential impact (document content leaving the process, an output that changes the signed revision, a request that reaches a host outside the allowlist, a crash or hang on a crafted PDF, a certificate wrongly treated as good).
- Steps to reproduce or a proof of concept. For a parser issue, send the smallest PDF that triggers it. **Do not send real tender documents, real tenant data, keys, certificates from the production PKI, or logs that contain document content.** Build the reproduction with `scripts/make-bt.sh` under the test PKI where you can.
- The image tag or digest, and the EU DSS version (`platform_build_info`, or the `dss.version` property in `pom.xml`).
- Any suggested fix, if you have one.

### Response timeline

| Step | Target |
|------|--------|
| Initial acknowledgement | 2 business days |
| Severity assessment and a resolution timeline | 5 business days |
| Patch release (critical or high) | 14 days |
| Public disclosure | After the patch ships and Platform has deployed it |

A fix that changes what the service refuses (for example a check that would now return `revoked` or `evidence_unavailable` for a request that was accepted before) is a coordinated release with `platform-sealing`: the caller is told what changes before the fix ships. An EU DSS security upgrade that does not change the appended objects may ship alone once the frozen-evidence contract test passes; one that does change them is released together with `platform-sealing` (LLD §17.3).

## Threat model summary (LLD §10)

The service sits between a caller (`platform-sealing`, through the Istio mesh), EU DSS running in the same process, and the Platform PKI (OpenBao OCSP and the Root CRL). The threats and controls are in LLD §10.2; the layers, flows and failure domains are in [ARCHITECTURE.md](./ARCHITECTURE.md).

- **No key material.** The service holds no private key and cannot sign; it only adds public evidence (AUG-P1). It has no TSA egress, and its `TSPSource` always throws, so a request that would need a new timestamp fails as a defect.
- **The signed revision is never touched.** Before answering, the service checks that the output starts with the exact input bytes and that exactly one incremental update follows (AUG-P2). This is a guard, not the acceptance test: the caller re-checks every output and does not trust this service (`platform-sealing` SL-INV-13, §7.5.4).
- **Fail closed.** No evidence, no B-LT. A revoked or `unknown` certificate in the signer or TSA chain is `422 revoked`, decided from the statuses a request-scoped recorder saw, because stock EU DSS 6.5.1 misses a revoked TSA leaf and stale OCSP. An unreachable PKI is never reported as `revoked`, and a revoked certificate is never reported as an outage.
- **Egress is allowlisted (SSRF).** Only `pki/` opens outbound connections, and only to URLs under `AUGMENTER_PKI_URL_PREFIXES`, over `https` verified against `AUGMENTER_PKI_CA_FILE` alone (plain `http` is refused unless `AUGMENTER_PKI_ALLOW_PLAIN_HTTP=true`, for local stacks and tests), with no redirects and no AIA fetching. A NetworkPolicy and an Istio `Sidecar` in `REGISTRY_ONLY` mode back the allowlist; the service holds no OpenBao token.
- **Untrusted input is parsed defensively.** The body is capped while it is read, even when `Content-Length` lies; exactly one signature is accepted; the body has a total read time limit and Tomcat a 5 s connection timeout; the work is bounded by a concurrency gate, a worker pool of the same size with no queue, and one request deadline that also covers the PKI fetches; startup refuses settings whose worst case does not fit the heap; `-XX:+ExitOnOutOfMemoryError` restarts a damaged JVM; the shape check and self-check are fuzzed (`ShapeAndSelfCheckFuzzTest`).
- **Only authorised callers.** Istio STRICT mTLS and an `AuthorizationPolicy` allow only the adopting services' service accounts to `POST /v1/extend`, and a NetworkPolicy limits ingress as defence in depth. The application does not check caller identity itself (LLD §10.4).
- **Memory only.** No disk, no temp files, no document cache, no body in any telemetry, heap and core dumps disabled, a read-only root filesystem with an in-memory `/tmp` (LLD §11). Each condition has a test.
- **Hardened container.** Distroless Java 21 on Debian 13, non-root, no privilege escalation, all capabilities dropped; the OpenTelemetry agent is pinned by version and SHA-256 (`ImageE2ETest` checks the running image).
- **Supply chain:** OWASP Dependency-Check blocks at CVSS 7 (suppressions only through `config/dependency-check-suppressions.xml`, with reason, owner and expiry); Trivy blocks HIGH and CRITICAL on the image; the licence allowlist; CycloneDX SBOMs; actions pinned to commit SHAs; only the dependencies of LLD §3.1 are allowed, and EU DSS is used unmodified as separate JARs.

## Trust model and known limitations

This service is a client of infrastructure it does not control. It validates what the PKI returns and refuses what it cannot validate; it cannot make the PKI, the mesh or the cluster secure.

| Assumption | Implication |
|-----------|-------------|
| Istio authenticates and authorises callers | The application accepts any request that reaches the API port. If the sidecar is missing or `PeerAuthentication` is not STRICT, anyone on the pod network can post a PDF. If Istio is ever removed, in-app TLS with a SPIFFE or SAN check becomes mandatory before the change ships |
| An authorised caller sends documents it is entitled to extend | The service knows nothing about tenants or tenders. It extends any B-T PDF whose signer and timestamp chains lead to the Platform Root (`ShapeChecker` builds the path and refuses others as `bad_input`); the caller decides what to send |
| The Platform PKI answers honestly and its trust material is correct | OCSP and CRL signatures are checked by EU DSS against the Platform Root in `AUGMENTER_TRUST_ROOTS_FILE`. A ConfigMap that lists a wrong root accepts that root's certificates. Distribute the trust files through the Platform-managed channel shared with `platform-sealing`, and keep roots and intermediates in the right files (the loader refuses a self-signed certificate in the intermediates file and a non-self-signed one in the roots file) |
| `AUGMENTER_PKI_URL_PREFIXES` and `AUGMENTER_PKI_CA_FILE` are set correctly | The allowlist is only as tight as its configuration: a broad prefix widens the egress. List exactly the OpenBao OCSP and CRL paths. A stale CA file gives `pki_tls`, an outage, not a bypass |
| The self-check is a guard, not the acceptance test | It confirms the byte prefix and one appended update. It does not apply the §7.5.2 object allowlist or the long-term rules; `platform-sealing` does, and a caller that does not re-check inherits the whole risk |
| EU DSS and PDFBox parse hostile PDFs inside this process | A vulnerability in either is the main risk. Mitigations are the byte caps, the single-signature rule, the deadline, the concurrency gate, `ExitOnOutOfMemoryError`, a non-root read-only container, no egress beyond the PKI, and weekly rebuilds. A parser bug that executes code would still run with the process's access to documents in memory |
| Someone with node, `exec` or debug-container access to the pod can read memory | Documents are in memory for one request. Memory is not encrypted and the service cannot prevent a privileged cluster user from reading it. Restrict ephemeral debug containers and `exec` on this namespace, and keep node access to the platform team |
| Load is bounded per pod, not per caller | The gate (`AUGMENTER_MAX_CONCURRENT`) protects the pod, not one tenant from another. A caller that sends many large PDFs can fill the slots and cause `503 unavailable` for others. Callers must bound their own rate and size (`SEALING_MAX_PDF_BYTES`, the bulkhead in `platform-sealing`) |
| A deadline abandons work, it does not stop it | On the deadline the worker is interrupted, which EU DSS and PDFBox may not honour at once, and the slot is released with the answer. The abandoned worker keeps its thread and so still counts against the concurrency limit (a full pool answers `busy`), and a client disconnect does not cancel the work (delta D7, D8, D19) |
| The output is not byte-reproducible | The second `/ID` element and the `/Certs` order vary per run. Do not use the output's hash as an identity; the caller's checker accepts both |
| The JVM and base image are patched | Weekly rebuilds and the Trivy gate keep them current, but a deployment that is not redeployed is not patched |
| The test PKI and the compose stack are for tests | `docker-compose.yaml`, `scripts/make-bt.sh`, `PkiServer` and `TestPki` generate keys and certificates by design. Never run them in production or point production at them |

## Secrets and logging rules (LLD §11)

The service holds **no secret of its own**: no private key, no OpenBao token, no credentials. Its configuration files are public certificates, and the only credentials in the pipeline are CI secrets (`NVD_API_KEY`, `GO_PRIVATE_TOKEN`).

It logs through Logback with `logstash-logback-encoder` as one JSON object per line, and the fields are fixed (LLD §11 item 5): request id, trace and span ids, outcome, `code`, `reason`, input and output sizes, duration and, for `revoked`, the affected certificate's serial and issuer. It **never** logs a request or response body, a document byte, a certificate subject (other than that serial and issuer), an exception message or a stack trace of a request. An unexpected exception is logged by class name only, and error bodies carry a fixed short message. No tenant, document or certificate identifier is a metric label or span attribute. EU DSS's own logging is held at `WARN`, and the OpenTelemetry agent's body capture is off.

`NoContentLoggingTest` runs an extension with a recognisable marker string in the document and fails if the marker appears in any log line; `LogConformanceTest` validates every line against the Standard's field list; `ImageE2ETest` repeats the marker check against the running image's output. What the service does log is small and fixed, such as `extend` with the outcome and sizes, or the error-level line for a self-check failure with sizes only.

## Scope

The following are in scope for vulnerability reports:

- A response that changes the signed revision, adds more than one incremental update, or adds anything but what EU DSS writes at the pinned release (AUG-P2, `platform-sealing` §7.5.2)
- Document content, or anything derived from it, reaching a log, a trace, a metric, an error body, a heap or core dump, a temp file or the disk (LLD §11)
- A request that makes the service open a connection to a host or path outside `AUGMENTER_PKI_URL_PREFIXES`, follow a redirect, fetch a certificate from a URL inside a document, or trust a CA other than `AUGMENTER_PKI_CA_FILE` for the PKI
- A revoked, `unknown` or stale-evidence certificate that is extended into a `200`, or a clean outage reported as `revoked` in a way that lets evidence be discarded or forged
- A caller that is not authorised reaching `POST /v1/extend`, or the management endpoints being served on the API port
- Denial of service from untrusted input: a crash, a hang, or unbounded memory, CPU, queue or cache growth from a crafted PDF, a lying `Content-Length`, an oversized CRL or OCSP response, or a slow PKI answer
- The service holding or logging a private key, a token or a credential
- A way to make the container run as root, write to its root filesystem, or keep a capability the Dockerfile and chart drop

Out of scope: theoretical attacks that require the attacker to already control the Platform PKI, OpenBao, the ConfigMaps that carry the trust files, the Istio configuration or the cluster; the security of those systems themselves; issues in transitive dependencies unrelated to this service's functionality (report them upstream, and tell us if a vulnerable code path is reachable); issues in test code, `loadtest/`, `docker-compose.yaml` and the scripts under `scripts/` that exist only to run tests; and findings that need the EU DSS licence question (AUG-OQ-1), which is a legal matter handled outside this policy.
