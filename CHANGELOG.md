# Changelog

All notable changes to this project are recorded here. Format: Keep a Changelog; versioning: SemVer
(LLD 17.2).

## [Unreleased]

### Phase 4
- Observability: Standard bucket presets, `platform_http_*` replaces `http.server.requests`, `platform_build_info`, scrape without
  `*_max`, JSON logs with the Standard's field names and identity, OpenTelemetry agent in the image, conformance checks in CI.
- Deployment: Helm chart with Istio, NetworkPolicy, HPA, PDB and ServiceMonitor.
- Dependencies: Tomcat 10.1.63 and Jackson 2.21.9 override Spring Boot 3.5.16's BOM (image scan); DSS's unused Apache HttpClient 5 and
  PDFBox's commons-logging are excluded.


### Added
- Phase 0 skeleton: Maven build (Java 21, Spring Boot 3.5, EU DSS 6.5.1 via `dss-bom`), package
  layout of LLD 3.3, JSON logging, distroless Dockerfile, CI gates of LLD 17.1.
