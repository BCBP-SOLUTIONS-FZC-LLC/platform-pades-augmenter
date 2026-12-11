# Legal brief: EU DSS licence (AUG-OQ-1 / `platform-sealing` SL-OQ-21)

To: Legal. From: Platform (owner of `platform-pades-augmenter`). Status: **answered: Legal approved** (reported 2026-12-11; the written answer's reference goes into `THIRD-PARTY-NOTICES.md`). Earlier: approved for submission to Legal (Platform review, 2026-12-11).
Needed by: **before the first production deployment** (not before DEV or UAT). This brief asks for a written confirmation, not for engineering work.

## 1. What we need from you

A written answer to the questions in section 5, so the item can close in the LLD (`platform-pades-augmenter` §16, AUG-OQ-1) and in `platform-sealing` §1.10 (SL-OQ-21).

## 2. Background in one paragraph

Tender seals approval PDFs through the shared library `platform-sealing`, which signs and timestamps them (PAdES-B-T). A small internal service, `platform-pades-augmenter`, then adds the long-term validation data (certificates and revocation evidence) so the PDF stays verifiable later (PAdES-B-LT). The service does this with the European Commission's open-source library **EU DSS** (Digital Signature Services), group `eu.europa.ec.joinup.sd-dss`, release **6.5.1**. We chose it because it is the reference implementation of the ETSI PAdES standards. The earlier proposal recorded the licence as Apache-2.0; that record turned out to be doubtful, which is why this brief exists.

## 3. Facts we verified (and where)

| Fact | Evidence |
|---|---|
| The project's `LICENSE` file at the release tag `6.5.1` is the **GNU Lesser General Public License, version 2.1** (February 1999) | `https://raw.githubusercontent.com/esig/dss/6.5.1/LICENSE`, read on 2026-12-11 |
| The release's Maven metadata says "GNU Lesser General Public License", unversioned, pointing at the LGPL 2.1 text | `sd-dss-6.5.1.pom`, `<licenses>` |
| The release has **no `NOTICE` file** at that tag, and the published JARs carry no licence file | tag listing (HTTP 404 for `NOTICE`); contents of `dss-pades-6.5.1.jar` |
| Our own licence gate flags the group as LGPL and passes it only through a named exception for this item. Everything else it checks (Apache-2.0, MIT/BSD-style, EPL and similar) passes the allowlist | `./mvnw -Plicense-check verify`, `pom.xml` |
| The Apache-2.0 record in the original proposal is **not** what the pinned release says | as above |

Not verified by us: whether any file inside the DSS source carries a different header, and whether the European Commission offers a different licence option (for example EUPL) for the same code. Legal should read the tag, not our summary.

## 4. How we use it

- **Unmodified.** We have no patches, forks or local copies of DSS code. We take the 28 published JARs of release 6.5.1 from Maven Central as they are (list in Appendix A).
- **Separate JARs.** DSS classes are not shaded, relocated or merged into our code. The Spring Boot executable is extracted into layers during the image build, so every DSS JAR sits in the image as its own file, next to our application JAR.
- **Run as a service, not shipped as a product.** The augmenter is an internal HTTP service on Platform's Kubernetes cluster. Tender and other Platform services call `POST /v1/extend`. We call DSS through its public API only.
- **Customer content.** The service processes customers' PDFs transiently in memory only. It does not persist them (no disk, no temporary files, no logging of content), and it is deployed only within Platform-managed AWS accounts. Customer content is therefore not redistributed to anyone.
- **Distribution (please confirm):** as far as we know, the container image is built and pulled only inside our own organisation and AWS account, and is not given to customers, partners or third parties. The `platform-sealing` library does not contain DSS at all. If either of these is wrong, say so, because it changes the answer.
- **Other licences in the image** (for context): Apache PDFBox, Spring, Micrometer, OpenTelemetry (Apache-2.0); BouncyCastle (MIT-style). The full list is the CycloneDX SBOM that CI publishes for every image.

## 5. Questions for Legal

1. Confirm that the applicable licence of EU DSS 6.5.1 is **LGPL-2.1** (and whether we may also take it under any other licence the project offers).
2. Is the way we use it (unmodified, separate JARs, called through its public API, in an internal service) compatible with LGPL-2.1 for **our proprietary code**, i.e. no obligation to publish our own source?
3. Does running it only inside our own organisation (no distribution to third parties) mean the distribution obligations of LGPL-2.1 do not apply, or do you want us to meet them anyway?
4. If any notices, source availability, replaceability, attribution or other obligations apply to our use, please specify the required controls and the exact wording. We are not proposing a compliance model; we will implement the one you set.
5. Any restriction on **future** use: if we ever want to patch DSS (we do not plan to), we would publish the patch under LGPL-2.1. Confirm that is the rule.
6. Should the CycloneDX SBOM and notices be handed to customers or auditors, and in what form?

## 6. What happens after your answer

| Your answer | We do |
|---|---|
| LGPL-2.1, our use is fine, no distribution | Replace the stub in `THIRD-PARTY-NOTICES.md` with the exact licence text and copyright notices of 6.5.1 and ship them in the image. Keep the gate exception, now with your reference. Close AUG-OQ-1 and SL-OQ-21. |
| LGPL-2.1, with obligations you specify (notices, source availability, replaceability, attribution or others) | Same, and implement exactly the controls and wording you set. |
| Different licence, or use is not acceptable | Stop and tell the LLD owners. The fallback is not a code change: EU DSS is the design's choice (SL-D-7), so this would reopen that decision. |

Engineering needs about half a day for the first two rows (more only if the controls you set need image changes) once the wording is approved. No code changes are involved.

## Appendix A: the EU DSS artifacts in the image (all 6.5.1, from Maven Central, unmodified)

`dss-alert`, `dss-cades`, `dss-cms`, `dss-cms-object`, `dss-crl-parser`, `dss-crl-parser-x509crl`, `dss-detailed-report-jaxb`, `dss-diagnostic-jaxb`, `dss-document`, `dss-enumerations`, `dss-i18n`, `dss-jaxb-common`, `dss-jaxb-parsers`, `dss-model`, `dss-pades`, `dss-pades-pdfbox`, `dss-service`, `dss-simple-certificate-report-jaxb`, `dss-simple-report-jaxb`, `dss-spi`, `dss-utils`, `dss-utils-apache-commons`, `dss-validation`, `dss-xml-common`, `specs-trusted-list-v211`, `specs-validation-report`, `specs-xades`, `specs-xmldsig`.
Test-only (not in the image): `dss-policy-jaxb`.

## Appendix B: where to look

- Pinned versions and the licence gate: `pom.xml` (profile `license-check`); delta report item D16.
- Current notices stub: `THIRD-PARTY-NOTICES.md` (copied to `/licenses` in the image).
- Design decision: `platform-sealing` LLD §1.10 (SL-D-7) and §16; augmenter LLD §3.1 and AUG-OQ-1.
