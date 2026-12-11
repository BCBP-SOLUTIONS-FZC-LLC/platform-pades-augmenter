---
name: dependency-bump
description: Bump a Maven dependency, the EU DSS version, the Spring Boot version, the base image or the OpenTelemetry agent in platform-pades-augmenter under its pinning policy: EU DSS, PDFBox and BouncyCastle parse hostile PDFs in-process, and an EU DSS upgrade is contract-sensitive (LLD 17.3). Also fixes OWASP Dependency-Check and Trivy findings. Use when CI's dependency scan or image scan is red, or asked to update a dependency.
disable-model-invocation: true
argument-hint: [group:artifact@version | dss@6.5.N | base-image | otel-agent@X.Y.Z] (optional)
---

# Dependency bump

Arguments: `$ARGUMENTS` (optional). **Use only the dependencies of LLD §3.1 and the delta report (D3, D12); adding any other dependency, even test scope, means stop and ask.** Bumping an existing one is fine under this procedure. Versions come from the pinned BOMs (`spring-boot-dependencies`, `dss-bom`); an override is a recorded decision, not a convenience. Java 21 and Spring Boot 4.2.0 are the baseline: moving a major or minor of Java, Boot or EU DSS is a Platform-visible decision with a CHANGELOG entry: ask before doing it.

## 1. Collect the findings

- From CI: `gh run view <id> --log-failed | grep -E "CVE-|GHSA-|CVSS|Fixed Version|Total:"`. Locally: `NVD_API_KEY=... scripts/mvn.sh -B -ntp -Pdependency-scan -DskipTests verify` (blocks at CVSS 7; report in `target/dependency-check-report.html`) and `trivy fs --scanners vuln --severity CRITICAL,HIGH --ignore-unfixed .`; for the image, `docker build --pull -t platform-pades-augmenter:ci .` then `trivy image --severity HIGH,CRITICAL --ignore-unfixed platform-pades-augmenter:ci`.
- Note for each finding: the artifact, the vulnerable and fixed versions, and whether the vulnerable code path is reachable from this service (a parser of untrusted PDFs is: PDFBox, BouncyCastle, EU DSS; Spring MVC and Tomcat are on the request path).

## 2. Bump

Edit the version in `pom.xml` (a property, or the BOM version), then `scripts/mvn.sh -B -ntp clean verify`. Use `clean` after a dependency change. A base-image bump edits the `FROM` lines in the `Dockerfile`, which are pinned **by digest** (`docker buildx imagetools inspect <image:tag>` prints it; update the tag and the digest together; keep non-root and Debian 13, and the `eclipse-temurin` digest is the same in both build stages); an OTel agent bump changes `OTEL_AGENT_VERSION` **and** `OTEL_AGENT_SHA256` together (take the checksum from the release page, never compute it from an unverified download).

A suppression in `config/dependency-check-suppressions.xml` is **never** the first answer: upgrade, or exclude an unused transitive dependency (as D3 did for DSS's Apache HttpClient 5). A suppression needs a reason, an owner and an expiry date, and the user's approval.

## 3. Review

1. For `eu.europa.ec.joinup.sd-dss` or PDFBox, **this is contract-sensitive (LLD §17.3).** Run `FrozenEvidenceTest` and `EuDssValidatorInteropTest` first. If the appended objects change, **do not edit or refresh `src/test/resources/testdata` to make a test pass**: diff the objects (`eudss-augmented-objects.txt` is the listing), confirm they are still inside `platform-sealing` §7.5.2, and stop and tell the user: both LLDs and the `platform-sealing` allowlist may need to change, and the two sides release together. A security-only bump that leaves the output unchanged may ship alone.
2. Run the whole gate: `scripts/mvn.sh -B -ntp clean verify`, then `-Plicense-check -DskipTests verify` (a new licence needs approval), then the dependency scan.
3. Run the e2e suite (`-Pe2e`, image rebuilt) for a bump of EU DSS, PDFBox, BouncyCastle, Spring Boot, the base image or the OTel agent; and `scripts/conformance-metrics.sh` and `scripts/conformance-spans.sh` for a bump of Spring Boot, Micrometer, Logback or the agent.
4. `ArchitectureTest` and `NoTempFilesTest` must still pass: a new transitive dependency that opens connections or writes temp files is a finding.
5. For a real extension through the local stack, `scripts/compose-up.sh` then `scripts/make-bt.sh` (needs `../platform-sealing` and Go).

## 4. Record it

- `CHANGELOG.md`: `### Security` for a vulnerability fix (name the CVE or GHSA id, the artifact and versions), otherwise `### Changed`. If the appended objects changed, say so and what `platform-sealing` must do.
- If a version override or a pin changed, add or update an entry in `docs/delta/lld-delta-report.md` (D1 to D3 style) and the compatibility matrix in `VERSIONING.md`.
- Commit `fix(security): bump <artifact> to <version>` (or `chore(deps): ...`) with the attribution line, using explicit `git add` paths: `pom.xml`, `Dockerfile` if touched, `CHANGELOG.md`, the delta report. Push or open a pull request only when the user asks.
