# Spike report AUG-R-1 (shared with platform-sealing SL-R-1)

Date: 2026-12-11. Harness: `spike/` (Java 21, EU DSS **6.5.1**, BouncyCastle 1.86). Run: `ALERTMODE=B ./run.sh default|native`.
Logs are written to `spike/out/` (not committed, reproducible). Fixtures: `src/test/resources/testdata/eudss-*`.

The harness uses the LLD 6.1 and 6.2 settings with the real 6.5.1 names. It has two parts: a self-contained fault-injecting test PKI (BouncyCastle OCSP and CRL server, test TSA, DSS-signed B-T) for findings 2 to 4, and platform-sealing's `sl-r-1` Go generator (real `pdfsign` B-T, Go TSA) for finding 5.

## Finding 1: the ◻ names, compiled and run against 6.5.1

| LLD 6 item | Real 6.5.1 name |
|---|---|
| PDFBox factory | `eu.europa.esig.dss.pdf.pdfbox.PdfBoxDefaultObjectFactory` (also `PdfBoxNativeObjectFactory`). Both give the **same objects**; only the evidence sizes differ |
| Adjunct certs | `CommonCertificateVerifier.setAdjunctCertSources(CertificateSource...)` with a `CommonCertificateSource` |
| AIA source | `setAIASource(AIASource)`; `null` disables it. Works: no AIA fetch was needed |
| Alerts | `eu.europa.esig.dss.alert.ExceptionOnStatusAlert` (throws `AlertException`, a `RuntimeException`), `SilentOnStatusAlert`, `LogOnStatusAlert`. Setters: `setAlertOnRevokedCertificate`, `setAlertOnMissingRevocationData`, `setAlertOnNoRevocationAfterBestSignatureTime`, `setAlertOnUncoveredPOE`, `setAlertOnInvalidTimestamp`, `setAlertOnExpiredCertificate` |
| Alert payload | `StatusAlert.alert(Status)`; `Status.getRelatedObjectIds()` gives the **DSS token ids** (`C-…`) equal to `CertificateToken.getDSSIdAsString()`. A subclass of `ExceptionOnStatusAlert` can capture them |
| Untrusted chains | `setCheckRevocationForUntrustedChains(boolean)` |
| SHA-1 / freshness policy | `setRevocationDataVerifier(RevocationDataVerifier)`; `createDefaultRevocationDataVerifier()` is the default |

**Modules missing from LLD 3.1** (runtime failures `No implementation found for CMSGenerator`): **`dss-cms-object`** is required. `dss-policy-jaxb` is required only for the EU DSS validator (Phase 3 interop test, test scope). **A `TSPSource` is mandatory** even for B-LT (`PAdESService.setTspSource`); the spike sets one that throws, and it is never called.

## Finding 2: alerts against the §15.2 fault cases

Settings: verifier alerts on revoked and missing throw. `setAlertOnUncoveredPOE` and `setAlertOnNoRevocationAfterBestSignatureTime` are discussed below.

| Case | Stock alert result (6.5.1) | Needed mapping |
|---|---|---|
| Success | OK, DSS 5 certs, 2 OCSP, 1 CRL, 1 VRI | |
| Revoked signer leaf | `revoked` alert, ids = signer leaf | `revoked/signer` |
| Unknown signer leaf | **same `revoked` alert** ("revoked/suspended") | `revoked/signer` (matches LLD 8.1) |
| **Revoked / unknown TSA leaf** | **No alert. A B-LT PDF is produced** containing the revoked status | needs our own check (below) |
| OCSP down, signer or TSA | `missing` alert, id = that leaf | `evidence_unavailable` |
| **OCSP `producedAt < T`** | **Produced silently** if the freshness alert is silenced | needs our own check |
| OCSP SHA-1 signed | **Rejected**: `missing` alert for the leaf. The default `RevocationDataVerifier` refuses SHA-1 | `evidence_unavailable` (closes the SHA-1 item of 7.1) |
| CRL expired | `missing` for all four certificates | `evidence_unavailable` |
| CRL down | `missing` for all four certificates | `evidence_unavailable` |
| **Intermediate revoked in the Root CRL** | `missing` for the **leaf** only (the OCSP response is signed by a revoked CA, so DSS discards it) | **must be `revoked`**, see below |

**Freshness alerts cannot throw.** With `setAlertOnUncoveredPOE` or `setAlertOnNoRevocationAfterBestSignatureTime` as `ExceptionOnStatusAlert`, the *success* case fails: the Root CRL's `thisUpdate` precedes T for the intermediates (platform-sealing finding D). Both must be `SilentOnStatusAlert` (or Log), and the leaf freshness rule must be enforced by the service.

### Mechanism selected for 8.2 and the freshness rule: request-scoped recording

