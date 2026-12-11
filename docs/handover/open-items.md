# Open items and recommendations

State of `platform-pades-augmenter` v1.0.0 (in development, not tagged) at the end of the review and hardening work. Everything the repository can do on its own is done and verified: `scripts/mvn.sh clean verify` (96 tests, coverage gate, Checkstyle, SpotBugs), `scripts/chart-check.sh`, `actionlint`, and the 11 image e2e tests. What remains needs a person or a system outside this repository. Nothing was pushed, tagged, published or deployed.

## 1. Before the first deployment (blocking)

| # | Item | Owner | Recommendation |
|---|---|---|---|
| 1 | EU DSS licence (AUG-OQ-1, D16): **approved by Legal** (reported 2026-12-11); `THIRD-PARTY-NOTICES.md` now has the LGPL-2.1 text. Remaining: record the written reference, and any extra obligations Legal set, in that file | Platform, from Legal | Paste the reference and the wording of any obligations (brief section 5, questions 4 and 6) into `THIRD-PARTY-NOTICES.md`; I add them and any image change. |
| 2 | `platform-sealing` `augment.Config.MaxBytes` defaults to 65 MiB, this service accepts 20 MiB (D21) | Tender / sealing owner | Set it to 20 MiB in Tender's configuration before the first deployment, or a PDF between 20 and 65 MiB fails as `augment_invalid`. |
| 3 | Image registry and push | Platform | Name the registry; `release.yml` pushes no image by design. |
| 4 | Trust roots, intermediates and OpenBao CA ConfigMaps; OpenBao host and PKI prefixes (`https`); collector host and namespace; caller namespaces and service accounts | Platform | Supply as chart values. The chart fails the render with a named error when one is missing. |

## 2. Before production sizing is final

| # | Item | Owner | Recommendation |
|---|---|---|---|
| 5 | DEV load run with Tender's real peak rate and PDF size distribution | Platform, Tender | Settle `AUGMENTER_MAX_CONCURRENT` (4 now), memory (3 GiB limit, 2 GiB heap) and the SLO targets together. |
| 6 | CPU limit: LLD 14.1 says none, an earlier table said 2 CPU | Platform | Follow the LLD (no limit) unless the load run shows noisy-neighbour trouble; the local baseline was taken under a hard 2-CPU cap. |
| 7 | Which evidence form the production PKI gives for intermediates (OCSP or the Root CRL) | Platform | One real extension in DEV. Either passes `platform-sealing` 7.5.3; know which. |
| 8 | SLO targets (99.5 % availability, 95 % within 1 s) are provisional | Platform | Keep, review after item 5. |
| 9 | The container memory check covers heap only | this repo | After item 5, when off-heap use is measured. |

## 3. CI and observability, not yet exercised

| # | Item | Owner | Recommendation |
|---|---|---|---|
| 10 | CI has never run on GitHub. Secrets: `GO_PRIVATE_TOKEN` and `CI_REPO_READ_TOKEN` are the **same names and use as in `platform-sealing`** (reuse them; if they are organisation secrets, grant this repository access); only `NVD_API_KEY` is new | Maintainer | Give this repository access to the two shared secrets, add `NVD_API_KEY`, then push the branch and open a pull request. Also check that `GO_PRIVATE_TOKEN` can read `platform-pades-augmenter`: sealing's manual E2E workflow checks this repository out with it. Expect small workflow fixes on the first run. |
| 11 | The OWASP scan has never run | Maintainer | Run it once locally with the key before the first CI run. |
| 12 | Alerts, SLO rules, dashboard and the prometheus-adapter rule are not loaded anywhere; the alerts assume the Prometheus job is `platform-pades-augmenter` | Platform | Load them in DEV and check each expression returns data; fix the job name if the ServiceMonitor differs. |
| 13 | The `platform_pades_augment_*` metrics are `proposed` | Platform (observability governance) | Submit the four metrics for ratification. |

## 4. LLD owner (paperwork; the code already follows these)

| # | Item | Recommendation |
|---|---|---|
| 14 | Defaults 20 MiB and 4 slots (D24); the request deadline covers wait, upload and extension (D25); the shared PKI budget (D26); `https`-only PKI prefixes and the new setting (D27); startup memory check (D23); the pool bound and leaf-OCSP rule (D19, D20); the chain check (D22) | Amend §4.1, §5, §6.3, §9.1, §13 from the delta report. |
| 15 | An untrusted chain is `bad_input` / `bad_pdf`; does it deserve its own `reason` (D22)? | Decide; a new reason is a metric-label change and a MINOR release. |
| 16 | Rev 0.8 only partly applied (D18); §12.5 span (D12); log-field contract (D11); `domain` vocabulary value (D13) | Send as one list. |

## 5. `platform-sealing` (not changed here)

| # | Item | Recommendation |
|---|---|---|
| 17 | A 413 `bad_input` maps to `augment_invalid`, which `IsRetryable` treats as retryable; sealing LLD 16 says no retry | Small fix on their side (map it to `ErrInvalidInput`, not retryable). |

## 6. Left alone on purpose

| Item | Why |
|---|---|
| `ExtendException` messages are free text | All are fixed strings today; convert to a fixed set when that class is next touched. |
| An untrusted chain uses the existing reason `bad_pdf` | See item 15. |
| `docs/lld/` is in `.gitignore` | It is the LLD owner's and must never be staged. |

## 7. Release (when 1 to 4 and 10 are done)

Use `/release`: it prepares the CHANGELOG section and the version check (`.github/scripts/verify-versions.sh`: chart `appVersion` and `pom.xml` must match the tag's base version). A maintainer creates the tag; `release.yml` verifies it, runs the gates and creates the GitHub Release with the SBOMs. The tag is never created by automation.
