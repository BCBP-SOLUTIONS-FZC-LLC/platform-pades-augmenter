# Third-party notices

> **Stub (Phase 0).** Completed with the exact licence texts of the pinned releases before the
> first production deployment (AUG-OQ-1). Generated inventory: the CycloneDX SBOM published with
> each image (`platform-pades-augmenter-<version>-cyclonedx.json`).

## EU DSS (Digital Signature Services) 6.5.1

- Project: <https://github.com/esig/dss>, group `eu.europa.ec.joinup.sd-dss`.
- Licence: **to be confirmed from the pinned release's LICENSE file (AUG-OQ-1).** The project has
  been distributed under LGPL-2.1; the platform-sealing proposal recorded Apache-2.0.
- Use: **unmodified, as separate JARs.** No shading, relocation or repackaging of DSS classes
  (the Spring Boot executable archive carries the JARs as-is under `BOOT-INF/lib`).
- If LGPL-2.1 applies, the licence text and a source offer for the DSS libraries are added here and
  in the image under `/licenses`.

## Other components

Spring Boot, Micrometer (Apache-2.0); Apache PDFBox (Apache-2.0); BouncyCastle (MIT-style);
logstash-logback-encoder (Apache-2.0); OpenTelemetry Java agent (Apache-2.0). Full list: SBOM.
