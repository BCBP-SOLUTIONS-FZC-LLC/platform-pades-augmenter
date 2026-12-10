# platform-pades-augmenter

Stateless Java 21 / Spring Boot 3 service that extends a PAdES-B-T PDF (already signed and
timestamped by `platform-sealing`) to **PAdES-B-LT** with EU DSS 6.5.1, then checks its own output.

- Design: [`docs/lld/platform-pades-augmenter-lld.md`](docs/lld/platform-pades-augmenter-lld.md) (rev 0.6, signed off)
- Build plan: [`docs/lld/platform-pades-augmenter-implementation-prompt.md`](docs/lld/platform-pades-augmenter-implementation-prompt.md)
- API: `POST /v1/extend` (`application/pdf` in and out); health and metrics on the management port.

**Status:** Phase 0 (skeleton). No endpoint yet.

## Build

```sh
./mvnw verify                       # build, unit tests, JaCoCo, Checkstyle, SpotBugs, SBOM
./mvnw -Pdependency-scan verify     # OWASP Dependency-Check (blocking on CVSS >= 7)
./mvnw -Plicense-check verify       # licence allowlist
docker build -t platform-pades-augmenter:dev .
```

Maven repository layout: base package `ae.bcbpsolutions.platform.augmenter`
(`api`, `extend`, `dss`, `pki`, `limits`, `config`, `observability`).

## Rules that matter

Never touch the signed revision; memory only, no bodies in telemetry; EU DSS used as unmodified
separate JARs. See LLD 1.2, 7.2, 11 and AUG-OQ-1.
