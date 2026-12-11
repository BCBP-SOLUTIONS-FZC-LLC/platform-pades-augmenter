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
| D12 | §12.5 | The server span is named `POST /*`. `augmenter.extend`, `augmenter.ocsp` and `augmenter.crl` are **not** produced | They need `opentelemetry-api` (not in §3.1). **Open:** add it or relax §12.5 |
| D13 | §12.1 | Test fixtures use `domain=documents` | The Standard's domain vocabulary has no value for this service. **Open:** Platform to add one |
| D14 | §14.1 | Chart sets `AUGMENTER_MAX_PDF_BYTES` to 20 MiB (service default stays 64 MiB, §4.1) | Your 20 MB document-size protection. Keep `SEALING_MAX_PDF_BYTES` equal, see section C |
| D15 | §14.1 | Chart defaults are still `AUGMENTER_MAX_CONCURRENT=8`, requests 500m/2560Mi, no CPU limit. **Not changed**: sizing is Platform's to apply | See section B |
| D16 | §17.1 | Licence gate excludes the group `eu.europa.ec.joinup.sd-dss` (LGPL, AUG-OQ-1 exception) and test scope; extra licence merges | **Open:** AUG-OQ-1 licence review before production |
| D17 | §17 | OWASP dependency-check did not complete locally (NVD download without an API key). Trivy on the image is clean | **Open:** must run in CI with `NVD_API_KEY` |
| D18 | rev 0.8 | AUG-R-1 closure is recorded in rev 0.8 but §6.1, §6.3, §7.1 and §7.2 detail edits are only partly applied | **Open:** LLD owner to finish |

## B. Sizing (AUG-OQ-5), from `docs/loadtest/baseline.md`

Local baseline only (one machine, `--cpus 2`, near-zero PKI latency). Proposal accepted by you, for Platform to apply in DEV:
`AUGMENTER_MAX_CONCURRENT=4`; requests 2 CPU / 2 GiB; limit 3 GiB; `-Xmx2g`; HPA on CPU; about 4 rps per pod at 5 MB.

Conflict to settle: §14.1 says **no CPU limit** (avoids CFS throttling), while your table lists a 2 CPU limit. The baseline was measured under a hard 2-CPU cap, so it is conservative for either choice. I did not change the chart; Platform should decide.

Still needed: Tender's peak seals per minute and the PDF size p50, p95 and maximum. Without them the numbers remain assumptions. DEV load run to follow deployment: p50/p95, CPU, heap, GC pauses, queue wait, throughput limit.

## C. Edits `platform-sealing` §7.5.2 needs (proposed; not applied to that repository)

1. Add a sentence: the augmenter's output is **not byte-reproducible**; the second `/ID` element differs per run and `/Certs` stream order varies per run. Neither the §7.5.4 checker nor any fixture comparison may depend on them (the checker already replaces `/ID`'s second element; confirm it ignores `/Certs` order).
2. Record in the "Observed" paragraph that the augmenter's own output (not only the SL-R-1 spike's) is read by the EU DSS validator as PAdES-B-LT with TOTAL_PASSED, and that `TestPDF_EUDSSOutput` passes with it (PKI file ordered root, leaf, sealing intermediate, TSA intermediate).
3. In §7.5.1 rules 3 and 4, say that the augmenter decides revoked and stale evidence from its own recorder (D5), so the library should not expect the DSS dictionary to carry proof of it.
4. Align limits: the augmenter deploys with 20 MiB while the library default `WithMaxPDFSize` is 64 MiB (§4.1 table and §16 memory note). Either lower `SEALING_MAX_PDF_BYTES` to 20 MiB in deployment or record that 20 to 64 MiB documents get a 413 `bad_input`, and say how that maps (my reading: `ErrInvalidInput`; please confirm).

## D. Release gates and open items

- **Hard gate before any release tag:** `#49` Go 1.27 baseline approval (from you). If Platform Engineering does not approve it, the PDF signing dependency strategy must be revisited. I have no information on that ticket beyond your message.
- Tender inputs: peak seal rate, PDF size distribution.
- DEV load run after deployment.
- Open decisions: OTel API (D12), domain vocabulary (D13), log-field contract (D11), `dss-policy-jaxb` (D3), AUG-OQ-1 (D16), OWASP in CI (D17), LLD rev 0.8 completion (D18).
- gincommon registry changes needed: exempt prefix `jvm_`, label `code`, four `platform_pades_augment_*` metrics.
- No image was built for release, tagged or pushed. Nothing was deployed.