Wrap the `OnlineOCSPSource` and `OnlineCRLSource` in thin `OCSPSource` and `CRLSource` decorators (`spike/.../Recorder.java`) that record, for each token DSS obtains, the certificate id, `getStatus()`, `getProductionDate()`, `getThisUpdate()`, and the serials listed in the CRL. After `extendDocument` (success or `AlertException`), decide:

1. any OCSP status other than `GOOD`, or any CRL entry whose serial is a chain certificate, gives `revoked`, and the chain comes from the id (or serial) against the signer and TSA chains of the document;
2. any leaf OCSP `producedAt < T - 60 s` gives `evidence_unavailable`, `reason=stale_evidence` (the 60 s tolerance is platform-sealing rev 1.9, delta #23);
3. otherwise map the `AlertException` (`missing` gives `evidence_unavailable`).

Verified for all 13 cases: revoked signer, revoked TSA, unknown TSA, stale OCSP, and both revoked intermediates are classified correctly, in one set of PKI calls. **AUG-OQ-8 is closed: no second validator run.** The verdict must run before the alert mapping, because a revoked intermediate arrives as a `missing` alert.

## Finding 3: thread safety

One `PAdESService` and one verifier shared by 16 threads, 128 `extendDocument` calls on two different inputs: **128 of 128 correct** (input is a byte prefix; 5 certs, 2 OCSP, 1 CRL, 1 VRI), for both factories. Per-request state (the recorder, T) must still be request-scoped; the service and the sources can be shared.

## Finding 4: temp files

`-Djava.io.tmpdir` set to an empty directory polled every 1 ms across the whole run (13 cases and the concurrent run, both factories, `InMemoryDocument` inputs): **no file or directory was ever created.** The `emptyDir` of LLD 11 stays as defence in depth only. Keep `InMemoryDocument` and never `FileDocument`.

## Finding 5: output objects (SL-R-1)

Input: `pdfsign` B-T (`eudss-input-bt.pdf`, 35,050 bytes). Output: 39,726 bytes, input is a byte-identical prefix, update 4,676 bytes. The object listing is **structurally identical** to platform-sealing's `eudss-augmented-classic-objects.txt`: classic xref table with `/Prev`, catalog rewritten with `/DSS` only, DSS dictionary (`/VRI /Certs /CRLs /OCSPs`), one VRI entry keyed by the 40-hex SHA-1, raw DER streams with `/Length` only, trailer `/ID /Info /Root /Size /Prev` (second `/ID` element replaced), no `/ObjStm`, no `/Extensions`. The factory choice does not change the structure. platform-sealing §7.5.2 needs **no further edit** from this run.

## Edits required

**Augmenter LLD §3.1:** add `dss-cms-object` to the module list. Note `dss-policy-jaxb` (test) for the EU DSS validator.

**§6.1:** keep `PdfBoxDefaultObjectFactory` (✓). Add: a `TSPSource` that always throws is mandatory. Drop "confirm thread safety": confirmed, shared `PAdESService` is safe.

**§6.2:** remove all ◻ marks, with the names of finding 1. The alert rows become:

| Setting | Value |
|---|---|
| Alert on revoked certificate | `ExceptionOnStatusAlert` (a capturing subclass is optional) |
| Alert on missing revocation data | `ExceptionOnStatusAlert` |
| Alert on no revocation after best signature time | **`SilentOnStatusAlert`** (cannot throw: Root CRL) |
| Alert on uncovered POE | **`SilentOnStatusAlert`** (cannot throw: Root CRL) |
| Alert on invalid timestamp | `ExceptionOnStatusAlert` |
| OCSP and CRL sources | wrapped by the request-scoped recorder |

**§7.1:** replace the SHA-1 paragraph: the default `RevocationDataVerifier` rejects SHA-1 (verified); no custom constraints. Add that leaf freshness (`producedAt ≥ T - 60 s`) and revocation status for both chains are enforced by the service from the recorder, not by DSS alerts.

**§7.2:** replace "Provisional" with the finding 5 object list; xref stream form follows the input (platform-sealing second run).

**§8.2:** replace with the recorder mechanism. **§8.1:** add that a revoked intermediate (CRL) is `revoked` for its chain although DSS reports `missing` for the leaf. **§16:** AUG-OQ-4 and AUG-OQ-8 close, AUG-R-1 closes when both LLDs carry these edits.

**platform-sealing §7.5.1 rule 1 and §7.5.2:** the `producedAt ≥ T - 60 s` wording already matches. No new edit.

## Not covered

- A signature whose B-T was made by the Tender renderer (platform-sealing residual).
- OCSP delegated responder with `id-pkix-ocsp-nocheck`; OCSP over GET; PDF 2.0.
- Byte reproducibility with frozen evidence (Phase 3, LLD 15.3): the second `/ID` element and the streams change with the evidence.
- Allowlist data loader behaviour (Phase 2). Both sources accept any `DataLoader` (`post` for OCSP, `get` for CRL), so the LLD 6.3 wrapper fits.
