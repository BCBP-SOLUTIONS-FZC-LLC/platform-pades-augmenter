# Changelog

All notable changes to this project are recorded here. Format: Keep a Changelog; versioning: SemVer
(LLD 17.2).

## [Unreleased]

### Phase 4
- Observability: Standard bucket presets, `platform_http_*` replaces `http.server.requests`, `platform_build_info`, scrape without
  `*_max`, JSON logs with the Standard's field names and identity, OpenTelemetry agent in the image, conformance checks in CI.
- Deployment: Helm chart with Istio, NetworkPolicy, HPA, PDB and ServiceMonitor.
- Platform: Spring Boot 4.2.0 (Spring Framework 7.1.0, Tomcat 11, Jackson 3 BOM) replaces 3.5.16, which closes the spring-webmvc
  CVEs; base image distroless Java 21 on Debian 13 (image scan clean). JUnit is pinned to Boot's version ahead of dss-bom.
- Dependencies: DSS's unused Apache HttpClient 5 and
  PDFBox's commons-logging are excluded.


### Added
- Phase 0 skeleton: Maven build (Java 21, Spring Boot 3.5, EU DSS 6.5.1 via `dss-bom`), package
  layout of LLD 3.3, JSON logging, distroless Dockerfile, CI gates of LLD 17.1.
