# LLD delta report — `platform-pades-augmenter` v1.0.0 (code vs LLD rev 0.6)

Status: for the LLD owner to fold into the next revision. `docs/lld/` is untracked in this repository, so the LLD itself was not edited beyond the partial rev 0.8 already there.
"Open" means a decision is still owed by a person; nothing below is silently resolved.

## A. Places the code differs from rev 0.6

| # | LLD | Code does | Why |
|---|---|---|---|
| D1 | §3.1 | Spring Boot **4.2.0** / Spring Framework 7.1.0 (Tomcat 11, Micrometer 1.18, Logback 1.6, JUnit 6.1.3, Jackson 3, Testcontainers 2.x) | You asked for 7.1.0 (the fix is only in 7.0.9+). Boot 4.2.0 is the matching parent. Also cleared the image scan findings |
| D2 | §3.1, §14 | Base image `distroless/java21-debian13:nonroot` | Debian 12 packages carried HIGH findings; Trivy now reports 0 |
| D3 | §3.1 | Extra dependencies: `bcpkix-jdk18on` 1.86 (compile; needed at runtime), `commons-lang3` pinned 3.21.0, `logstash-logback-encoder` with a Jackson 2 BOM, test-only `dss-policy-jaxb`, `spring-boot-resttestclient`, `spring-boot-restclient`, `testcontainers-junit-jupiter`. Excluded: `commons-logging`, `httpclient5`, `httpcore5`, `httpcore5-h2` (DSS's own HTTP loaders are unused) | Runtime and test needs; exclusions remove an unused CVE surface. **Open:** `dss-policy-jaxb` and the OTel API (D12) were asked about and not answered |
| D4 | §6.3 | Allowlisted data loader is built on the JDK `HttpClient`, not DSS's Apache-based loaders | Keeps the allowlist and TLS pinning in our code; removes httpclient5 |
| D5 | §6.2, §7.1 | The request-scoped evidence recorder decides `revoked` and `stale_evidence`; the two DSS freshness alerts are silent | Stock DSS 6.5.1 misses a revoked TSA leaf, stale OCSP and revoked intermediates (proved by tests) |
| D6 | §7, §15 | Output is **not byte-reproducible**: the second `/ID` element is clock-derived and the `/Certs` order varies per JVM run. `FrozenEvidenceTest` compares everything else | Observed in EU DSS 6.5.1 |
| D7 | §5 | Deadline exceeded and abandoned requests are reported as 503 `unavailable`, `reason="internal"` | No bounded reason existed for it |
| D8 | §9 | A client disconnect does not cancel work; it is bounded only by the request deadline | Servlet container gives no reliable cancel signal for a body already read |
| D9 | §12.2 | Metric `outcome` is `success` / `failure` (revoked, bad_input) / `error` (not `ok`/`error`); `code` and `reason` are `none` on success. HTTP route is `unknown` when unmatched. `status_class` counts 1xx–3xx as 2xx | Observability Standard vocabulary and `metricslint -strict` |
| D10 | §12.1 | `/metrics` is an actuator endpoint `scrape` that strips `*_max` series; Boot's `prometheus` endpoint is disabled; several binders are off (`http`, `disk`, `system`, `logback`, `application`, `executor`, `tomcat`) | Standard's registry, cardinality |
| D11 | §12.1 | Logs: `ts` is ISO-8601 (the Go logger emits epoch floats); `level` and the identity fields come from `IdentityLogFields`; the `tags` field (marker names) is allowed | Logstash encoder cannot drop `tags`. **Open:** the pinned log-field contract (`src/test/resources/observability/log-fields.json`) is a local stand-in until gincommon publishes one |
| D12 | §12.5 | `opentelemetry-api` added (Apache-2.0, version from the Boot BOM; API only, the agent supplies the implementation) and the agent's `opentelemetry-api` instrumentation switched on in the image. The agent owns and names the server span (`POST /*`; a later route update overwrites any rename), so `augmenter.extend` is its **child** span, carrying `outcome`, `code`, `reason`, `input.bytes`, `output.bytes`; `augmenter.ocsp` and `augmenter.crl` are children of that. Span conformance checks the `augmenter.extend` attributes; ocsp/crl spans are not asserted by it | The LLD's "server span named `augmenter.extend`" is not achievable with the agent; **LLD owner to amend §12.5** and §3.1 (add the dependency) |
| D13 | §12.1 | Test fixtures use `domain=documents` | The Standard's domain vocabulary has no value for this service. **Open:** Platform to add one |
| D14 | §14.1 | Chart sets `AUGMENTER_MAX_PDF_BYTES` to 20 MiB (service default stays 64 MiB, §4.1) | Your 20 MB document-size protection. Keep `SEALING_MAX_PDF_BYTES` equal, see section C |
| D15 | §14.1 | Chart defaults are still `AUGMENTER_MAX_CONCURRENT=8`, requests 500m/2560Mi, no CPU limit. **Not changed**: sizing is Platform's to apply | See section B |
| D16 | §17.1 | Licence gate excludes the group `eu.europa.ec.joinup.sd-dss` (LGPL, AUG-OQ-1 exception) and test scope; extra licence merges | **Open, owner Legal, required before the first production deployment (not a blocker for implementation, DEV or UAT).** Brief: `docs/legal/aug-oq-1-eu-dss-licence-brief.md`. `platform-sealing` SL-OQ-21 stays open and is **resolved by the AUG-OQ-1 response**, so there is one legal decision source |
| D17 | §17 | OWASP dependency-check runs in CI (`dependency-scan` job): it needs the secret `NVD_API_KEY`, fails fast without it, caches the NVD data, blocks at CVSS 7, takes suppressions only from `config/dependency-check-suppressions.xml` (reason, owner, expiry), uploads the report, and runs nightly as well as on push and same-repository PRs. **Not run locally** (NVD throttling): the first CI run with the key is the proof. **Open:** Platform adds the secret |
| D18 | rev 0.8 | AUG-R-1 closure is recorded in rev 0.8 but §6.1, §6.3, §7.1 and §7.2 detail edits are only partly applied | **Open:** LLD owner to finish |
| D19 | §9.1, §5 | The worker pool is bounded to `AUGMENTER_MAX_CONCURRENT` with no queue (the LLD does not size it). An abandoned worker, which EU DSS or PDFBox may keep running after the deadline, keeps its thread, so it counts against the same limit; a request that finds no free thread is `busy` (503). Reading the body has a total limit of `AUGMENTER_REQUEST_DEADLINE` and Tomcat `connection-timeout` is 5 s, so a slow sender cannot hold a slot | Resource bound; D7 and D8 unchanged |
| D20 | §7.1 | After a successful extension every end-entity certificate must have an OCSP token among the recorded evidence; a leaf evidenced only by a CRL (DSS offers both sources) is `evidence_unavailable` / `stale_evidence`. `AUGMENTER_MAX_PDF_BYTES` has a ceiling of 1 GiB | LLD 7.1: no fallback for leaves; startup bound |
| D21 | §14, platform-sealing §7.5.4 | The chart deploys `AUGMENTER_MAX_PDF_BYTES` 20 MiB, but `platform-sealing`'s `augment.Config.MaxBytes` defaults to 65 MiB. A PDF between the two gets 413 `bad_input`, which sealing maps to `augment_invalid`. **Open:** Tender must set the library's limit to 20 MiB (or the chart to 64 MiB) before the first deployment | Caller and service limits must agree |
| D22 | §5 step 4, §7.1 | `ShapeChecker` builds a PKIX path (no revocation, validated at the timestamp's time) from every end-entity certificate of the signature and the timestamp to `AUGMENTER_TRUST_ROOTS_FILE`, using the document's certificates and the intermediates file. A chain that does not reach the Platform Root is `bad_input` 400, reason `bad_pdf` (a new reason would be a label change), instead of a retried `evidence_unavailable` | The LLD states "only chains to the Platform Root" without naming where it is enforced. **LLD owner:** decide whether this needs its own `reason` |
| D23 | §9, §13 | Startup fails when `AUGMENTER_MAX_PDF_BYTES` x 5 x `AUGMENTER_MAX_CONCURRENT` plus `AUGMENTER_MAX_CRL_BYTES` x `AUGMENTER_CRL_CACHE_ENTRIES` exceeds the JVM's maximum heap, naming the settings. With the defaults of D24 (20 MiB, 4 slots) the worst case is 720 MiB, which fits the image's 2 GiB heap | An out-of-memory exit under load is worse than a refusal to start; dumps are off by design |
| D24 | §4.1, §9.1 | The built-in defaults are `AUGMENTER_MAX_PDF_BYTES` 20 MiB (LLD: 64 MiB) and `AUGMENTER_MAX_CONCURRENT` 4 (LLD: 8), the values deployed and the load-test proposal, so a bare configuration starts under D23. The chart also deploys 4 (it deployed 8). Raise them deliberately with the heap and memory limit | **LLD owner:** amend §4.1 and §9.1; D14 is now only about the chart repeating the default |
| D25 | §5, §7.1, §9.1 | (a) CRL entries are matched to the document's certificates by issuer and serial, not serial alone. (b) The self-check's growth cap is `AUGMENTER_MAX_CRL_BYTES` plus 1 MiB (it was a fixed 1 MiB, which a large Root CRL exceeded: 500, retried by the caller). (c) `AUGMENTER_REQUEST_DEADLINE` now covers the queue wait, the upload and the extension together (the worker gets what is left), because the caller's 3 s covers all three. (d) An unreadable CRL is `evidence_unavailable` / `pki_invalid_response`, not a 500. (e) The Dockerfile pins both base images by digest | Review findings; the LLD describes the deadline as covering the extension only |
| D26 | §4.1, §6 | The request time is shared with the PKI fetches: the worker starts a `RequestBudget` (the deadline less 100 ms) that `AllowlistDataLoader` reads. No attempt starts with under 50 ms left (the fetch fails at once as `pki_unreachable`), and an attempt's timeout is the smaller of `AUGMENTER_PKI_TIMEOUT` and what is left, so retries and several URLs cannot run past the deadline and the answer is `evidence_unavailable`, not the deadline's `internal`. New package edges `extend` to `limits` and `pki` to `limits` | The LLD gives the PKI timeout and the deadline separately |

## B. Sizing (AUG-OQ-5), from `docs/loadtest/baseline.md`

Local baseline only (one machine, `--cpus 2`, near-zero PKI latency). Proposal accepted by you, for Platform to apply in DEV:
`AUGMENTER_MAX_CONCURRENT=4`; requests 2 CPU / 2 GiB; limit 3 GiB; `-Xmx2g`; HPA on CPU; about 4 rps per pod at 5 MB.

Conflict to settle: §14.1 says **no CPU limit** (avoids CFS throttling), while your table lists a 2 CPU limit. The baseline was measured under a hard 2-CPU cap, so it is conservative for either choice. I did not change the chart; Platform should decide.

Still needed: Tender's peak seals per minute and the PDF size p50, p95 and maximum. Without them the numbers remain assumptions. DEV load run to follow deployment: p50/p95, CPU, heap, GC pauses, queue wait, throughput limit.

## C. Edits to `platform-sealing` §7.5.2 (applied to its LLD as rev 1.11, uncommitted in that repository)

1. §7.5.2 "Observed": output is not byte-reproducible (second `/ID`, `/Certs` order); checker and fixtures must ignore both.
2. §7.5.2 "Observed": the augmenter's own output is read by the EU DSS validator as B-LT (TOTAL_PASSED) and passes `TestPDF_EUDSSOutput` (PKI file order root, leaf, sealing intermediate, TSA intermediate).
3. §7.5.1 rule 3: the augmenter decides revoked and stale evidence from its own recorder (D5).
4. Memory and size note: the augmenter's limit must not be below the library's. A 413 `bad_input` maps to `augment_invalid` (§7.5.4), so deployments set `SEALING_MAX_PDF_BYTES` to 20 MiB with the augmenter chart.
Open: confirm the Go checker accepts `/Certs` in any order (edit 1 states it must; I did not run that check).

## D. Release gates and open items

- **Go 1.27 baseline (`#49`): cleared.** `platform-sealing` records it as approved on 2026-12-11 (commits `f09695b`, `ca06e14`; delta #49). It is no longer a release gate here.
- **Alignment check against `platform-sealing` HEAD (`aaed225`):** `make test-e2e` runs the real stack (OpenBao 2.7.3, Sigstore TSA, `pkisrv`) with this repository's image `platform-pades-augmenter:dev` rebuilt from HEAD. All 7 end-to-end tests pass: PDF seal to B-LT with offline `VerifyPDF`, record seal and verify, rotation, expired and revoked sealing certificate (revocation found through OCSP), `Probe`, augmenter/TSA/OpenBao outages with recovery, and offline verification. The compose file configures the augmenter with `AUGMENTER_PKI_TIMEOUT=800ms` and no size or concurrency settings, which the defaults satisfy.
- Tender inputs: peak seal rate, PDF size distribution.
- DEV load run after deployment.
- Open decisions: OTel API (D12), domain vocabulary (D13), log-field contract (D11), `dss-policy-jaxb` (D3), AUG-OQ-1 (D16), OWASP in CI (D17), LLD rev 0.8 completion (D18).
- gincommon registry changes needed: exempt prefix `jvm_`, label `code`, four `platform_pades_augment_*` metrics.
- No image was built for release, tagged or pushed. Nothing was deployed.
